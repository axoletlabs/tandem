package com.imluckii.watchparty.engine

import kotlinx.coroutines.flow.StateFlow

enum class EngineMode { STREMIO, STANDALONE }
enum class EnginePhase { IDLE, CHECKING, METADATA, BUFFERING, READY, ERROR }

data class EngineRequest(
    val infoHash: String,
    val fileIndex: Int? = null,
    val fileName: String? = null,
    val trackers: List<String> = emptyList(),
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
    suspend fun probe(): Boolean
    suspend fun prepare(request: EngineRequest): EngineMedia
    suspend fun stop()
}
