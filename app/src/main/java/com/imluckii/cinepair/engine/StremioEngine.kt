package com.imluckii.cinepair.engine

import com.imluckii.cinepair.data.HttpResult
import com.imluckii.cinepair.data.HttpStatusException
import com.imluckii.cinepair.data.HttpTransport
import com.imluckii.cinepair.data.OkHttpTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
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

    private val mutableStatus = MutableStateFlow(EngineStatus())
    override val status: StateFlow<EngineStatus> = mutableStatus.asStateFlow()

    @Volatile
    private var monitor: Job? = null

    @Volatile
    private var activeHash: String? = null

    @Volatile
    private var detected = false

    @Volatile
    private var detectedAt = 0L

    @Volatile
    private var closed = false

    override suspend fun probe(): Boolean = withContext(Dispatchers.IO) {
        if (closed) return@withContext false
        val now = System.currentTimeMillis()
        if (detected && now - detectedAt <= detectionTtlMs) return@withContext true

        mutableStatus.value = EngineStatus(
            phase = EnginePhase.CHECKING,
            message = "Looking for the Stremio engine…",
        )
        val found = detect()
        detected = found
        detectedAt = if (found) now else 0L
        mutableStatus.value = EngineStatus(
            phase = EnginePhase.IDLE,
            message = if (found) "Stremio engine ready" else "Stremio engine not found",
        )
        found
    }

    override suspend fun prepare(request: EngineRequest): EngineMedia =
        withContext(Dispatchers.IO) {
            if (closed) throw EngineException("The Stremio engine has been closed.")
            changeLock.withLock {
                val hash = normalizeHash(request.infoHash)
                    ?: throw EngineException("That source has an invalid info hash.")

                val now = System.currentTimeMillis()
                if (!detected || now - detectedAt > detectionTtlMs) {
                    detected = detect()
                    detectedAt = if (detected) now else 0L
                }
                if (!detected) {
                    val message =
                        "The Stremio engine isn't running. Start STREMIO on this phone, or choose " +
                            "the built-in engine."
                    fail(message)
                    throw EngineException(message)
                }

                monitor?.cancel()
                monitor = null
                mutableStatus.value = EngineStatus(
                    phase = EnginePhase.METADATA,
                    message = "Loading torrent…",
                )

                var stats: StremioStats? = null
                var createFailure: Exception? = null
                try {
                    val body = createBody(request)
                    val response = transport.execute(
                        method = "POST",
                        url = "$base/$hash/create",
                        body = body,
                        contentType = "application/json",
                        timeoutMs = CREATE_TIMEOUT_MS,
                    )
                    stats = parseStatsOrNull(response.body)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    createFailure = e
                }

                // `create` can time out while the server is still obtaining metadata. Asking
                // for stats is cheap and avoids failing a torrent that is already starting.
                val startedAt = System.currentTimeMillis()
                val deadline = startedAt + metadataWaitMs
                var lastNoteAt = 0L
                while (System.currentTimeMillis() < deadline) {
                    val snapshot = stats
                    if (snapshot != null && snapshot.files.isNotEmpty()) break
                    currentCoroutineContext().ensureActive()
                    if (closed) throw EngineException("The Stremio engine has been closed.")
                    val now = System.currentTimeMillis()
                    if (now - lastNoteAt >= 1_000) {
                        lastNoteAt = now
                        mutableStatus.update { current ->
                            current.copy(
                                phase = EnginePhase.METADATA,
                                message = when {
                                    snapshot == null && createFailure != null -> "Waiting for the engine…"
                                    (snapshot?.peers ?: 0) > 0 -> "Getting the file list…"
                                    now - startedAt > 12_000 -> "Still looking for peers…"
                                    else -> "Loading torrent…"
                                },
                                peers = snapshot?.peers ?: current.peers,
                                downloadBytesPerSecond = snapshot?.downloadSpeed ?: current.downloadBytesPerSecond,
                            )
                        }
                    }
                    delay(statsPollMs)
                    val response = get("$base/$hash/stats.json", 10_000) ?: continue
                    if (response.code in 200..299) {
                        stats = parseStatsOrNull(response.body) ?: stats
                    }
                }
                android.util.Log.i(
                    "CinepairPlayback",
                    "stremio metadata after ${System.currentTimeMillis() - startedAt} ms",
                )

                if (closed) throw EngineException("The Stremio engine has been closed.")
                val parsed = stats
                if (parsed == null) {
                    val message = createFailureMessage(createFailure)
                    fail(message)
                    throw EngineException(message, createFailure)
                }
                if (parsed.error != null && parsed.files.isEmpty()) {
                    val message = parsed.error
                    fail(message)
                    throw EngineException(message)
                }

                val entries = parsed.files.map {
                    TorrentFileEntry(
                        index = it.index,
                        name = it.name,
                        path = it.path,
                        length = it.length,
                    )
                }
                val guessed = parsed.guessedFileIndex?.takeIf { it >= 0 }
                val index = FileSelection.pick(
                    files = entries,
                    requested = request.fileIndex,
                    requestedName = request.fileName,
                    guessed = guessed,
                ) ?: guessed ?: run {
                    val message = "The engine didn't report which file to play. Try another source."
                    fail(message)
                    throw EngineException(message)
                }

                activeHash = hash
                val name = entries.firstOrNull { it.index == index }?.name
                    ?: parsed.streamName
                    ?: parsed.name
                    ?: "Ready"
                mutableStatus.value = EngineStatus(
                    phase = EnginePhase.READY,
                    message = name,
                    progress = clamp(parsed.streamProgress) ?: 0f,
                    downloadBytesPerSecond = parsed.downloadSpeed,
                    peers = parsed.peers,
                )
                startMonitor(hash, index, name)
                EngineMedia(
                    url = "$base/$hash/$index",
                    infoHash = hash,
                    fileIndex = index,
                )
            }
        }

    override suspend fun stop() = withContext(Dispatchers.IO) {
        monitor?.cancel()
        monitor = null
        val hash = activeHash
        activeHash = null
        if (hash != null) {
            try {
                transport.execute("GET", "$base/$hash/remove", timeoutMs = 3_000)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The server may already have dropped the torrent, or be shutting down.
            }
        }
        mutableStatus.value = EngineStatus(phase = EnginePhase.IDLE)
    }

    override fun close() {
        if (closed) return
        closed = true
        monitor?.cancel()
        monitor = null
        val hash = activeHash
        activeHash = null
        scope.cancel()
        mutableStatus.value = EngineStatus(phase = EnginePhase.IDLE)

        if (hash != null) {
            // Best-effort cleanup on a short-lived daemon thread so closing from the main
            // thread never blocks UI teardown.
            Thread({
                runCatching {
                    kotlinx.coroutines.runBlocking {
                        kotlinx.coroutines.withTimeoutOrNull(2_000) {
                            transport.execute("GET", "$base/$hash/remove", timeoutMs = 2_000)
                        }
                    }
                }
            }, "wp-stremio-remove").apply { isDaemon = true }.start()
        }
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
                (request.trackers + DefaultTrackers.PUBLIC)
                    .asSequence()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .forEach { add(it) }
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
        val INFO_HASH = Regex("^[a-f0-9]{40}$")
    }
}
