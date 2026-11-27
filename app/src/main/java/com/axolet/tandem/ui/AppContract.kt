package com.axolet.tandem.ui

import androidx.media3.common.text.Cue
import androidx.media3.exoplayer.ExoPlayer
import com.axolet.tandem.data.AddonHubEntry
import com.axolet.tandem.data.CatalogRail
import com.axolet.tandem.data.ContinueItem
import com.axolet.tandem.data.MediaItem
import com.axolet.tandem.data.Episode
import com.axolet.tandem.data.InstalledAddon
import com.axolet.tandem.data.StorageBucket
import com.axolet.tandem.data.StreamOption
import com.axolet.tandem.data.StremioAccount
import com.axolet.tandem.data.SubtitleOption
import com.axolet.tandem.engine.EngineMode
import com.axolet.tandem.engine.EngineStatus
import com.axolet.tandem.sync.GuestRequest
import com.axolet.tandem.sync.RoomSession
import com.axolet.tandem.update.UpdateState
import kotlinx.coroutines.flow.StateFlow

enum class AppTab { DISCOVER, SEARCH, PARTY, SETTINGS }

/** The three shapes the one "Server" setting can take. */
enum class EnginePreset { STREMIO_APP, BUILT_IN, CUSTOM }

data class AppSettings(
    val name: String = "",
    val engineMode: EngineMode = EngineMode.STREMIO,
    val stremioUrl: String = "http://127.0.0.1:11470",
    /** Last address typed under the Custom preset, so switching back restores it. */
    val customStremioUrl: String = "",
    /** Host on this phone's Wi-Fi instead of the relay. Off by default: a code works anywhere. */
    val localRooms: Boolean = false,
    val relayUrl: String = "wss://stremio.imlucky.me/sync",
    /** True once the first-run Together name was set; the prompt cannot be skipped. */
    val namePrompted: Boolean = false,
    /**
     * The Custom preset needs its own flag: its first address is the loopback default, so URL
     * alone cannot tell "this phone's Stremio app" from "a custom server not typed yet".
     */
    val engineCustom: Boolean = false,
    val subtitles: SubtitleStyle = SubtitleStyle(),
) {
    /**
     * The presets are a view over the real engine fields, so a build that already stored a
     * custom address keeps it without a migration.
     */
    val enginePreset: EnginePreset
        get() = when {
            engineMode == EngineMode.STANDALONE -> EnginePreset.BUILT_IN
            engineCustom -> EnginePreset.CUSTOM
            else -> EnginePreset.STREMIO_APP
        }

    companion object {
        const val DEFAULT_STREMIO_URL = "http://127.0.0.1:11470"
    }
}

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
    /** Series context, so the transport bar can offer next/previous episode. */
    val seriesId: String? = null,
    val season: Int = 0,
    val episode: Int = 0,
)

data class PlayerTrack(val id: String, val label: String, val selected: Boolean)

data class PlayerProgress(
    val positionMs: Long = 0,
    val bufferedMs: Long = 0,
    val durationMs: Long = 0,
)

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
    /** A guest is browsing Search to send the host a title, so a tap asks instead of opening. */
    val requestingTitle: Boolean = false,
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
    /** Plain-language result of the last Test, shown under the Server setting. */
    val engineTestMessage: String? = null,
    val settings: AppSettings = AppSettings(),
    /** False until the settings and library have been decoded off the main thread. */
    val settingsLoaded: Boolean = false,
    val room: RoomSession = RoomSession(),
    val roomSheet: Boolean = false,
    /** First-run Together setup: name, then a one-screen explainer. */
    val profilePrompt: Boolean = false,
    val online: Boolean = true,
    val message: String? = null,
    val audioTracks: List<PlayerTrack> = emptyList(),
    val subtitleTracks: List<PlayerTrack> = emptyList(),
    val update: UpdateState = UpdateState(),
    /** Host-side nudge for the newest guest ask; the full tray lives on the Together tab. */
    val requestToast: GuestRequest? = null,
    val library: List<MediaItem> = emptyList(),
    val watched: Set<String> = emptySet(),
    val continueWatching: List<ContinueItem> = emptyList(),
    val storage: List<StorageBucket> = emptyList(),
    val storageTotal: Long = 0,
    /** The signed-in Stremio account; null keeps library state on this phone only. */
    val account: StremioAccount? = null,
    val accountSheet: Boolean = false,
    val accountBusy: Boolean = false,
    val accountError: String? = null,
    val syncing: Boolean = false,
    val lastSyncAt: Long = 0,
    val syncMessage: String? = null,
    /** The installed addon set, in the order that decides sources and Discover rails. */
    val addons: List<InstalledAddon> = emptyList(),
    val addonSheet: Boolean = false,
    val addonBusy: Boolean = false,
    val addonError: String? = null,
    val addonMessage: String? = null,
    val addonHub: List<AddonHubEntry> = emptyList(),
    val addonHubVisible: Boolean = false,
    val addonHubLoading: Boolean = false,
    val addonHubError: String? = null,
    val subtitleSheet: Boolean = false,
    /** Subtitle tracks the installed addons offer for the title currently playing. */
    val addonSubtitles: List<SubtitleOption> = emptyList(),
    val selectedSubtitle: String? = null,
)

interface TandemModel {
    val state: StateFlow<UiState>
    val player: ExoPlayer
    /** Playback clock, kept out of [state] so the rest of the tree does not recompose twice a second. */
    val progress: StateFlow<PlayerProgress>
    /** Active subtitle cues, kept out of [state] so cue ticks only redraw the player overlay. */
    val cues: StateFlow<List<Cue>>
    /** Called by the activity once the first content frame is on screen. */
    fun onFirstFrame()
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
    fun nextEpisode()
    fun previousEpisode()
    fun hostRoom()
    fun joinRoom(raw: String)
    fun handleJoinLink(raw: String)
    fun updateJoinDraft(value: String)
    fun retryJoin()
    fun leaveRoom()
    fun request(kind: String)
    fun requestMovie(item: MediaItem)
    fun requestTitle()
    fun resolve(id: String, accepted: Boolean)
    fun dismissRequestToast()
    fun kick(id: String)
    fun showRoom(show: Boolean)
    fun updateSettings(settings: AppSettings)
    fun showSubtitleSettings(show: Boolean)
    fun updateSubtitleStyle(style: SubtitleStyle, persist: Boolean = true)
    fun selectEnginePreset(preset: EnginePreset)
    fun saveProfileName(name: String)
    fun dismissProfilePrompt()
    fun probeEngine()
    fun openStremio()
    fun clearMessage()
    fun checkForUpdates()
    fun downloadUpdate()
    fun installUpdate()
    fun dismissUpdate()
    fun toggleLibrary(item: MediaItem)
    fun toggleWatched(key: String, item: MediaItem? = null)
    fun openContinue(entry: ContinueItem)
    fun refreshStorage()
    fun clearStorage(bucketId: String)
    fun showAccount(show: Boolean)
    fun signIn(email: String, password: String)
    fun signInWithToken(token: String)
    fun signOut()
    fun syncNow()
    fun showAddons(show: Boolean)
    fun addAddon(url: String)
    fun removeAddon(transportUrl: String)
    fun toggleAddon(transportUrl: String, enabled: Boolean)
    fun moveAddon(transportUrl: String, up: Boolean)
    fun configureAddon(transportUrl: String)
    fun showAddonHub(show: Boolean)
    fun refreshAddonHub()
    fun selectSubtitle(subtitle: SubtitleOption?)
}
