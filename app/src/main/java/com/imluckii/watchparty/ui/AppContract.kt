package com.imluckii.watchparty.ui

import androidx.media3.exoplayer.ExoPlayer
import com.imluckii.watchparty.data.CatalogRail
import com.imluckii.watchparty.data.MediaItem
import com.imluckii.watchparty.data.Episode
import com.imluckii.watchparty.data.StreamOption
import com.imluckii.watchparty.engine.EngineMode
import com.imluckii.watchparty.engine.EngineStatus
import com.imluckii.watchparty.sync.RoomSession
import com.imluckii.watchparty.update.UpdateState
import kotlinx.coroutines.flow.StateFlow

enum class AppTab { DISCOVER, SEARCH, PARTY, SETTINGS }

data class AppSettings(
    val name: String = "",
    val engineMode: EngineMode = EngineMode.STREMIO,
    val stremioUrl: String = "http://127.0.0.1:11470",
    val localRooms: Boolean = true,
    val relayUrl: String = "wss://stremio.imlucky.me/sync",
)

data class PlaybackUi(
    val visible: Boolean = false,
    val expanded: Boolean = true,
    val title: String = "",
    val poster: String? = null,
    val playing: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val bufferedMs: Long = 0,
    val buffering: Boolean = false,
    val error: String? = null,
    val sourceLabel: String = "",
)

data class PlayerTrack(val id: String, val label: String, val selected: Boolean)

data class UiState(
    val tab: AppTab = AppTab.DISCOVER,
    val rails: List<CatalogRail> = emptyList(),
    val loadingHome: Boolean = true,
    val homeError: String? = null,
    val query: String = "",
    val searchResults: List<MediaItem> = emptyList(),
    val searching: Boolean = false,
    val searchError: String? = null,
    val detail: MediaItem? = null,
    val loadingDetail: Boolean = false,
    val detailError: String? = null,
    val selectedSeason: Int = 1,
    val selectedEpisode: Episode? = null,
    val sourceSheet: Boolean = false,
    val loadingSources: Boolean = false,
    val sources: List<StreamOption> = emptyList(),
    val sourceError: String? = null,
    val playback: PlaybackUi = PlaybackUi(),
    val engineStatus: EngineStatus = EngineStatus(),
    val engineAvailable: Boolean? = null,
    val settings: AppSettings = AppSettings(),
    val room: RoomSession = RoomSession(),
    val roomSheet: Boolean = false,
    val message: String? = null,
    val audioTracks: List<PlayerTrack> = emptyList(),
    val subtitleTracks: List<PlayerTrack> = emptyList(),
    val update: UpdateState = UpdateState(),
)

interface WatchPartyModel {
    val state: StateFlow<UiState>
    val player: ExoPlayer
    fun selectTab(tab: AppTab)
    fun refreshHome()
    fun search(query: String)
    fun openMedia(item: MediaItem)
    fun closeDetail()
    fun selectSeason(season: Int)
    fun selectEpisode(episode: Episode)
    fun showSources()
    fun dismissSources()
    fun play(source: StreamOption)
    fun closePlayer()
    fun minimizePlayer()
    fun expandPlayer()
    fun togglePlayback()
    fun seekTo(positionMs: Long)
    fun retryPlayback()
    fun selectTrack(id: String)
    fun hostRoom()
    fun joinRoom(raw: String)
    fun leaveRoom()
    fun request(kind: String)
    fun requestMovie(item: MediaItem)
    fun resolve(id: String, accepted: Boolean)
    fun kick(id: String)
    fun showRoom(show: Boolean)
    fun updateSettings(settings: AppSettings)
    fun probeEngine()
    fun openStremio()
    fun clearMessage()
    fun checkForUpdates()
    fun downloadUpdate()
    fun installUpdate()
    fun dismissUpdate()
}
