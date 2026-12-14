package com.axolet.tandem.ui

import androidx.compose.runtime.Immutable
import androidx.media3.common.text.Cue
import androidx.media3.exoplayer.ExoPlayer
import com.axolet.tandem.data.AddonHubEntry
import com.axolet.tandem.data.CatalogRail
import com.axolet.tandem.data.ContinueItem
import com.axolet.tandem.data.MediaItem
import com.axolet.tandem.data.Episode
import com.axolet.tandem.data.InstalledAddon
import com.axolet.tandem.data.SourceEntry
import com.axolet.tandem.data.StorageBucket
import com.axolet.tandem.data.StreamOption
import com.axolet.tandem.data.StremioAccount
import com.axolet.tandem.data.SubtitleOption
import com.axolet.tandem.engine.EngineMode
import com.axolet.tandem.engine.EngineStatus
import com.axolet.tandem.sync.GuestRequest
import com.axolet.tandem.sync.RoomSession
import com.axolet.tandem.sync.WatchRoom
import com.axolet.tandem.update.UpdateState
import kotlinx.coroutines.flow.StateFlow

enum class AppTab { DISCOVER, SEARCH, PARTY, SETTINGS }

/** The playback engine selected in Settings. */
enum class EnginePreset { STREMIO_APP, BUILT_IN, CUSTOM }

/**
 * Where the shelf lives. [STREMIO] mirrors the signed-in account in both directions; [LOCAL]
 * keeps every change on this phone and leaves the account untouched.
 */
enum class LibrarySource { LOCAL, STREMIO }

/** The steps a Stremio sync moves through, so the sheet can say what is actually happening. */
enum class SyncPhase { IDLE, PULLING, APPLYING, UPLOADING, ADDONS, DONE, FAILED }

data class SyncStatus(
    val phase: SyncPhase = SyncPhase.IDLE,
    /** Titles currently in the shelf after the last pull. */
    val pulled: Int = 0,
    /** Local records the last sync wrote back to the account. */
    val pushed: Int = 0,
    /** Addons the account had that this phone did not. */
    val addons: Int = 0,
    val at: Long = 0,
    val error: String? = null,
) {
    val busy: Boolean
        get() = phase == SyncPhase.PULLING || phase == SyncPhase.APPLYING ||
            phase == SyncPhase.UPLOADING || phase == SyncPhase.ADDONS
}

/**
 * The password-free sign-in Stremio's own clients use: Tandem shows a code and link as a QR,
 * the user approves it on Stremio's site, and Tandem polls until Stremio hands back the session.
 */
sealed interface LinkSignIn {
    data object Idle : LinkSignIn

    /** The code is still being created, or nobody has approved it yet. */
    data class Waiting(val code: String = "", val link: String = "") : LinkSignIn

    /** Stremio confirmed; Tandem is trading the key for a session. */
    data object SigningIn : LinkSignIn

    data class Failed(val message: String) : LinkSignIn
}

enum class LayoutMode(val label: String) {
    AUTO("Automatic"),
    PHONE("Phone"),
    TABLET("Tablet"),
    TV("TV");

    companion object {
        fun fromStoredValue(value: String?): LayoutMode = entries.firstOrNull { it.name == value } ?: AUTO
    }
}

data class AppSettings(
    val name: String = "",
    val engineMode: EngineMode = EngineMode.STANDALONE,
    val stremioUrl: String = "http://127.0.0.1:11470",
    /** Last address typed under the Custom preset, so switching back restores it. */
    val customStremioUrl: String = "",
    /** Host on this phone's Wi-Fi instead of the relay. Off by default: a code works anywhere. */
    val localRooms: Boolean = false,
    val relayUrl: String = WatchRoom.DEFAULT_RELAY_URL,
    /** True once the first-run Together name was set; the prompt cannot be skipped. */
    val namePrompted: Boolean = false,
    /** A custom server can also use the loopback address. */
    val engineCustom: Boolean = false,
    val subtitles: SubtitleStyle = SubtitleStyle(),
    /** The shelf source. Signing in turns this to [LibrarySource.STREMIO]. */
    val librarySource: LibrarySource = LibrarySource.LOCAL,
    val layoutMode: LayoutMode = LayoutMode.AUTO,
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

/**
 * True when a local change should be written to the account. Signing in is not enough: the shelf
 * source decides it, so a signed-in phone set to its own library never uploads a mark.
 */
fun AppSettings.syncsWithAccount(signedIn: Boolean): Boolean =
    signedIn && librarySource == LibrarySource.STREMIO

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
    val noSources: Boolean = false,
    /** Whether a step to the neighbouring episode leads anywhere. */
    val hasPrevious: Boolean = false,
    val hasNext: Boolean = false,
)

/**
 * One selectable audio or subtitle track, as the player sheet draws it. [detail] is the quiet
 * second line (language, codec, channels) and [badges] holds tags worth calling out, such as
 * Forced, SDH or Description. [playable] is false when this phone has no decoder for the track.
 */
@Immutable
data class PlayerTrack(
    val id: String,
    val label: String,
    val selected: Boolean,
    val detail: String? = null,
    val badges: List<String> = emptyList(),
    val playable: Boolean = true,
)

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
    /** [sources] parsed once off the main thread, ready for the picker to render. */
    val sourceEntries: List<SourceEntry> = emptyList(),
    val sourceError: String? = null,
    val playback: PlaybackUi = PlaybackUi(),
    val engineStatus: EngineStatus = EngineStatus(),
    /** True while the selected playback engine is being checked. */
    val engineChecking: Boolean = false,
    val engineAvailable: Boolean? = null,
    /** Next step when the selected playback engine is unavailable. */
    val engineTestMessage: String? = null,
    val settings: AppSettings = AppSettings(),
    /** False until the settings and library have been decoded off the main thread. */
    val settingsLoaded: Boolean = false,
    val room: RoomSession = RoomSession(),
    val roomSheet: Boolean = false,
    /** First-run Together setup: name, then a one-screen explainer. */
    val profilePrompt: Boolean = false,
    /** The name step was closed for now; Together stays usable and offers it again on demand. */
    val profileDismissed: Boolean = false,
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
    val continueEntries: Map<String, ContinueItem> = emptyMap(),
    val continueDetailsOnTap: Set<String> = emptySet(),
    val inProgressIds: Set<String> = emptySet(),
    val storage: List<StorageBucket> = emptyList(),
    val storageTotal: Long = 0,
    val storageFree: Long = 0,
    val storageClearing: Boolean = false,
    /** The signed-in Stremio account; null keeps library state on this phone only. */
    val account: StremioAccount? = null,
    val accountSheet: Boolean = false,
    val accountBusy: Boolean = false,
    val accountError: String? = null,
    /** Where the QR / link sign-in stands; [LinkSignIn.Idle] whenever it is not running. */
    val linkSignIn: LinkSignIn = LinkSignIn.Idle,
    /** Progress and outcome of the last account sync. */
    val sync: SyncStatus = SyncStatus(),
    /** The installed addon set, in the order that decides sources and Discover rails. */
    val addons: List<InstalledAddon> = emptyList(),
    val addonSheet: Boolean = false,
    val addonBusy: Boolean = false,
    /** The transport URL currently being installed, so only that row shows progress. */
    val addonInstalling: String? = null,
    val addonError: String? = null,
    val addonMessage: String? = null,
    val addonHub: List<AddonHubEntry> = emptyList(),
    val addonHubVisible: Boolean = false,
    val addonHubLoading: Boolean = false,
    val addonHubError: String? = null,
    /** True while the addon list is in reorder mode. */
    val addonEditing: Boolean = false,
    /** The library sheet is open. */
    val libraryOpen: Boolean = false,
    /** Long-pressed library row whose actions are showing. */
    val libraryActionsFor: String? = null,
    val subtitleSheet: Boolean = false,
    /** The update popup is open: version, notes, download progress and install. */
    val updateSheet: Boolean = false,
    /** Subtitle tracks the installed addons offer for the title currently playing. */
    val addonSubtitles: List<SubtitleOption> = emptyList(),
    /** True while the add-on subtitle query for this title is still running. */
    val addonSubtitlesLoading: Boolean = false,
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
    fun openImdb(id: String, fullCredits: Boolean = false)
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
    /** Re-reads the player's tracks, for when a sheet opens on a stream that just attached. */
    fun refreshTracks()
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
    fun setLayoutMode(mode: LayoutMode)
    fun showSubtitleSettings(show: Boolean)
    fun updateSubtitleStyle(persist: Boolean, change: (SubtitleStyle) -> SubtitleStyle)
    fun selectEnginePreset(preset: EnginePreset)
    fun saveProfileName(name: String)
    fun openProfilePrompt()
    fun dismissProfilePrompt()
    fun probeEngine()
    fun openStremio()
    fun clearMessage()
    fun checkForUpdates()
    fun showUpdateSheet(show: Boolean)
    fun downloadUpdate()
    fun installUpdate()
    fun openUpdatePage()
    fun dismissUpdate()
    fun toggleLibrary(item: MediaItem)
    fun addToLibrary(item: MediaItem)
    fun toggleWatched(key: String, item: MediaItem? = null)
    fun openContinue(entry: ContinueItem)
    fun resumeContinue(entry: ContinueItem)
    fun openContinueDetails(entry: ContinueItem)
    fun removeFromContinueWatching(key: String)
    fun refreshStorage()
    fun clearStorage(bucketId: String)
    fun showAccount(show: Boolean)
    fun signIn(email: String, password: String)
    fun signInWithToken(token: String)
    /** Starts Stremio's QR / link sign-in, or restarts it after a failure. */
    fun startLinkSignIn()
    /** Stops the QR / link sign-in; the sheet calls this when it closes or the mode changes. */
    fun cancelLinkSignIn()
    fun signOut()
    fun syncNow()
    fun setLibrarySource(source: LibrarySource)
    fun openLibrary()
    fun closeLibrary()
    fun showLibraryActions(id: String?)
    fun removeFromLibrary(item: MediaItem)
    fun showAddons(show: Boolean)
    fun addAddon(url: String)
    fun removeAddon(transportUrl: String)
    fun toggleAddon(transportUrl: String, enabled: Boolean)
    fun moveAddon(transportUrl: String, up: Boolean)
    fun setAddonEditing(editing: Boolean)
    fun configureAddon(transportUrl: String)
    fun showAddonHub(show: Boolean)
    fun refreshAddonHub()
    fun selectSubtitle(subtitle: SubtitleOption?)
}
