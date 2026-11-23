package com.imluckii.cinepair.engine

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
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
import kotlinx.coroutines.withTimeoutOrNull
import org.libtorrent4j.AddTorrentParams
import org.libtorrent4j.AlertListener
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.Vectors
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.MetadataReceivedAlert
import org.libtorrent4j.alerts.SaveResumeDataAlert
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
     * Pieces live under one stable folder per info hash, not under a random per-instance folder:
     * that is what lets a later app run (or a rejoin) reuse what was already downloaded. The
     * folders are bounded by [pruneCache] and cleared from Settings.
     */
    private val dataRoot: File = File(cacheRoot, "data")
    private val metaRoot: File = File(cacheRoot, "meta")
    private val resumeRoot: File = File(cacheRoot, "resume")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val changeLock = Mutex()
    private val generation = AtomicInteger(0)
    private val activeRef = AtomicReference<ActiveStream?>(null)
    private val preloadRef = AtomicReference<Preload?>(null)

    /** Wake-up latches so metadata arrival is an event, not a poll. */
    private val metadataSignals = java.util.concurrent.ConcurrentHashMap<String, CompletableDeferred<Unit>>()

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
                        prioritizeAt(replacement, request)
                        prioritizeTail(replacement)
                        mutableStatus.value = EngineStatus(
                            phase = EnginePhase.READY,
                            message = replacement.name,
                            progress = progressOf(replacement),
                        )
                        startMonitor()
                        return@withLock media(replacement)
                    }

                    // A different torrent: stop serving the previous one before switching. A
                    // preload for another hash is dropped at the same time; a preload for this
                    // hash is exactly the warm handle this prepare wants to reuse.
                    monitor?.cancel()
                    monitor = null
                    activeRef.getAndSet(null)?.let { old ->
                        old.close()
                        requestMetadataSave(old.handle)
                        // Let the alert write the resume file before the handle goes away.
                        delay(RESUME_SAVE_GRACE_MS)
                        removeTorrent(old.handle)
                    }
                    preloadRef.get()?.takeIf { it.hash != hash }?.let { stale ->
                        preloadRef.compareAndSet(stale, null)
                        removeTorrent(stale.handle)
                    }

                    mutableStatus.value = EngineStatus(
                        phase = EnginePhase.CHECKING,
                        message = "Preparing torrent…",
                    )

                    val session = ensureSession()
                    pruneCache(keep = hash)
                    val dir = File(dataRoot, hash).apply { mkdirs() }
                    val cached = cachedInfo(hash)
                    val magnet = MagnetBuilder.build(
                        hash,
                        Trackers.withDefaults(request.trackers),
                    )

                    var pending: TorrentHandle? = null
                    var committed = false
                    try {
                        if (cached != null) {
                            // A .torrent from a previous session: no DHT round for metadata. The
                            // resume file, when libtorrent wrote one, also skips the hash check.
                            val resume = File(resumeRoot, "$hash.fastresume").takeIf { it.isFile }
                            if (resume == null || !addWithResume(session, cached, dir, resume)) {
                                session.download(cached, dir, null, null, null, torrentFlags())
                            }
                        } else {
                            session.download(magnet, dir, torrentFlags())
                        }
                        val handle = awaitHandle(session, hash, token)
                        pending = handle
                        runCatching { handle.resume() }

                        val info = if (cached != null && cached.isValid) {
                            cached
                        } else {
                            mutableStatus.value = EngineStatus(
                                phase = EnginePhase.METADATA,
                                message = "Looking for peers…",
                            )
                            awaitMetadata(handle, token, hash)
                        }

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
                        prioritizeAt(active, request)
                        prioritizeTail(active)
                        requestMetadataSave(handle)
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

    /**
     * Warm only the metadata and peer discovery for a hash the user is likely to pick. Files stay
     * at IGNORE, so this costs a few hundred KB of DHT chatter, not video data. The handle is
     * reused by the next [prepare] through `SessionManager.download`'s find-by-hash short circuit.
     */
    override suspend fun preload(infoHash: String, trackers: List<String>) =
        withContext(Dispatchers.IO) {
            if (closed) return@withContext
            val hash = normalizeHash(infoHash) ?: return@withContext
            val active = activeRef.get()
            if (active?.hash == hash || preloadRef.get()?.hash == hash) return@withContext
            // Never disturb a stream that is already running.
            if (active != null) return@withContext

            try {
                val session = ensureSession()
                val dir = File(dataRoot, hash).apply { mkdirs() }
                session.download(
                    MagnetBuilder.build(hash, Trackers.withDefaults(trackers)),
                    dir,
                    torrentFlags(),
                )
                val sha = runCatching { Sha1Hash.parseHex(hash) }.getOrNull() ?: return@withContext
                val handle = session.find(sha) ?: return@withContext
                val warm = Preload(hash, handle)
                preloadRef.set(warm)

                // Metadata only. Wait for the alert, then mark every file IGNORE so a warm-up
                // never downloads a byte of video; the handle stays for the real prepare.
                val signal = metadataSignals.getOrPut(hash) { CompletableDeferred() }
                if (readInfo(handle) == null) withTimeoutOrNull(METADATA_TIMEOUT_MS) { signal.await() }
                val info = readInfo(handle) ?: return@withContext
                if (preloadRef.get() === warm && activeRef.get()?.hash != hash) {
                    runCatching {
                        handle.prioritizeFiles(Priority.array(Priority.IGNORE, info.numFiles()))
                        handle.pause()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: LinkageError) {
                // The native engine is unavailable; play will report it.
            } catch (e: Exception) {
                // A warm-up that fails is invisible: play still does the real work.
            }
        }

    override fun cancelPreload() {
        val stale = preloadRef.getAndSet(null) ?: return
        if (activeRef.get()?.handle === stale.handle) return
        removeTorrent(stale.handle)
    }

    override suspend fun stop() = withContext(Dispatchers.IO) {
        generation.incrementAndGet()
        monitor?.cancel()
        monitor = null
        val active = activeRef.getAndSet(null)
        if (active != null) {
            active.close()
            requestMetadataSave(active.handle)
            // Give the save_resume_data alert a moment to reach the listener before the handle
            // goes away; without it the next add re-checks every piece on disk.
            delay(RESUME_SAVE_GRACE_MS)
            removeTorrent(active.handle)
        }
        preloadRef.getAndSet(null)?.let { removeTorrent(it.handle) }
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
        preloadRef.set(null)
        server?.stop()
        server = null
        scope.cancel()
        val session = manager
        manager = null
        mutableStatus.value = EngineStatus(phase = EnginePhase.IDLE)

        Thread({
            if (active != null && session != null) {
                runCatching { active.handle.saveResumeData(TorrentHandle.SAVE_INFO_DICT) }
                // The listener writes the resume file; the folder itself stays so the next
                // session can reuse the pieces instead of downloading them again.
                Thread.sleep(RESUME_SAVE_GRACE_MS)
                runCatching { session.remove(active.handle) }
            }
            runCatching { session?.stop() }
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
            active.pieceAt(endInclusive.coerceAtLeast(start)) + readAheadPieces(active),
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
            // A jump is a seek (or the first window): a deadline makes libtorrent ask another
            // peer instead of waiting on a slow one for the pieces the player is about to read.
            val jumped = previous == null || windowStart - previous.first > readAheadPieces(active)
            if (jumped) {
                val deadlineEnd = minOf(windowEnd, windowStart + SEEK_DEADLINE_PIECES - 1)
                for (piece in windowStart..deadlineEnd) {
                    runCatching { active.handle.setPieceDeadline(piece, SEEK_DEADLINE_MS) }
                }
            }
            if (active.sequentialStart != windowStart) {
                runCatching { active.handle.setSequentialRange(windowStart) }
                active.sequentialStart = windowStart
            }
            active.prioritized = windowStart..windowEnd
        }
    }

    /** Read ahead by roughly a fixed byte window, not a fixed piece count. */
    private fun readAheadPieces(active: ActiveStream): Int =
        (WINDOW_BYTES / active.pieceLength.coerceAtLeast(1)).toInt().coerceIn(2, 64)

    /**
     * Prioritise the start of the file (container header), the resume offset the player is about
     * to seek to, and the tail (a non-faststart MP4 keeps its `moov` atom there).
     */
    private fun prioritizeAt(active: ActiveStream, request: EngineRequest) {
        prioritizeWindow(active, 0, initialWindow(active))
        val offsetBytes = when {
            request.startOffsetMs > 0 && request.durationMs > 0 ->
                (active.fileSize * (request.startOffsetMs.toDouble() / request.durationMs))
                    .toLong()
                    .coerceIn(0, active.fileSize - 1)
            request.startOffsetMs > 0 -> request.startOffsetMs * 1_000
            else -> 0L
        }
        if (offsetBytes > initialWindow(active)) {
            prioritizeWindow(active, offsetBytes, offsetBytes + initialWindow(active))
        }
    }

    private fun prioritizeTail(active: ActiveStream) {
        if (active.fileSize <= TAIL_BYTES) return
        val first = active.pieceAt(active.fileSize - TAIL_BYTES)
        for (piece in first..active.lastPiece) {
            runCatching { active.handle.piecePriority(piece, Priority.TOP_PRIORITY) }
        }
        // Do not touch sequentialStart: the head must stay first in the picker.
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
            delay(15)
        }
        throw EngineException("The torrent couldn't be added.")
    }

    private fun readInfo(handle: TorrentHandle): TorrentInfo? = try {
        handle.torrentFile()?.takeIf { it.isValid && it.numFiles() > 0 }
    } catch (e: Exception) {
        null
    }

    private suspend fun awaitMetadata(handle: TorrentHandle, token: Int, hash: String): TorrentInfo {
        val startedAt = System.currentTimeMillis()
        val deadline = startedAt + METADATA_TIMEOUT_MS
        var signal = metadataSignals.getOrPut(hash) { CompletableDeferred() }
        var lastStatusAt = 0L
        try {
            while (true) {
                ensureCurrent(token)
                readInfo(handle)?.let {
                    android.util.Log.i("CinepairPlayback", "metadata after ${System.currentTimeMillis() - startedAt} ms")
                    return it
                }
                val now = System.currentTimeMillis()
                if (now >= deadline) break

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
                // The alert listener completes the latch the instant metadata lands; the timeout
                // only covers the case where the alert was missed.
                if (withTimeoutOrNull(1_000) { signal.await() } != null && readInfo(handle) == null) {
                    metadataSignals.remove(hash, signal)
                    signal = metadataSignals.getOrPut(hash) { CompletableDeferred() }
                }
            }
        } finally {
            metadataSignals.remove(hash, signal)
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
        // Walk every tracker tier at once instead of one tier per announce interval, and re-ask
        // another peer quickly when one accepts a block and then goes quiet. These are the
        // settings that decide how fast a cold swarm delivers its first piece.
        runCatching {
            settings.setBoolean(
                org.libtorrent4j.swig.settings_pack.bool_types.announce_to_all_trackers.swigValue(),
                true,
            )
            settings.setBoolean(
                org.libtorrent4j.swig.settings_pack.bool_types.announce_to_all_tiers.swigValue(),
                true,
            )
            settings.setBoolean(
                org.libtorrent4j.swig.settings_pack.bool_types.enable_outgoing_utp.swigValue(),
                true,
            )
            settings.setBoolean(
                org.libtorrent4j.swig.settings_pack.bool_types.enable_incoming_utp.swigValue(),
                true,
            )
            settings.setInteger(
                org.libtorrent4j.swig.settings_pack.int_types.request_timeout.swigValue(),
                5,
            )
            settings.setInteger(
                org.libtorrent4j.swig.settings_pack.int_types.peer_connect_timeout.swigValue(),
                8,
            )
        }
        params.settings = settings
        created.addListener(cacheListener)
        created.start(params)
        manager = created
        return created
    }

    /**
     * Writes the `.torrent` and the resume data for every torrent the session is asked to save.
     * Both live beside the pieces, so the next session adds by `TorrentInfo` (no metadata round)
     * and lets libtorrent skip the re-check of data it already verified.
     */
    private val cacheListener = object : AlertListener {
        override fun types(): IntArray = intArrayOf(
            AlertType.SAVE_RESUME_DATA.swig(),
            AlertType.METADATA_RECEIVED.swig(),
        )

        override fun alert(alert: Alert<*>) {
            try {
                if (alert is MetadataReceivedAlert) {
                    val handle = alert.handle()
                    val hash = handle.infoHash()?.toHex()?.lowercase() ?: return
                    val info = readInfo(handle)
                    if (info != null) writeTorrent(hash, info)
                    metadataSignals[hash]?.complete(Unit)
                    return
                }
                val save = alert as? SaveResumeDataAlert ?: return
                val hash = save.handle().infoHash()?.toHex()?.lowercase() ?: return
                val params = save.params()
                val torrentBytes = Vectors.byte_vector2bytes(
                    org.libtorrent4j.swig.libtorrent.write_torrent_file_buf_ex(params.swig()),
                )
                if (torrentBytes.isNotEmpty()) {
                    File(metaRoot, "$hash.torrent").apply { parentFile?.mkdirs() }
                        .writeBytes(torrentBytes)
                }
                val resumeBytes = AddTorrentParams.writeResumeDataBuf(params)
                if (resumeBytes.isNotEmpty()) {
                    File(resumeRoot, "$hash.fastresume").apply { parentFile?.mkdirs() }
                        .writeBytes(resumeBytes)
                }
            } catch (e: Throwable) {
                android.util.Log.w("CinepairPlayback", "torrent cache write failed: ${e.message}")
            }
        }
    }

    private fun writeTorrent(hash: String, info: TorrentInfo) {
        runCatching {
            val params = AddTorrentParams()
            params.torrentInfo = info
            val bytes = Vectors.byte_vector2bytes(
                org.libtorrent4j.swig.libtorrent.write_torrent_file_buf_ex(params.swig()),
            )
            if (bytes.isNotEmpty()) {
                File(metaRoot, "$hash.torrent").apply { parentFile?.mkdirs() }.writeBytes(bytes)
            }
        }
    }

    private fun requestMetadataSave(handle: TorrentHandle) {
        runCatching { handle.saveResumeData(TorrentHandle.SAVE_INFO_DICT) }
    }

    /**
     * `SessionManager.download` accepts a resume file but ignores it. Adding through
     * [org.libtorrent4j.AddTorrentParams] is what actually lets libtorrent skip re-hashing data
     * it verified in a previous run, which is the difference between a two-second restart and a
     * two-minute check.
     */
    private fun addWithResume(
        session: SessionManager,
        info: TorrentInfo,
        dir: File,
        resume: File,
    ): Boolean = try {
        val ec = org.libtorrent4j.swig.error_code()
        val params = AddTorrentParams(
            org.libtorrent4j.swig.libtorrent.read_resume_data_ex(
                Vectors.bytes2byte_vector(resume.readBytes()),
                ec,
            ),
        )
        if (ec.value() != 0) {
            false
        } else {
            params.torrentInfo = info
            params.savePath = dir.absolutePath
            params.flags = params.flags.or_(torrentFlags())
            org.libtorrent4j.SessionHandle(session.swig()).asyncAddTorrent(params)
            true
        }
    } catch (e: Throwable) {
        android.util.Log.w("CinepairPlayback", "resume data ignored: ${e.message}")
        false
    }

    private fun cachedInfo(hash: String): TorrentInfo? {
        val file = File(metaRoot, "$hash.torrent")
        if (!file.isFile) return null
        return try {
            val info = TorrentInfo(file)
            if (info.isValid && info.numFiles() > 0 && info.infoHash()?.toHex()?.lowercase() == hash) {
                info
            } else {
                null
            }
        } catch (e: Exception) {
            runCatching { file.delete() }
            null
        }
    }

    /**
     * Keep the piece cache under [CACHE_LIMIT_BYTES], oldest first. [keep] is the hash that is
     * about to be prepared and is never evicted. Old `instance-*` folders from earlier versions
     * are removed too.
     */
    private fun pruneCache(keep: String) {
        runCatching {
            cacheRoot.listFiles()
                ?.filter { it.isDirectory && it.name.startsWith("instance-") }
                ?.forEach { it.deleteRecursively() }

            val dirs = dataRoot.listFiles()
                ?.filter { it.isDirectory && it.name != keep }
                ?.sortedBy { it.lastModified() }
                .orEmpty()
            var total = dataRoot.listFiles()?.sumOf { sizeOf(it) } ?: 0L
            for (dir in dirs) {
                if (total <= CACHE_LIMIT_BYTES) break
                val size = sizeOf(dir)
                if (runCatching { dir.deleteRecursively() }.getOrDefault(false)) {
                    total -= size
                }
            }
        }
    }

    private fun sizeOf(file: File): Long =
        if (file.isFile) file.length() else file.walkTopDown().filter { it.isFile }.sumOf { it.length() }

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

    private class Preload(val hash: String, val handle: TorrentHandle)

    private companion object {
        const val CHUNK_BYTES = 256 * 1024
        /** Read-ahead window in bytes; converted to pieces with the torrent's piece length. */
        const val WINDOW_BYTES = 8L * 1024 * 1024
        const val INITIAL_WINDOW_BYTES = 4L * 1024 * 1024
        const val TAIL_BYTES = 2L * 1024 * 1024
        const val POLL_MS = 20L
        const val STALL_TIMEOUT_MS = 25_000L
        const val HANDLE_TIMEOUT_MS = 15_000L
        const val METADATA_TIMEOUT_MS = 60_000L
        const val SEEK_DEADLINE_PIECES = 12
        const val SEEK_DEADLINE_MS = 2_000
        const val RESUME_SAVE_GRACE_MS = 250L
        /** Bound on reused torrent pieces across titles; Settings shows and clears it. */
        const val CACHE_LIMIT_BYTES = 4L * 1024 * 1024 * 1024
        val HASH = Regex("^[a-f0-9]{40}$")
    }
}
