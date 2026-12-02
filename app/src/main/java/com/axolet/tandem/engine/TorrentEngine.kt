package com.axolet.tandem.engine

import kotlinx.coroutines.flow.StateFlow

enum class EngineMode { STREMIO, STANDALONE }
enum class EnginePhase { IDLE, CHECKING, METADATA, BUFFERING, READY, ERROR }

data class EngineRequest(
    val infoHash: String,
    val fileIndex: Int? = null,
    val fileName: String? = null,
    val trackers: List<String> = emptyList(),
    /** Where playback will start, so the engine prioritises that region instead of the head. */
    val startOffsetMs: Long = 0,
    val durationMs: Long = 0,
)

data class EngineMedia(val url: String, val infoHash: String, val fileIndex: Int)

data class EngineStatus(
    val phase: EnginePhase = EnginePhase.IDLE,
    val message: String = "",
    val progress: Float = 0f,
    val downloadBytesPerSecond: Long = 0,
    val peers: Int = 0,
)

interface TorrentEngine : AutoCloseable {
    val status: StateFlow<EngineStatus>
    suspend fun probe(force: Boolean = false): Boolean
    suspend fun prepare(request: EngineRequest): EngineMedia
    suspend fun stop()

    /**
     * Warm metadata and peer discovery for a hash the user is likely to play next, without
     * downloading video data. Engines that resolve everything at prepare time ignore this.
     */
    suspend fun preload(infoHash: String, trackers: List<String>) = Unit

    /** Drop the warm-up started by [preload] when the user moved on. */
    fun cancelPreload() = Unit
}
