package com.imluckii.cinepair.engine

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * The bundled libtorrent4j engine.
 *
 * A single session downloads exactly one selected file. A local HTTP server exposes that file on
 * the LAN with byte-range support; every read waits for the covering pieces to pass libtorrent's
 * hash check, and each new read window (a seek) is boosted to top priority.
 */
class StandaloneEngine internal constructor(
    cacheRoot: File,
    private val port: Int = HttpRangeServer.DEFAULT_PORT,
) : TorrentEngine {

    constructor(context: Context) : this(
        cacheRoot = File(context.applicationContext.cacheDir, "standalone"),
        port = HttpRangeServer.DEFAULT_PORT,
    )

    private val cacheRoot: File = cacheRoot

    /**
     * Each engine instance owns a private folder. `close()` therefore cannot delete data that a
     * newer engine instance (created after a mode switch) is already using.
     */
    private val instanceRoot: File = File(cacheRoot, "instance-${java.util.UUID.randomUUID()}")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val changeLock = Mutex()
    private val generation = AtomicInteger(0)
    private val activeRef = AtomicReference<ActiveStream?>(null)

    private val mutableStatus = MutableStateFlow(EngineStatus())
    override val status: StateFlow<EngineStatus> = mutableStatus.asStateFlow()

    @Volatile
    private var manager: SessionManager? = null

    @Volatile
    private var server: HttpRangeServer? = null

    @Volatile
    private var monitor: Job? = null

    @Volatile
    private var closed = false

    override suspend fun probe(): Boolean = withContext(Dispatchers.IO) {
        if (closed) return@withContext false
        try {
            ensureSession()
            ensureServer()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: LinkageError) {
            fail("The built-in torrent engine couldn't load on this device.")
            false
        } catch (e: Exception) {
            fail(e.message ?: "The built-in torrent engine couldn't start.")
            false
        }
    }

    override suspend fun prepare(request: EngineRequest): EngineMedia =
        withContext(Dispatchers.IO) {
            if (closed) throw EngineException("The built-in engine has been closed.")
            val hash = normalizeHash(request.infoHash)
                ?: throw EngineException("That source has an invalid info hash.")

            try {
                changeLock.withLock {
                    val token = generation.incrementAndGet()
                    if (closed) throw EngineException("The built-in engine has been closed.")

                    ensureSession()
                    ensureServer()

                    val existing = activeRef.get()
                    if (existing != null && existing.hash == hash) {
                        ensureCurrent(token)
                        val index = FileSelection.pick(
                            files = entriesOf(existing.info),
                            requested = request.fileIndex,
                            requestedName = request.fileName,
                        ) ?: existing.fileIndex
                        if (index == existing.fileIndex) return@withLock media(existing)

                        val replacement = buildStream(
                            hash = hash,
                            index = index,
                            handle = existing.handle,
                            info = existing.info,
                            dir = existing.dir,
                        )
                        applyFilePriorities(replacement)
                        activeRef.set(replacement)
                        existing.close()
                        prioritizeWindow(replacement, 0, initialWindow(replacement))
                        mutableStatus.value = EngineStatus(
                            phase = EnginePhase.READY,
                            message = replacement.name,
                            progress = progressOf(replacement),
                        )
                        startMonitor()
                        return@withLock media(replacement)
                    }

                    // A different torrent: stop serving the previous one before switching.
                    monitor?.cancel()
                    monitor = null
                    activeRef.getAndSet(null)?.let { old ->
                        old.close()
                        removeTorrent(old.handle)
                    }

                    mutableStatus.value = EngineStatus(
                        phase = EnginePhase.CHECKING,
                        message = "Preparing torrent…",
                    )

                    val session = ensureSession()
                    val dir = File(instanceRoot, hash).apply { mkdirs() }
                    val trackerList = request.trackers + DefaultTrackers.PUBLIC
                    val magnet = MagnetBuilder.build(hash, trackerList)

                    var pending: TorrentHandle? = null
                    var committed = false
                    try {
                        session.download(magnet, dir, torrentFlags())
                        val handle = awaitHandle(session, hash, token)
                        pending = handle
                        runCatching { handle.resume() }

                        mutableStatus.value = EngineStatus(
                            phase = EnginePhase.METADATA,
                            message = "Looking for peers…",
                        )
                        val info = awaitMetadata(handle, token)

                        val files = entriesOf(info)
                        val index = FileSelection.pick(
                            files = files,
                            requested = request.fileIndex,
                            requestedName = request.fileName,
                        ) ?: throw EngineException(
                            "This torrent doesn't contain a playable file.",
                        )

                        ensureCurrent(token)
                        val active = buildStream(hash, index, handle, info, dir)
                        applyFilePriorities(active)
                        activeRef.set(active)
                        prioritizeWindow(active, 0, initialWindow(active))
                        committed = true

                        mutableStatus.value = EngineStatus(
                            phase = EnginePhase.READY,
                            message = active.name,
                            progress = 0f,
                        )
                        startMonitor()
                        media(active)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: EngineException) {
                        if (generation.get() == token) fail(e.message ?: "The torrent failed.")
                        throw e
                    } catch (e: Exception) {
                        val message = e.message?.takeIf { it.isNotBlank() }
                            ?: "The built-in engine couldn't start this stream."
                        if (generation.get() == token) fail(message)
                        throw EngineException(message, e)
                    } finally {
                        if (!committed) {
                            pending?.let { removeTorrent(it) }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: LinkageError) {
                val message = "The built-in torrent engine couldn't load on this device."
                fail(message)
                throw EngineException(message, e)
            }
        }

    override suspend fun stop() = withContext(Dispatchers.IO) {
        generation.incrementAndGet()
        monitor?.cancel()
        monitor = null
        val active = activeRef.getAndSet(null)
        if (active != null) {
            active.close()
            removeTorrent(active.handle)
        }
        mutableStatus.value = EngineStatus(phase = EnginePhase.IDLE)
    }

    override fun close() {
        if (closed) return
        closed = true
        generation.incrementAndGet()
        monitor?.cancel()
        monitor = null
        val active = activeRef.getAndSet(null)
        active?.close()
        server?.stop()
        server = null
        scope.cancel()
        val session = manager
        manager = null
        mutableStatus.value = EngineStatus(phase = EnginePhase.IDLE)

        Thread({
            if (active != null && session != null) {
                runCatching { session.remove(active.handle) }
            }
            runCatching { session?.stop() }
            runCatching { instanceRoot.deleteRecursively() }
        }, "wp-standalone-close").apply { isDaemon = true }.start()
    }

    // -------------------------------------------------------------------------------------------
    // HTTP serving
    // -------------------------------------------------------------------------------------------

    private fun handleRequest(request: HttpRangeServer.Request): HttpRangeServer.Response {
        val active = activeRef.get() ?: return notFound()
        val segments = request.path.trim('/').split('/')
        if (segments.size < 2) return notFound()
        val hash = segments[0].lowercase()
        val index = segments[1].toIntOrNull() ?: return notFound()
        if (active.closed || hash != active.hash || index != active.fileIndex) return notFound()

        val size = active.fileSize
        val headers = mapOf("Content-Type" to contentType(active.path.name))
        return when (val range = HttpRange.parse(request.header("Range"), size)) {
            is RangeRequest.Full -> HttpRangeServer.Response(
                code = 200,
                headers = headers,
                contentLength = size,
                body = if (size > 0) {
                    { out -> streamRange(active, 0, size, out) }
                } else {
                    null
                },
            )

            is RangeRequest.Partial -> HttpRangeServer.Response(
                code = 206,
                headers = headers + (
                    "Content-Range" to HttpRange.contentRange(range.range, size)
                    ),
                contentLength = range.range.length,
                body = { out -> streamRange(active, range.range.start, range.range.length, out) },
            )

            is RangeRequest.Unsatisfiable -> HttpRangeServer.Response(
                code = 416,
                headers = mapOf(
                    "Content-Range" to HttpRange.unsatisfiedContentRange(size),
                    "Content-Type" to "text/plain",
                ),
            )

            RangeRequest.Malformed -> HttpRangeServer.Response(
                code = 416,
                headers = mapOf(
                    "Content-Range" to HttpRange.unsatisfiedContentRange(size),
                    "Content-Type" to "text/plain",
                ),
            )
        }
    }

    private fun streamRange(
        active: ActiveStream,
        start: Long,
        length: Long,
        out: OutputStream,
    ) {
        if (length <= 0) return
        var position = start
        var remaining = length
        var file: RandomAccessFile? = null
        val buffer = ByteArray(CHUNK_BYTES)
        try {
            while (remaining > 0) {
                checkActive(active)
                val chunk = minOf(remaining, CHUNK_BYTES.toLong()).toInt()
                prioritizeWindow(active, position, position + chunk - 1)
                awaitRange(active, position, position + chunk)

                if (file == null) file = openWithRetry(active.path)
                file.seek(position)
                var read = 0
                while (read < chunk) {
                    val count = file.read(buffer, read, chunk - read)
                    if (count <= 0) {
                        throw IOException("The torrent file ended earlier than expected.")
                    }
                    read += count
                }
                out.write(buffer, 0, chunk)
                position += chunk
                remaining -= chunk
            }
        } finally {
            runCatching { file?.close() }
        }
    }

    private fun awaitRange(active: ActiveStream, start: Long, endExclusive: Long) {
        if (endExclusive <= start) return
        val first = active.pieceAt(start)
        val last = active.pieceAt(endExclusive - 1)
        var lastVerified = -1
        var lastChangeAt = System.currentTimeMillis()
        var announced = false

        while (true) {
            checkActive(active)
            var verified = 0
            var missing = false
            for (piece in first..last) {
                val have = try {
                    active.handle.havePiece(piece)
                } catch (e: Exception) {
                    throw IOException("The torrent is no longer available.", e)
                }
                if (have) {
                    verified++
                } else {
                    missing = true
                }
            }
            if (!missing) {
                if (announced) markReady(active)
                return
            }
            if (verified != lastVerified) {
                lastVerified = verified
                lastChangeAt = System.currentTimeMillis()
            } else if (System.currentTimeMillis() - lastChangeAt > STALL_TIMEOUT_MS) {
                throw IOException("No peers are sending the parts needed for this position.")
            }
            if (!announced) {
                announced = true
                markBuffering(active)
            }
            try {
                Thread.sleep(POLL_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("The stream was interrupted.", e)
            }
        }
    }

    private fun prioritizeWindow(active: ActiveStream, start: Long, endInclusive: Long) {
        if (active.closed) return
        val windowStart = active.pieceAt(start)
        val windowEnd = minOf(
            active.lastPiece,
            active.pieceAt(endInclusive.coerceAtLeast(start)) + READ_AHEAD_PIECES,
        )
        synchronized(active.priorityLock) {
            if (active.closed) return
            val previous = active.prioritized
            if (previous == (windowStart..windowEnd) && active.sequentialStart == windowStart) {
                return
            }
            if (previous != null) {
                for (piece in previous) {
                    if (piece < windowStart || piece > windowEnd) {
                        runCatching { active.handle.piecePriority(piece, Priority.DEFAULT) }
                    }
                }
            }
            for (piece in windowStart..windowEnd) {
                runCatching { active.handle.piecePriority(piece, Priority.TOP_PRIORITY) }
            }
            if (active.sequentialStart != windowStart) {
                runCatching { active.handle.setSequentialRange(windowStart) }
                active.sequentialStart = windowStart
            }
            active.prioritized = windowStart..windowEnd
        }
    }

    // -------------------------------------------------------------------------------------------
    // Torrent lifecycle
    // -------------------------------------------------------------------------------------------

    private fun startMonitor() {
        monitor?.cancel()
        monitor = scope.launch {
            while (isActive && !closed) {
                val active = activeRef.get() ?: break
                try {
                    val torrentStatus = active.handle.status()
                    val progress = active.handle.fileProgress(TorrentHandle.PIECE_GRANULARITY)
                        .getOrNull(active.fileIndex)
                        ?: 0L
                    mutableStatus.update { current ->
                        current.copy(
                            progress = if (active.fileSize > 0) {
                                (progress.toDouble() / active.fileSize)
                                    .toFloat()
                                    .coerceIn(0f, 1f)
                            } else {
                                0f
                            },
                            downloadBytesPerSecond = torrentStatus.downloadPayloadRate().toLong(),
                            peers = torrentStatus.numPeers(),
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // The torrent may have been removed while this tick was in flight.
                }
                delay(1_000)
            }
        }
    }

    private suspend fun awaitHandle(
        session: SessionManager,
        hash: String,
        token: Int,
    ): TorrentHandle {
        val sha = try {
            Sha1Hash.parseHex(hash)
        } catch (e: Exception) {
            throw EngineException("That source has an invalid info hash.", e)
        }
        val deadline = System.currentTimeMillis() + HANDLE_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            ensureCurrent(token)
            session.find(sha)?.let { return it }
            delay(120)
        }
        throw EngineException("The torrent couldn't be added.")
    }

    private suspend fun awaitMetadata(handle: TorrentHandle, token: Int): TorrentInfo {
        val startedAt = System.currentTimeMillis()
        val deadline = startedAt + METADATA_TIMEOUT_MS
        var lastStatusAt = 0L
        while (System.currentTimeMillis() < deadline) {
            ensureCurrent(token)
            val info = try {
                handle.torrentFile()
            } catch (e: Exception) {
                null
            }
            if (info != null && info.isValid && info.numFiles() > 0) {
                android.util.Log.i("CinepairPlayback", "metadata after ${System.currentTimeMillis() - startedAt} ms")
                return info
            }

            val now = System.currentTimeMillis()
            if (now - lastStatusAt >= 1_000) {
                lastStatusAt = now
                val status = runCatching { handle.status() }.getOrNull()
                val peers = status?.numPeers() ?: 0
                val speed = status?.downloadPayloadRate()?.toLong() ?: 0L
                mutableStatus.value = EngineStatus(
                    phase = EnginePhase.METADATA,
                    message = when {
                        peers > 0 -> "Getting the file list…"
                        now - startedAt > 12_000 -> "Still looking for peers…"
                        else -> "Looking for peers…"
                    },
                    peers = peers,
                    downloadBytesPerSecond = speed,
                )
            }
            delay(200)
        }
        throw EngineException("Couldn't get this torrent's metadata. Try another source.")
    }

    private fun buildStream(
        hash: String,
        index: Int,
        handle: TorrentHandle,
        info: TorrentInfo,
        dir: File,
    ): ActiveStream {
        val files = info.files()
        if (index < 0 || index >= info.numFiles()) {
            throw EngineException("The selected file isn't in this torrent.")
        }
        val size = files.fileSize(index)
        if (size <= 0) throw EngineException("The selected file is empty.")

        val path = File(files.filePath(index, dir.absolutePath))
        val root = try {
            dir.canonicalFile
        } catch (e: IOException) {
            throw EngineException("The torrent folder isn't available.", e)
        }
        val canonical = try {
            path.canonicalFile
        } catch (e: IOException) {
            throw EngineException("The torrent file path isn't available.", e)
        }
        if (canonical != root && !canonical.path.startsWith(root.path + File.separator)) {
            throw EngineException("The torrent tried to write outside its cache folder.")
        }
        path.parentFile?.mkdirs()

        val firstPiece = info.mapFile(index, 0, 1).piece()
        val lastPiece = info.mapFile(index, size - 1, 1).piece()
        return ActiveStream(
            hash = hash,
            fileIndex = index,
            handle = handle,
            info = info,
            dir = dir,
            path = canonical,
            name = files.fileName(index),
            fileSize = size,
            torrentOffset = files.fileOffset(index),
            firstPiece = firstPiece,
            lastPiece = lastPiece,
            pieceLength = info.pieceLength(),
        )
    }

    private fun applyFilePriorities(active: ActiveStream) {
        val priorities = Priority.array(Priority.IGNORE, active.info.numFiles())
        if (active.fileIndex in priorities.indices) {
            priorities[active.fileIndex] = Priority.DEFAULT
        }
        runCatching { active.handle.prioritizeFiles(priorities) }
        runCatching { active.handle.resume() }
    }

    private fun entriesOf(info: TorrentInfo): List<TorrentFileEntry> {
        val files = info.files()
        return (0 until info.numFiles()).map { index ->
            TorrentFileEntry(
                index = index,
                name = files.fileName(index),
                path = files.filePath(index),
                length = files.fileSize(index),
                isPad = files.padFileAt(index),
            )
        }
    }

    private fun initialWindow(active: ActiveStream): Long =
        minOf(active.fileSize - 1, INITIAL_WINDOW_BYTES)

    private fun progressOf(active: ActiveStream): Float = try {
        val done = active.handle.fileProgress(TorrentHandle.PIECE_GRANULARITY)
            .getOrNull(active.fileIndex)
            ?: 0L
        if (active.fileSize > 0) {
            (done.toDouble() / active.fileSize).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }
    } catch (e: Exception) {
        0f
    }

    @Synchronized
    private fun ensureSession(): SessionManager {
        val current = manager
        if (current != null && current.isRunning) return current

        val created = SessionManager()
        val params = SessionParams()
        val settings = params.settings
        settings.setMaxMetadataSize(4 * 1024 * 1024)
        settings.connectionsLimit(220)
        settings.activeLimit(6)
        settings.alertQueueSize(2_000)
        settings.setEnableDht(true)
        settings.setDhtBootstrapNodes(DefaultTrackers.DHT_ROUTERS)
        // Multi-source discovery: DHT alone can sit idle for a minute on a fresh magnet. Peer
        // exchange finds peers from the first connected one, LSD finds the same torrent on the
        // local network, and NAT-PMP/UPnP open a return path where the router allows it.
        runCatching { settings.setEnableLsd(true) }
        params.settings = settings
        created.start(params)
        manager = created
        return created
    }

    @Synchronized
    private fun ensureServer(): HttpRangeServer {
        val current = server
        if (current != null && current.boundPort > 0) return current

        val created = HttpRangeServer(port)
        created.start { request -> handleRequest(request) }
        server = created
        return created
    }

    private fun removeTorrent(handle: TorrentHandle) {
        try {
            manager?.remove(handle)
        } catch (e: Exception) {
            // Already gone, or the session is stopping.
        }
    }

    private fun media(active: ActiveStream): EngineMedia {
        val bound = server?.boundPort ?: port
        return EngineMedia(
            url = "http://127.0.0.1:$bound/${active.hash}/${active.fileIndex}",
            infoHash = active.hash,
            fileIndex = active.fileIndex,
        )
    }

    private fun markBuffering(active: ActiveStream) {
        mutableStatus.update { current ->
            if (current.phase == EnginePhase.BUFFERING) {
                current
            } else {
                current.copy(phase = EnginePhase.BUFFERING, message = active.name)
            }
        }
    }

    private fun markReady(active: ActiveStream) {
        mutableStatus.update { current ->
            if (current.phase == EnginePhase.BUFFERING) {
                current.copy(phase = EnginePhase.READY, message = active.name)
            } else {
                current
            }
        }
    }

    private fun fail(message: String) {
        mutableStatus.value = EngineStatus(phase = EnginePhase.ERROR, message = message)
    }

    private fun ensureCurrent(token: Int) {
        if (closed) throw EngineException("The built-in engine has been closed.")
        if (generation.get() != token) throw EngineException("This stream was stopped.")
    }

    private fun checkActive(active: ActiveStream) {
        if (closed || active.closed || activeRef.get() !== active) {
            throw IOException("This stream is no longer active.")
        }
    }

    private fun openWithRetry(path: File): RandomAccessFile {
        var last: FileNotFoundException? = null
        repeat(20) {
            try {
                return RandomAccessFile(path, "r")
            } catch (e: FileNotFoundException) {
                last = e
                try {
                    Thread.sleep(100)
                } catch (interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw IOException("The stream was interrupted.", interrupted)
                }
            }
        }
        throw IOException("The torrent file isn't on disk yet.", last)
    }

    private fun notFound(): HttpRangeServer.Response = HttpRangeServer.Response(
        code = 404,
        headers = mapOf("Content-Type" to "text/plain"),
    )

    private fun contentType(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "mp4", "m4v" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "avi" -> "video/x-msvideo"
        "mov" -> "video/quicktime"
        "ts", "m2ts", "mts" -> "video/mp2t"
        "mpg", "mpeg" -> "video/mpeg"
        else -> "application/octet-stream"
    }

    /**
     * Only two bits are added to the flags libtorrent already attached to the magnet. Starting
     * from a zero flag pack is not equivalent: `SessionManager.download` ORs this value into the
     * parsed magnet flags, so a mask such as `AUTO_MANAGED.inv()` would switch on every other
     * flag (upload-only, super-seeding, paused, ...).
     */
    private fun torrentFlags(): org.libtorrent4j.swig.torrent_flags_t =
        TorrentFlags.DEFAULT_DONT_DOWNLOAD.or_(TorrentFlags.SEQUENTIAL_DOWNLOAD)

    private fun normalizeHash(value: String): String? {
        val clean = value.trim().lowercase()
        return clean.takeIf { HASH.matches(it) }
    }

    private class ActiveStream(
        val hash: String,
        val fileIndex: Int,
        val handle: TorrentHandle,
        val info: TorrentInfo,
        val dir: File,
        val path: File,
        val name: String,
        val fileSize: Long,
        val torrentOffset: Long,
        val firstPiece: Int,
        val lastPiece: Int,
        val pieceLength: Int,
    ) {
        @Volatile
        var closed = false

        val priorityLock = Any()
        var prioritized: IntRange? = null
        var sequentialStart: Int = -1

        fun close() {
            closed = true
        }

        fun pieceAt(offset: Long): Int {
            val global = torrentOffset + offset.coerceIn(0, (fileSize - 1).coerceAtLeast(0))
            val piece = (global / pieceLength).toInt()
            return piece.coerceIn(firstPiece, lastPiece)
        }
    }

    private companion object {
        const val CHUNK_BYTES = 256 * 1024
        const val READ_AHEAD_PIECES = 8
        const val INITIAL_WINDOW_BYTES = 4L * 1024 * 1024
        const val POLL_MS = 100L
        const val STALL_TIMEOUT_MS = 120_000L
        const val HANDLE_TIMEOUT_MS = 15_000L
        const val METADATA_TIMEOUT_MS = 60_000L
        val HASH = Regex("^[a-f0-9]{40}$")
    }
}
