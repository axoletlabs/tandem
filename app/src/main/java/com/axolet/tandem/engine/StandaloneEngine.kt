package com.axolet.tandem.engine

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
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.libtorrent4j.AddTorrentParams
import org.libtorrent4j.AlertListener
import org.libtorrent4j.ErrorCode
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionHandle
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.StorageMode
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.Vectors
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.FilePrioAlert
import org.libtorrent4j.alerts.MetadataReceivedAlert
import org.libtorrent4j.swig.error_code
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

    private val storage = TorrentStorage(cacheRoot)
    private var sessionDirectory: File? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val changeLock = Mutex()
    private val serverLock = Any()
    private val generation = AtomicInteger(0)
    private val activeRef = AtomicReference<ActiveStream?>(null)
    private val preloadRef = AtomicReference<Download?>(null)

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

    override suspend fun probe(force: Boolean): Boolean = withContext(Dispatchers.IO) {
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
            val prepareStartedAt = System.currentTimeMillis()

            try {
                changeLock.withLock {
                    val token = generation.incrementAndGet()
                    if (closed) throw EngineException("The built-in engine has been closed.")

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
                    }

                    // Switch files as well as torrents, so previous episodes in a season pack
                    // do not build up on disk. A matching metadata preload is still reusable.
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
                    val warm = preloadRef.getAndSet(null)
                    var pending = warm?.takeIf { it.hash == hash }
                    var committed = false
                    try {
                        if (warm != null && pending == null) removeTorrent(warm.handle)
                        if (!storage.hasSpace()) {
                            storage.maintain()
                            if (!storage.hasSpace()) throw EngineException(LOW_STORAGE_MESSAGE)
                        }
                        val cached = cachedInfo(hash)
                        val download = pending ?: addTorrent(session, hash, request.trackers, cached).also {
                            pending = it
                        }
                        val handle = download.handle
                        runCatching { handle.resume() }

                        val info = cached ?: readInfo(handle) ?: run {
                            mutableStatus.value = EngineStatus(
                                phase = EnginePhase.METADATA,
                                message = "Looking for peers…",
                            )
                            awaitMetadata(handle, token, hash)
                        }

                        android.util.Log.i(
                            "TandemPlayback",
                            "built-in ${if (cached != null) "descriptor" else "metadata"} after " +
                                "${System.currentTimeMillis() - prepareStartedAt} ms",
                        )
                        val files = entriesOf(info)
                        val index = FileSelection.pick(
                            files = files,
                            requested = request.fileIndex,
                            requestedName = request.fileName,
                        ) ?: throw EngineException(
                            "This torrent doesn't contain a playable file.",
                        )

                        ensureCurrent(token)
                        val active = buildStream(hash, index, handle, info, download.directory)
                        activeRef.set(active)
                        applyFilePriorities(active)
                        prioritizeAt(active, request)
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
                            pending?.let { download ->
                                if (activeRef.get()?.handle === download.handle) activeRef.getAndSet(null)?.close()
                                removeTorrent(download.handle)
                            }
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
     * at IGNORE until [prepare] selects a file, and the next play can reuse the handle.
     */
    override suspend fun preload(infoHash: String, trackers: List<String>, fileIndex: Int?) =
        withContext(Dispatchers.IO) {
            if (closed) return@withContext
            val hash = normalizeHash(infoHash) ?: return@withContext
            try {
                changeLock.withLock {
                    if (closed || activeRef.get() != null || preloadRef.get()?.hash == hash) return@withLock
                    if (!storage.hasSpace()) return@withLock
                    preloadRef.getAndSet(null)?.let { removeTorrent(it.handle) }
                    val warm = addTorrent(ensureSession(), hash, trackers, cachedInfo(hash))
                    preloadRef.set(warm)
                }
                // Outside the lock: waiting for metadata must never hold up an actual play.
                warmUpHead(hash, fileIndex)
            } catch (e: CancellationException) {
                throw e
            } catch (e: LinkageError) {
                // The native engine is unavailable; play will report it.
            } catch (e: Exception) {
                // A warm-up that fails is invisible: play still does the real work.
            }
        }

    /**
     * Pull the first bytes of the likely file, plus the tail where a non-faststart MP4 keeps its
     * index, while the person is still reading the source list. Measured on the phone: the swarm
     * needs about twenty seconds to ramp from a handful of peers to a few MB/s, and every second
     * of that ramp spent waiting for a tap is a second the film does not start.
     */
    private suspend fun warmUpHead(hash: String, fileIndex: Int?) {
        val warm = preloadRef.get()?.takeIf { it.hash == hash } ?: return
        val info = cachedInfo(hash) ?: runCatching {
            withTimeoutOrNull(PRELOAD_METADATA_MS) { awaitMetadata(warm.handle, generation.get(), hash) }
        }.getOrNull() ?: return
        if (closed || activeRef.get() != null || preloadRef.get()?.hash != hash) return
        val index = runCatching {
            FileSelection.pick(entriesOf(info), fileIndex, null)
        }.getOrNull() ?: return
        val files = Priority.array(Priority.IGNORE, info.numFiles())
        if (index in files.indices) files[index] = Priority.DEFAULT
        runCatching { warm.handle.prioritizeFiles(files) }
        val stream = runCatching { buildStream(hash, index, warm.handle, info, warm.directory) }.getOrNull() ?: return
        val startedAt = System.currentTimeMillis()
        prioritizeWindow(stream, 0, initialWindow(stream))
        if (stream.fileSize > TAIL_BYTES) {
            prioritizeWindow(stream, stream.fileSize - TAIL_BYTES, stream.fileSize - 1)
        }
        runCatching { warm.handle.resume() }
        android.util.Log.i(
            PLAYBACK_LOG_TAG,
            "warm head of ${stream.name.take(48)} started, ${stream.fileSize} bytes, " +
                "${System.currentTimeMillis() - startedAt} ms to arm",
        )
    }

    override fun cancelPreload() {
        val stale = preloadRef.get() ?: return
        scope.launch {
            changeLock.withLock {
                if (preloadRef.compareAndSet(stale, null)) removeTorrent(stale.handle)
            }
        }
    }

    override suspend fun stop() = withContext(Dispatchers.IO) {
        generation.incrementAndGet()
        changeLock.withLock {
            monitor?.cancel()
            monitor = null
            activeRef.getAndSet(null)?.close()
            preloadRef.set(null)
            stopSession()
            mutableStatus.value = EngineStatus(phase = EnginePhase.IDLE)
        }
    }

    override fun close() {
        val serving = synchronized(serverLock) {
            if (closed) return
            closed = true
            server.also { server = null }
        }
        generation.incrementAndGet()
        monitor?.cancel()
        monitor = null
        val active = activeRef.getAndSet(null)
        active?.close()
        preloadRef.set(null)
        serving?.stop()
        scope.cancel()
        mutableStatus.value = EngineStatus(phase = EnginePhase.IDLE)

        Thread({
            runBlocking {
                changeLock.withLock {
                    activeRef.getAndSet(null)?.close()
                    preloadRef.set(null)
                    stopSession()
                }
            }
        }, "tandem-standalone-close").apply { isDaemon = true }.start()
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
        val reader = Any()
        val buffer = ByteArray(CHUNK_BYTES)
        try {
            while (remaining > 0) {
                checkActive(active)
                val chunk = minOf(remaining, CHUNK_BYTES.toLong()).toInt()
                prioritizeWindow(active, position, position + chunk - 1, reader)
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
            synchronized(active.priorityLock) {
                if (active.readerWindows.remove(reader) != null && !active.closed) updateWantedPieces(active)
            }
        }
    }

    private fun awaitRange(active: ActiveStream, start: Long, endExclusive: Long) {
        if (endExclusive <= start) return
        val first = active.pieceAt(start)
        val last = active.pieceAt(endExclusive - 1)
        var lastVerified = -1
        var lastChangeAt = System.currentTimeMillis()
        val waitStartedAt = lastChangeAt
        var announced = false

        while (true) {
            checkActive(active)
            if (active.pausedForStorage) throw IOException(LOW_STORAGE_MESSAGE)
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
            } else {
                val now = System.currentTimeMillis()
                if (now - lastChangeAt > STALL_TIMEOUT_MS) {
                    // Pieces for this range are standing still, but the swarm may be busy
                    // elsewhere: a measured play pulled 1.2 MB/s from 18 peers while the head of
                    // the file did not move, and failing at 25 s turned a slow start into "the
                    // stream connection failed". While bytes keep arriving, keep waiting.
                    val rate = swarmRate(active)
                    val swarmBusy = rate >= MIN_ACTIVE_RATE_BPS
                    if (!swarmBusy || now - waitStartedAt > ACTIVE_STALL_TIMEOUT_MS) {
                        android.util.Log.i(
                            PLAYBACK_LOG_TAG,
                            "range pieces $first..$last stalled ${now - lastChangeAt} ms " +
                                "waited ${now - waitStartedAt} ms at $rate B/s, $verified of " +
                                "${last - first + 1} present",
                        )
                        throw IOException("No peers are sending the parts needed for this position.")
                    }
                }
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

    private fun prioritizeWindow(active: ActiveStream, start: Long, endInclusive: Long, reader: Any? = null) {
        if (active.closed) return
        val windowStart = active.pieceAt(start)
        val windowEnd = minOf(
            active.lastPiece,
            active.pieceAt(endInclusive.coerceAtLeast(start)) + readAheadPieces(active),
        )
        val window = windowStart..windowEnd
        synchronized(active.priorityLock) {
            if (active.closed) return
            if (reader != null && active.readerWindows.put(reader, window) == window) return
            val previous = active.latestWindow
            active.latestWindow = window
            updateWantedPieces(active)
            // A jump is a seek (or the first window): a deadline makes libtorrent ask another
            // peer instead of waiting on a slow one for the pieces the player is about to read.
            // Only worth it on a swarm that can answer. Measured on a phone: at 58 KB/s from a
            // thin swarm every deadline expired, the peers that had the head were snubbed, and
            // 25 MB arrived elsewhere while the two pieces the player needed never did.
            val jumped = previous == null || windowStart !in previous
            if (jumped && swarmRate(active) >= DEADLINE_MIN_RATE_BPS) {
                val deadlineEnd = minOf(windowEnd, windowStart + SEEK_DEADLINE_PIECES - 1)
                for (piece in windowStart..deadlineEnd) {
                    runCatching { active.handle.setPieceDeadline(piece, SEEK_DEADLINE_MS) }
                }
            }
        }
    }

    /** Keep container headers and each reader's window wanted, including guests on the LAN. */
    private fun updateWantedPieces(active: ActiveStream, reset: Boolean = false) {
        val head = active.firstPiece..active.pieceAt(initialWindow(active))
        val tail = if (active.fileSize > TAIL_BYTES) {
            active.pieceAt(active.fileSize - TAIL_BYTES)..active.lastPiece
        } else {
            IntRange.EMPTY
        }
        val windows = buildList {
            active.latestWindow?.let { add(it) }
            addAll(active.readerWindows.values)
        }
        val wanted = buildSet {
            addAll(head)
            addAll(tail)
            windows.forEach { addAll(it) }
        }
        // Only the pieces the player is about to read are urgent. Everything else in the window
        // still downloads, but at the default priority, so the swarm finishes the next few
        // megabytes instead of spreading requests over a whole minute of film. Measured on a
        // phone: 121 s to the first frame with 33 peers while every wanted piece was equally
        // urgent.
        val urgent = buildSet {
            addAll(active.firstPiece..active.pieceAt(HEAD_URGENT_BYTES))
            addAll(tail)
            windows.forEach { window ->
                addAll(window.first..minOf(window.last, window.first + urgentPieces(active) - 1))
            }
        }
        if (reset || active.wantedPieces.isEmpty()) {
            val priorities = Priority.array(Priority.IGNORE, active.info.numPieces())
            for (piece in wanted) {
                priorities[piece] = if (piece in urgent) Priority.TOP_PRIORITY else Priority.DEFAULT
            }
            runCatching { active.handle.prioritizePieces(priorities) }
        } else {
            for (piece in active.wantedPieces) {
                if (piece !in wanted) runCatching {
                    active.handle.resetPieceDeadline(piece)
                    active.handle.piecePriority(piece, Priority.IGNORE)
                }
            }
            for (piece in wanted) {
                val nowUrgent = piece in urgent
                val wasUrgent = piece in active.urgentPieces
                if (piece !in active.wantedPieces || nowUrgent != wasUrgent) {
                    runCatching {
                        active.handle.piecePriority(
                            piece,
                            if (nowUrgent) Priority.TOP_PRIORITY else Priority.DEFAULT,
                        )
                    }
                }
            }
        }
        active.wantedPieces = wanted
        active.urgentPieces = urgent
    }

    /** Bytes per second the whole torrent is pulling right now. */
    private fun swarmRate(active: ActiveStream): Long =
        runCatching { active.handle.status().downloadPayloadRate().toLong() }.getOrNull() ?: 0L

    /** The urgent slice of a read window, in pieces, capped so it stays a few megabytes. */
    private fun urgentPieces(active: ActiveStream): Int =
        (READ_URGENT_BYTES / active.pieceLength.coerceAtLeast(1)).toInt().coerceIn(2, 64)

    /** Read ahead by roughly a fixed byte window, not a fixed piece count. */
    private fun readAheadPieces(active: ActiveStream): Int =
        (WINDOW_BYTES / active.pieceLength.coerceAtLeast(1)).toInt().coerceIn(2, 192)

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

    // -------------------------------------------------------------------------------------------
    // Torrent lifecycle
    // -------------------------------------------------------------------------------------------

    private fun startMonitor() {
        monitor?.cancel()
        monitor = scope.launch {
            while (isActive && !closed) {
                val active = activeRef.get() ?: break
                try {
                    if (!storage.hasSpace()) {
                        if (!active.pausedForStorage) {
                            active.handle.unsetFlags(TorrentFlags.AUTO_MANAGED)
                            active.handle.pause()
                            active.pausedForStorage = true
                            fail(LOW_STORAGE_MESSAGE)
                        }
                        delay(1_000)
                        continue
                    }
                    if (active.pausedForStorage) {
                        active.handle.setFlags(TorrentFlags.AUTO_MANAGED)
                        active.handle.resume()
                        active.pausedForStorage = false
                        mutableStatus.value = EngineStatus(phase = EnginePhase.READY, message = active.name)
                    }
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
                    android.util.Log.i("TandemPlayback", "metadata after ${System.currentTimeMillis() - startedAt} ms")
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

    @Synchronized
    private fun ensureSession(): SessionManager {
        if (closed) throw EngineException("The built-in engine has been closed.")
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

    /** Keep the descriptor so replay can skip peer discovery for metadata. */
    private val cacheListener = object : AlertListener {
        override fun types(): IntArray = intArrayOf(AlertType.METADATA_RECEIVED.swig(), AlertType.FILE_PRIO.swig())

        override fun alert(alert: Alert<*>) {
            if (alert is FilePrioAlert) {
                // This runs on libtorrent's own thread, where a throw kills the process. A
                // torrent removed between this alert being queued and now has an invalid handle.
                try {
                    val active = activeRef.get() ?: return
                    if (alert.handle().infoHash()?.toHex()?.lowercase() != active.hash) return
                    synchronized(active.priorityLock) {
                        // File priorities update asynchronously and can reset every piece's priority.
                        if (!active.closed) updateWantedPieces(active, reset = true)
                    }
                } catch (_: Exception) {
                    // Handle was invalidated while the alert was in flight.
                }
                return
            }
            val metadata = alert as? MetadataReceivedAlert ?: return
            try {
                val handle = metadata.handle()
                val hash = handle.infoHash()?.toHex()?.let(::normalizeHash) ?: return
                val info = readInfo(handle)
                metadataSignals[hash]?.complete(Unit)
                if (info != null) writeTorrent(hash, info)
            } catch (e: Exception) {
                android.util.Log.w("TandemPlayback", "torrent cache write failed: ${e.message}")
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
            storage.writeMetadata(hash, bytes)
        }
    }

    private suspend fun addTorrent(
        session: SessionManager,
        hash: String,
        trackers: List<String>,
        cached: TorrentInfo?,
    ): Download {
        val id = Sha1Hash.parseHex(hash)
        // A new episode can share the previous torrent hash. libtorrent removes asynchronously.
        val removed = withTimeoutOrNull(2_000) {
            while (session.find(id)?.isValid == true) delay(20)
            true
        }
        if (removed != true) throw EngineException("The previous torrent is still closing. Try again.")
        val directory = sessionDirectory ?: storage.openSession().also { sessionDirectory = it }
        val download = storage.newDownload(directory)
        try {
            val magnet = MagnetBuilder.build(hash, Trackers.withDefaults(trackers))
            val params = AddTorrentParams.parseMagnetUri(magnet).apply {
                if (cached != null) torrentInfo = cached
                savePath = download.absolutePath
                storageMode = StorageMode.STORAGE_MODE_SPARSE
                flags = flags.or_(torrentFlags()).or_(TorrentFlags.DUPLICATE_IS_ERROR)
            }
            val error = ErrorCode(error_code())
            val handle = SessionHandle(session.swig()).addTorrent(params, error)
            if (!handle.isValid) throw EngineException("The torrent couldn't be added.")
            return Download(hash, handle, download)
        } catch (e: Exception) {
            download.deleteRecursively()
            throw e
        }
    }

    private fun cachedInfo(hash: String): TorrentInfo? {
        val file = storage.metadataFile(hash)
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

    private fun ensureServer(): HttpRangeServer = synchronized(serverLock) {
        if (closed) throw EngineException("The built-in engine has been closed.")
        val current = server
        if (current != null && current.boundPort > 0) return current

        val created = HttpRangeServer(port)
        created.start { request -> handleRequest(request) }
        server = created
        created
    }

    @Synchronized
    private fun stopSession() {
        val session = manager
        if (runCatching { session?.stop() }.isSuccess) {
            sessionDirectory?.let(storage::closeSession)
        }
        manager = null
        sessionDirectory = null
    }

    private fun removeTorrent(handle: TorrentHandle) {
        try {
            manager?.remove(handle, SessionHandle.DELETE_FILES)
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

        @Volatile
        var pausedForStorage = false

        val priorityLock = Any()
        val readerWindows = HashMap<Any, IntRange>()
        var latestWindow: IntRange? = null
        var wantedPieces: Set<Int> = emptySet()
        var urgentPieces: Set<Int> = emptySet()

        fun close() {
            closed = true
        }

        fun pieceAt(offset: Long): Int {
            val global = torrentOffset + offset.coerceIn(0, (fileSize - 1).coerceAtLeast(0))
            val piece = (global / pieceLength.coerceAtLeast(1)).toInt()
            return piece.coerceIn(firstPiece, lastPiece)
        }
    }

    private class Download(val hash: String, val handle: TorrentHandle, val directory: File)

    private companion object {
        const val CHUNK_BYTES = 256 * 1024
        /**
         * Read-ahead window in bytes; converted to pieces with the torrent's piece length.
         * Measured on the phone: 8 MB is six seconds of a 1080p film, so the player's own buffer
         * could never fill past that and a single slow piece stopped playback for 22 seconds.
         * 48 MB is roughly half a minute of the same stream, which is the buffer the player asks
         * for, and it gives the swarm something to work on ahead of the play head.
         */
        const val WINDOW_BYTES = 48L * 1024 * 1024
        /** The head of the file the container needs before anything can be decoded. */
        const val HEAD_URGENT_BYTES = 4L * 1024 * 1024
        /** The slice ahead of the play head that is topped over the rest of the window. */
        const val READ_URGENT_BYTES = 4L * 1024 * 1024
        const val INITIAL_WINDOW_BYTES = 16L * 1024 * 1024
        const val TAIL_BYTES = 2L * 1024 * 1024
        const val POLL_MS = 20L
        const val STALL_TIMEOUT_MS = 25_000L
        /** Below this the swarm looks idle, so a still range really is dead. */
        const val MIN_ACTIVE_RATE_BPS = 64L * 1024
        /** Longest a single range may wait while the swarm is still delivering bytes. */
        const val ACTIVE_STALL_TIMEOUT_MS = 60_000L
        const val METADATA_TIMEOUT_MS = 60_000L
        /** Cap on the metadata wait inside a warm-up; a play still does the real waiting. */
        const val PRELOAD_METADATA_MS = 20_000L
        const val SEEK_DEADLINE_PIECES = 12
        const val SEEK_DEADLINE_MS = 5_000
        /** Below this the swarm cannot answer a deadline, so setting one only snubs peers. */
        const val DEADLINE_MIN_RATE_BPS = 512L * 1024
        const val LOW_STORAGE_MESSAGE = "Free some space on this phone to use the built-in player."
        val HASH = Regex("^[a-f0-9]{40}$")
    }
}

private const val PLAYBACK_LOG_TAG = "TandemPlayback"
