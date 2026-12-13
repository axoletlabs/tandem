package com.axolet.tandem.engine

import com.axolet.tandem.data.HttpResult
import com.axolet.tandem.data.HttpStatusException
import com.axolet.tandem.data.HttpTransport
import com.axolet.tandem.data.OkHttpTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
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
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

/**
 * Talks to Stremio's bundled streaming server over its local HTTP API.
 *
 * The engine is only ever used after [probe] (or [prepare]) has positively identified the
 * server. There is deliberately no fallback to StandaloneEngine: a remote or missing engine is a
 * user-visible error, never a silent switch that makes the room serve a different stream.
 */
class StremioEngine internal constructor(
    private val transport: HttpTransport,
    baseUrl: String,
    private val metadataWaitMs: Long = METADATA_WAIT_MS,
    private val statsPollMs: Long = 500L,
    private val detectionTtlMs: Long = DETECTION_TTL_MS,
) : TorrentEngine {

    constructor(
        client: OkHttpClient,
        baseUrl: String = DEFAULT_BASE_URL,
    ) : this(OkHttpTransport(client), baseUrl)

    private val base: String = baseUrl.trim().trimEnd('/').ifBlank { DEFAULT_BASE_URL }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val changeLock = Mutex()
    private val detectionLock = Mutex()

    /** A server on this phone can be told to "open STREMIO"; a remote one cannot. */
    private val localServer: Boolean = run {
        // Parsed as a URL: a bare split on ':' can never match the IPv6 loopback "[::1]:11470".
        val host = base.toHttpUrlOrNull()?.host
            ?: base.substringAfter("://").substringBefore(':').substringBefore('/')
        host == "127.0.0.1" || host == "localhost" || host == "::1"
    }

    private val mutableStatus = MutableStateFlow(EngineStatus())
    override val status: StateFlow<EngineStatus> = mutableStatus.asStateFlow()

    @Volatile
    private var monitor: Job? = null

    @Volatile
    private var activeHash: String? = null

    @Volatile
    private var detected = false

    /** When the last successful detection happened; 0 means "never". */
    @Volatile
    private var detectedAt = 0L

    @Volatile
    private var closed = false

    override suspend fun probe(force: Boolean): Boolean = withContext(Dispatchers.IO) {
        detectionLock.withLock {
            if (closed) return@withLock false
            val now = System.currentTimeMillis()
            if (!force && detected && now - detectedAt in 0 until detectionTtlMs) {
                return@withLock true
            }
            val ready = detect() && !closed
            detected = ready
            detectedAt = if (ready) now else 0L
            ready
        }
    }

    override suspend fun prepare(request: EngineRequest): EngineMedia = withContext(Dispatchers.IO) {
        changeLock.withLock {
            checkOpen()
            val hash = normalizeHash(request.infoHash)
                ?: throw EngineException("That source has an invalid info hash.")

            mutableStatus.value = EngineStatus(EnginePhase.CHECKING, "Connecting to Stremio…")
            if (!probe()) {
                checkOpen()
                val message = if (localServer) {
                    "Open STREMIO on this phone, then try again."
                } else {
                    "Couldn't reach your Stremio server. Check the address and network."
                }
                fail(message)
                throw EngineException(message)
            }
            checkOpen()

            monitor?.cancel()
            monitor = null
            val previousHash = activeHash
            activeHash = null
            var committed = false
            try {
                mutableStatus.value = EngineStatus(EnginePhase.METADATA, "Loading torrent…")
                val stats = waitForMetadata(hash, request)
                checkOpen()
                val files = stats.files.map { TorrentFileEntry(it.index, it.name, it.path, it.length) }
                val guessed = stats.guessedFileIndex?.takeIf { it >= 0 }
                val index = FileSelection.pick(files, request.fileIndex, request.fileName, guessed)
                    ?: guessed?.takeIf { files.isEmpty() }
                    ?: throw EngineException("The engine didn't report which file to play. Try another source.")
                val name = files.firstOrNull { it.index == index }?.name ?: stats.streamName ?: stats.name ?: "Ready"

                activeHash = hash
                mutableStatus.value = EngineStatus(
                    phase = EnginePhase.READY,
                    message = name,
                    progress = clamp(stats.streamProgress) ?: 0f,
                    downloadBytesPerSecond = stats.downloadSpeed,
                    peers = stats.peers,
                )
                startMonitor(hash, index, name)
                committed = true
                EngineMedia("$base/$hash/$index", hash, index)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = createFailureMessage(e)
                if (!closed) fail(message)
                throw EngineException(message, e)
            } finally {
                if (!committed) withContext(NonCancellable) { remove(hash) }
                if (previousHash != null && previousHash != hash) {
                    scope.launch {
                        changeLock.withLock {
                            if (activeHash != previousHash) remove(previousHash)
                        }
                    }
                }
            }
        }
    }

    private data class MetadataUpdate(
        val stats: StremioStats?,
        val createError: Exception? = null,
    )

    /** Stats can expose a usable file while the create response is still on the wire. */
    private suspend fun waitForMetadata(hash: String, request: EngineRequest): StremioStats = coroutineScope {
        val updates = Channel<MetadataUpdate>(Channel.BUFFERED)
        val create = launch {
            val result = try {
                val response = transport.execute(
                    "POST", "$base/$hash/create", createBody(request), "application/json", CREATE_TIMEOUT_MS,
                )
                val stats = parseStatsOrNull(response.body)
                if (!stats?.error.isNullOrBlank() && stats?.files.isNullOrEmpty()) {
                    MetadataUpdate(null, EngineException(stats!!.error!!))
                } else {
                    MetadataUpdate(stats)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MetadataUpdate(null, e)
            }
            updates.send(result)
        }
        val poll = launch {
            delay(statsPollMs)
            while (isActive) {
                val stats = get("$base/$hash/stats.json", STATS_TIMEOUT_MS)?.let { parseStatsOrNull(it.body) }
                updates.send(MetadataUpdate(stats))
                delay(statsPollMs)
            }
        }

        val started = System.currentTimeMillis()
        var lastNoteAt = started
        var latest: StremioStats? = null
        var failure: Exception? = null
        try {
            withTimeoutOrNull(metadataWaitMs) {
                while (true) {
                    val update = updates.receive()
                    checkOpen()
                    update.createError?.let { error ->
                        failure = error
                        if (error is EngineException || error is HttpStatusException && error.code in REJECTED_CREATE_CODES) {
                            throw EngineException(createFailureMessage(error), error)
                        }
                    }
                    val stats = update.stats?.takeIf { it.infoHash == null || it.infoHash == hash }
                    if (stats != null && (latest == null || stats.files.isNotEmpty() || stats.guessedFileIndex != null)) {
                        latest = stats
                    }
                    val known = latest
                    val guess = known?.guessedFileIndex?.takeIf { it >= 0 }
                    if (known?.files?.isNotEmpty() == true || (
                            guess != null && request.fileName.isNullOrBlank() &&
                                (request.fileIndex == null || request.fileIndex == guess)
                        )
                    ) break

                    val now = System.currentTimeMillis()
                    if (now - lastNoteAt >= 1_000) {
                        lastNoteAt = now
                        mutableStatus.value = EngineStatus(
                            phase = EnginePhase.METADATA,
                            message = when {
                                (stats?.peers ?: 0) > 0 -> "Getting the file list…"
                                now - started > 10_000 -> "Still looking for peers…"
                                else -> "Loading torrent…"
                            },
                            peers = stats?.peers ?: 0,
                            downloadBytesPerSecond = stats?.downloadSpeed ?: 0L,
                        )
                    }
                }
            }
            // The last expression of this block is the function's return value; the log call
            // must not become it.
            val resolved = latest ?: throw EngineException(createFailureMessage(failure), failure)
            android.util.Log.i(
                PLAYBACK_TAG,
                "stremio metadata after ${System.currentTimeMillis() - started} ms " +
                    "(${resolved.peers} peers)",
            )
            resolved
        } finally {
            create.cancel()
            poll.cancel()
        }
    }

    override suspend fun stop() = withContext(Dispatchers.IO) {
        changeLock.withLock {
            stopActive()
        }
    }

    private suspend fun stopActive() {
        monitor?.cancel()
        monitor = null
        val hash = activeHash
        activeHash = null
        mutableStatus.value = EngineStatus()
        if (hash != null) remove(hash)
    }

    private suspend fun remove(hash: String) {
        get("$base/$hash/remove", REMOVE_TIMEOUT_MS)
    }

    override fun close() {
        if (closed) return
        closed = true
        scope.cancel()
        mutableStatus.value = EngineStatus()
        Thread({
            kotlinx.coroutines.runBlocking { changeLock.withLock { stopActive() } }
        }, "tandem-stremio-close").apply { isDaemon = true }.start()
    }

    private fun checkOpen() {
        if (closed) throw EngineException("The Stremio engine has been closed.")
    }

    private fun startMonitor(hash: String, index: Int, fallbackName: String) {
        monitor = scope.launch {
            while (isActive && !closed) {
                val response = get("$base/$hash/$index/stats.json", 8_000)
                val stats = response
                    ?.takeIf { it.code in 200..299 }
                    ?.let { parseStatsOrNull(it.body) }
                if (stats != null) {
                    mutableStatus.update { current ->
                        current.copy(
                            progress = clamp(stats.streamProgress) ?: current.progress,
                            downloadBytesPerSecond = stats.downloadSpeed,
                            peers = stats.peers,
                            message = stats.streamName ?: fallbackName,
                        )
                    }
                }
                delay(2_000)
            }
        }
    }

    private suspend fun detect(): Boolean {
        val settings = get("$base/settings", 2_500)
        if (settings == null || settings.code !in 200..299) return false
        if (!StremioProtocol.looksLikeSettings(settings.body)) return false

        val stats = get("$base/stats.json", 2_500)
        if (stats != null && stats.code in 200..299 && StremioProtocol.looksLikeStats(stats.body)) {
            return true
        }
        val network = get("$base/network-info", 2_500)
        return network != null &&
            network.code in 200..299 &&
            StremioProtocol.looksLikeStats(network.body)
    }

    private fun createBody(request: EngineRequest): String = buildJsonObject {
        put(
            "announce",
            buildJsonArray {
                Trackers.withDefaults(request.trackers).forEach { add(it) }
            },
        )
        val name = request.fileName?.trim()?.takeIf { it.isNotEmpty() }
        if (name != null) {
            // `fileMustInclude` is the server's exact filter; `guessFileIdx` is its fallback
            // heuristic. Both are advisory: the file index is still resolved from the real file
            // list once metadata arrives.
            put("fileMustInclude", buildJsonArray { add(name) })
            put("guessFileIdx", name)
        }
    }.toString()

    private fun createFailureMessage(error: Exception?): String = when (error) {
        null -> "The Stremio engine couldn't start this torrent."
        is HttpStatusException -> {
            val detail = parseStatsOrNull(error.responseBody)?.error
            detail ?: "The Stremio engine couldn't start this torrent (${error.code})."
        }
        is EngineException -> error.message ?: "The Stremio engine couldn't start this torrent."
        else -> error.message?.takeIf { it.isNotBlank() }
            ?: "The Stremio engine couldn't start this torrent."
    }

    private suspend fun get(url: String, timeoutMs: Long): HttpResult? = try {
        transport.execute("GET", url, timeoutMs = timeoutMs)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private fun parseStatsOrNull(body: String): StremioStats? = try {
        StremioProtocol.parseStats(body)
    } catch (e: Exception) {
        null
    }

    private fun fail(message: String) {
        mutableStatus.value = EngineStatus(phase = EnginePhase.ERROR, message = message)
    }

    private fun clamp(value: Float?): Float? =
        value?.coerceIn(0f, 1f)

    private fun normalizeHash(value: String): String? {
        val clean = value.trim().lowercase()
        return clean.takeIf { INFO_HASH.matches(it) }
    }

    private companion object {
        const val DEFAULT_BASE_URL = "http://127.0.0.1:11470"
        const val DETECTION_TTL_MS = 10_000L
        const val CREATE_TIMEOUT_MS = 20_000L
        const val METADATA_WAIT_MS = 30_000L
        const val STATS_TIMEOUT_MS = 8_000L
        const val REMOVE_TIMEOUT_MS = 3_000L

        /** The server refused to start the torrent, so polling for metadata cannot help. */
        val REJECTED_CREATE_CODES = setOf(400, 403, 404, 410, 422)
        val INFO_HASH = Regex("^[a-f0-9]{40}$")
    }
}

private const val PLAYBACK_TAG = "TandemPlayback"
