package com.imluckii.cinepair.ui

import androidx.media3.exoplayer.ExoPlayer
import com.imluckii.cinepair.data.CatalogRail
import com.imluckii.cinepair.data.MediaItem
import com.imluckii.cinepair.data.Episode
import com.imluckii.cinepair.data.StreamOption
import com.imluckii.cinepair.engine.EngineMode
import com.imluckii.cinepair.engine.EngineStatus
import com.imluckii.cinepair.sync.RoomSession
import com.imluckii.cinepair.update.UpdateState
import kotlinx.coroutines.flow.StateFlow

enum class AppTab { DISCOVER, SEARCH, PARTY, SETTINGS }

data class AppSettings(
    val name: String = "",
    val engineMode: EngineMode = EngineMode.STREMIO,
    val stremioUrl: String = "http://127.0.0.1:11470",
    /** Host on this phone's Wi-Fi instead of the relay. Off by default: a code works anywhere. */
    val localRooms: Boolean = false,
    val relayUrl: String = "wss://stremio.imlucky.me/sync",
    /** True once the first-run Together name was set; the prompt cannot be skipped. */
    val namePrompted: Boolean = false,
)

data class PlaybackUi(
    val visible: Boolean = false,
    val expanded: Boolean = true,
    val title: String = "",
    val poster: String? = null,
    val playing: Boolean = false,
    val ended: Boolean = false,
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
    /** Prefilled room code from an incoming universal link or QR scan. */
    val joinDraft: String = "",
    /** Increments on a Search-tab double tap; the screen focuses its field on change. */
    val searchFocus: Int = 0,
    val sourceSheet: Boolean = false,
    val loadingSources: Boolean = false,
    val sources: List<StreamOption> = emptyList(),
    val sourceError: String? = null,
    val playback: PlaybackUi = PlaybackUi(),
    val engineStatus: EngineStatus = EngineStatus(),
    /** True while the explicit Settings probe is running. */
    val engineChecking: Boolean = false,
    val engineAvailable: Boolean? = null,
    val settings: AppSettings = AppSettings(),
    val room: RoomSession = RoomSession(),
    val roomSheet: Boolean = false,
    /** First-run Together setup: name, then a one-screen explainer. */
    val profilePrompt: Boolean = false,
    val online: Boolean = true,
    val message: String? = null,
    val audioTracks: List<PlayerTrack> = emptyList(),
    val subtitleTracks: List<PlayerTrack> = emptyList(),
    val update: UpdateState = UpdateState(),
)

interface CinepairModel {
    val state: StateFlow<UiState>
    val player: ExoPlayer
    fun selectTab(tab: AppTab)
    fun refreshHome()
    fun search(query: String)
    fun openMedia(item: MediaItem)
    fun closeDetail()
    fun selectSeason(season: Int)
    fun selectEpisode(episode: Episode)
    fun focusSearch()
    fun openImdb(id: String)
    fun showSources()
    fun dismissSources()
    fun play(source: StreamOption)
    fun closePlayer()
    /** Leave the player without tearing down the room; playback stops, chrome returns. */
    fun minimizePlayer()
    fun expandPlayer()
    fun togglePlayback()
    fun seekTo(positionMs: Long)
    fun retryPlayback()
    fun useBuiltInEngine()
    fun selectTrack(id: String)
    fun hostRoom()
    fun joinRoom(raw: String)
    fun handleJoinLink(raw: String)
    fun updateJoinDraft(value: String)
    fun retryJoin()
    fun leaveRoom()
    fun request(kind: String)
    fun requestMovie(item: MediaItem)
    fun resolve(id: String, accepted: Boolean)
    fun kick(id: String)
    fun showRoom(show: Boolean)
    fun updateSettings(settings: AppSettings)
    fun saveProfileName(name: String)
    fun dismissProfilePrompt()
    fun probeEngine()
    fun openStremio()
    fun clearMessage()
    fun checkForUpdates()
    fun downloadUpdate()
    fun installUpdate()
    fun dismissUpdate()
}
