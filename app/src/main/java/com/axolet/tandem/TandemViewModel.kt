package com.axolet.tandem

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem as PlayerItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import com.axolet.tandem.data.AddonException
import com.axolet.tandem.data.AddonHubEntry
import com.axolet.tandem.data.AddonRepository
import com.axolet.tandem.data.AddonStore
import com.axolet.tandem.data.normalizeAddonUrl
import com.axolet.tandem.data.AddonProtocol
import com.axolet.tandem.data.AccountStore
import com.axolet.tandem.data.CatalogRail
import com.axolet.tandem.data.CatalogSearch
import com.axolet.tandem.data.ContinueItem
import com.axolet.tandem.data.ContinueWatchingSnapshot
import com.axolet.tandem.data.Episode
import com.axolet.tandem.data.InstalledAddon
import com.axolet.tandem.data.LibraryStore
import com.axolet.tandem.data.MediaItem
import com.axolet.tandem.data.OkHttpTransport
import com.axolet.tandem.data.SettingsStore
import com.axolet.tandem.data.SourceEntry
import com.axolet.tandem.data.SourceIndex
import com.axolet.tandem.data.SourceRanking
import com.axolet.tandem.data.StorageAudit
import com.axolet.tandem.data.StreamOption
import com.axolet.tandem.data.StremioAccount
import com.axolet.tandem.data.StremioAccountClient
import com.axolet.tandem.data.StremioApiException
import com.axolet.tandem.data.StremioLinkRead
import com.axolet.tandem.data.StremioSync
import com.axolet.tandem.data.SubtitleOption
import com.axolet.tandem.data.awaitLinkApproval
import com.axolet.tandem.data.cleanSearchInput
import com.axolet.tandem.data.progressKey
import com.axolet.tandem.engine.EngineException
import com.axolet.tandem.engine.EngineMedia
import com.axolet.tandem.engine.EngineMode
import com.axolet.tandem.engine.EngineRequest
import com.axolet.tandem.engine.EnginePhase
import com.axolet.tandem.engine.EngineStatus
import com.axolet.tandem.engine.StandaloneEngine
import com.axolet.tandem.engine.StremioEngine
import com.axolet.tandem.engine.TorrentEngine
import com.axolet.tandem.sync.JoinLinks
import com.axolet.tandem.sync.JoinTarget
import com.axolet.tandem.sync.PlaybackSnapshot
import com.axolet.tandem.sync.MovieRequest
import com.axolet.tandem.sync.RoomPersistence
import com.axolet.tandem.sync.RoomPhase
import com.axolet.tandem.sync.RoomRole
import com.axolet.tandem.sync.RoomSession
import com.axolet.tandem.sync.WatchRoom
import com.axolet.tandem.ui.AppSettings
import com.axolet.tandem.ui.AppTab
import com.axolet.tandem.ui.LayoutMode
import com.axolet.tandem.ui.LibrarySource
import com.axolet.tandem.ui.LinkSignIn
import com.axolet.tandem.ui.PlaybackUi
import com.axolet.tandem.ui.PlayerProgress
import com.axolet.tandem.ui.PlayerTrack
import com.axolet.tandem.ui.SyncPhase
import com.axolet.tandem.ui.SyncStatus
import com.axolet.tandem.ui.UiState
import com.axolet.tandem.ui.syncsWithAccount
import com.axolet.tandem.ui.TandemModel
import com.axolet.tandem.ui.EnginePreset
import com.axolet.tandem.ui.SubtitleStyle
import com.axolet.tandem.ui.audioBadges
import com.axolet.tandem.ui.audioChannelName
import com.axolet.tandem.ui.audioCodecName
import com.axolet.tandem.ui.languageName
import com.axolet.tandem.ui.languageTagOrNull
import com.axolet.tandem.ui.orderSubtitleOptions
import com.axolet.tandem.ui.subtitleBadges
import com.axolet.tandem.ui.trackDetail
import com.axolet.tandem.ui.trackNameOrNull
import com.axolet.tandem.update.UpdateManager
import com.axolet.tandem.util.LanStreamProxy
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class TandemViewModel(application: Application) : AndroidViewModel(application), TandemModel {
    private val app = application as TandemApplication
    private val settingsStore by lazy { SettingsStore(app) }
    private val mutableState = MutableStateFlow(UiState())
    override val state = mutableState.asStateFlow()
    override val player: ExoPlayer
        get() {
            val value = app.player()
            attachPlayerListeners(value)
            return value
        }
    private val mutableProgress = MutableStateFlow(PlayerProgress())
    override val progress = mutableProgress.asStateFlow()
    private val mutableCues = MutableStateFlow<List<Cue>>(emptyList())
    override val cues = mutableCues.asStateFlow()
    private val subtitleSaves = Channel<SubtitleStyle>(Channel.CONFLATED)
    private val subtitleSaveJob = viewModelScope.launch(Dispatchers.IO) {
        for (style in subtitleSaves) settingsStore.saveSubtitles(style)
    }
    private val layoutSaveDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val addonStore by lazy { AddonStore(app, OkHttpTransport(app.client)) }
    private val repository by lazy { AddonRepository(app, app.client) { addonStore.enabled() } }
    private val room by lazy { WatchRoom(app.client, viewModelScope) }
    private val roomStore by lazy { RoomPersistence(app) }
    private val libraryStore by lazy { LibraryStore(app) }
    // The keystore-backed store does disk and crypto work; build and read it off the main thread.
    private val accountStore by lazy { AccountStore(app) }
    private val accountClient by lazy { StremioAccountClient(OkHttpTransport(app.client)) }
    private val stremioSync by lazy { StremioSync(accountClient, libraryStore) }
    private val storageAudit by lazy { app.storageAudit }
    private val updater by lazy { UpdateManager(app, app.client, viewModelScope) }
    private val streamProxy by lazy { LanStreamProxy(app.client) }
    private var engine: TorrentEngine? = null
    private var engineMode: EngineMode? = null
    private var engineBase: String? = null
    private var engineStatusJob: Job? = null
    private val engineLock = Any()
    private var engineProbeJob: Job? = null
    private var engineProbeSeq = 0
    private var sourceWarmJob: Job? = null
    private var preloadJob: Job? = null
    private var searchJob: Job? = null
    private var homeJob: Job? = null
    private var detailJob: Job? = null
    private var sourcesJob: Job? = null
    private var subtitleJob: Job? = null
    private var playbackJob: Job? = null
    private var storageScanJob: Job? = null
    private var currentMedia: EngineMedia? = null
    private var activeSubtitle: SubtitleOption? = null
    private var selectAddonWhenReady = false

    /**
     * The Media3 group behind each row id, remembered when the sheet was drawn. A subtitle
     * attached later can re-order groups, so the index in the id is only a hint; the group
     * itself is what the override must name.
     */
    private val trackGroups = HashMap<String, TrackGroup>()
    private var currentSource: StreamOption? = null
    private var currentItem: MediaItem? = null
    private var lastRemote: PlaybackSnapshot? = null
    private var guestSourceKey: String? = null
    private var lastResultRid: String? = null
    private var lastBroadcastAt = 0L
    private var lastJoinTarget: JoinTarget? = null
    /** Set while the name step is open because a room was started, so saving goes on to host. */
    private var pendingHost = false
    private var resumeChecked = false
    private var playerStartedAt = 0L
    private var toastRequestId: String? = null
    private val toastSeen = mutableSetOf<String>()
    private var watchedForThisPlayback = false
    private var lastProgressSavedAt = 0L
    private var lastProgressPushAt = 0L
    private val rememberLock = Mutex()
    private val continueWatchingLock = Mutex()
    private var continuePlaybackTitle: String? = null
    private val libraryMembershipLock = Mutex()

    /** Addon configuration happens in a browser; the manifest is re-read on the way back. */
    private var pendingConfiguredUrl: String? = null

    /** The running account sync, so switching the shelf back to this phone can stop it. */
    private var syncJob: Job? = null

    /** The waiting QR / link sign-in, so closing the sheet or changing mode stops the polls. */
    private var linkSignInJob: Job? = null

    /** Routine pulls are throttled so switching apps does not hit the account every minute. */
    private var lastAutoSyncAt = 0L

    /** Tap timestamp for honest tap→attached→first-frame lines in logcat. */
    private var tapStartedAt = 0L

    /**
     * Stall accounting, so "it buffers a lot" becomes numbers: each READY → BUFFERING transition
     * mid-film logs how long it lasted and how far into the file it happened.
     */
    private var stallStartedAt = 0L
    private var stallPositionMs = 0L
    private var stallCount = 0

    /** Estimated hostClock − thisPhoneClock, refreshed from every room snapshot. */
    @Volatile
    private var clockOffsetMs = 0L
    private var clockSamples = 0

    /** Monotonic state sequence for this host session; guests drop reordered frames. */
    private var broadcastSeq = 0L
    private var lastSnapshotSeq = 0L

    /** Streams fetched while the detail sheet was still opening; shown instantly when asked. */
    private val sourceCache = java.util.concurrent.ConcurrentHashMap<String, CachedSources>()

    private data class CachedSources(val at: Long, val list: List<StreamOption>)

    /**
     * Parsed, ranked rows for the same cache window. Tapping Play then paints the list on the
     * next frame instead of running the parser again.
     */
    private val entryCache = HashMap<String, CachedEntries>()

    private data class CachedEntries(val at: Long, val entries: List<SourceEntry>)

    /** Persist/service work only when the room's identity actually changes, not on every frame. */
    private var roomMarker: String? = null
    private var rosterMarker: String? = null

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            refreshPlayback()
            if (events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_PLAYBACK_STATE_CHANGED)) broadcast()
        }
        override fun onPlayerError(error: PlaybackException) {
            mutableState.update { it.copy(playback = it.playback.copy(buffering = false, error = playbackError(error))) }
        }
        override fun onTracksChanged(tracks: Tracks) { publishTracks(tracks) }
        override fun onCues(cueGroup: CueGroup) { mutableCues.value = cueGroup.cues }
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY && playerStartedAt != 0L) {
                android.util.Log.i(PLAYBACK_TAG, "player ready after ${SystemClock.elapsedRealtime() - playerStartedAt} ms")
            }
            // Usage counts: ready with a loaded item is a play; the same item counts once.
            if (playbackState == Player.STATE_READY) countPlay()
            // Track groups can be published a beat after the first onTracksChanged, and some
            // containers only report their audio once the first block is read. Re-reading on
            // ready is what keeps the audio list honest for those streams.
            if (playbackState == Player.STATE_READY) publishTracks(player.currentTracks)
            // A stall is only interesting once something has played: the initial buffer is
            // already covered by the ready and first-frame lines.
            if (playbackState == Player.STATE_BUFFERING && player.playWhenReady && player.currentPosition > 0) {
                if (stallStartedAt == 0L) {
                    stallStartedAt = SystemClock.elapsedRealtime()
                    stallPositionMs = player.currentPosition
                }
            } else if (playbackState == Player.STATE_READY && stallStartedAt != 0L) {
                stallCount += 1
                android.util.Log.i(
                    PLAYBACK_TAG,
                    "stall ${stallCount} lasted ${SystemClock.elapsedRealtime() - stallStartedAt} ms " +
                        "at ${stallPositionMs / 1000}s",
                )
                stallStartedAt = 0L
            }
            if (playbackState == Player.STATE_ENDED) finishWatching()
        }
    }

    private var lastPlayCountedKey: String? = null

    private fun countPlay() {
        val item = currentItem ?: return
        val key = progressKey(item.id, episodeFor(state.value.playback, item))
        if (key == lastPlayCountedKey) return
        lastPlayCountedKey = key
        app.telemetry.play(item.type)
    }

    /** First decoded frame is the real "video started" mark; STATE_READY only means buffered. */
    private val analyticsListener = object : AnalyticsListener {
        @Suppress("UNUSED_PARAMETER")
        override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
            if (playerStartedAt != 0L) {
                android.util.Log.i(
                    PLAYBACK_TAG,
                    "first frame after ${SystemClock.elapsedRealtime() - playerStartedAt} ms",
                )
            }
            if (tapStartedAt != 0L) {
                android.util.Log.i(
                    PLAYBACK_TAG,
                    "tap→first frame ${SystemClock.elapsedRealtime() - tapStartedAt} ms",
                )
                tapStartedAt = 0L
            }
        }
    }

    /** Attached once, when the player is actually built, not at launch. */
    @Volatile private var playerListenersAttached = false

    private fun attachPlayerListeners(target: ExoPlayer) {
        if (playerListenersAttached) return
        playerListenersAttached = true
        target.addListener(playerListener)
        target.addAnalyticsListener(analyticsListener)
    }

    private val settingsLoaded = CompletableDeferred<Unit>()

    /** Discover can draw before account, room and updater initialization. */
    private val firstFrame = CompletableDeferred<Unit>()

    init {
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                // A corrupt store must not leave `settingsLoaded` unset: play() would wait for
                // a gate that never opens. Defaults are the honest fallback.
                LoadedStartup(
                    settings = runCatching { settingsStore.load() }.getOrDefault(AppSettings()),
                    library = runCatching { libraryStore.library() }.getOrDefault(emptyList()),
                    watched = runCatching { libraryStore.watched() }.getOrDefault(emptySet()),
                    continueWatching = runCatching { libraryStore.continueWatching() }.getOrDefault(ContinueWatchingSnapshot()),
                )
            }
            mutableState.update {
                it.copy(
                    settings = loaded.settings,
                    library = loaded.library,
                    watched = loaded.watched,
                    continueWatching = loaded.continueWatching.rail,
                    continueEntries = loaded.continueWatching.entriesByTitle,
                    inProgressIds = loaded.continueWatching.inProgressIds,
                    settingsLoaded = true,
                )
            }
            settingsLoaded.complete(Unit)
        }
        viewModelScope.launch {
            firstFrame.await()
            val saved = withContext(Dispatchers.IO) { accountStore.load() }
            settingsLoaded.await()
            if (saved != null && mutableState.value.account == null) {
                mutableState.update { it.copy(account = saved) }
                if (mutableState.value.settings.librarySource == LibrarySource.STREMIO) {
                    syncAccount(pushLocal = false)
                }
            }
        }
        viewModelScope.launch {
            val installed = installedAddons()
            mutableState.update { it.copy(addons = installed) }
            loadHome(force = false)
        }
        viewModelScope.launch {
            firstFrame.await()
            updater.state.collect { value -> mutableState.update { it.copy(update = value) } }
        }
        viewModelScope.launch { app.online.collect { online -> mutableState.update { it.copy(online = online) } } }
        viewModelScope.launch {
            firstFrame.await()
            room.session.collect { session ->
                val previous = mutableState.value.room
                mutableState.update { it.copy(room = session) }
                // The observer can start alongside room restore. Its initial IDLE value
                // must not clear the stored room before restore reads it.
                if (previous != session) persistRoom(session)
                updateRequestToast(session)
                // Usage counts: a watch-together session from the room going live until it ends.
                app.telemetry.room(session.phase, session.role)
                if (session.role == RoomRole.HOST && session.phase == RoomPhase.LIVE) {
                    // A guest that just joined is holding the last stored frame, which can be
                    // stale (an old `at`, an old position). Re-broadcast as soon as the roster
                    // changes so the join starts from the truth.
                    val roster = session.participants.joinToString(",") { it.id + it.connected }
                    if (roster != rosterMarker) {
                        rosterMarker = roster
                        if (currentMedia != null) broadcast()
                    }
                }
                if (session.phase == RoomPhase.IDLE) rosterMarker = null
                if (session.role == RoomRole.GUEST) {
                    val remote = session.lastState
                    if (remote != null && remote != lastRemote) {
                        lastRemote = remote
                        applyRemote(remote)
                    }
                    if (session.phase == RoomPhase.ENDED || session.phase == RoomPhase.ERROR) {
                        player.pause()
                        mutableState.update { it.copy(roomSheet = true) }
                    }
                }
                val result = session.lastResult
                if (result != null && (result.rid ?: result.toString()) != lastResultRid) {
                    lastResultRid = result.rid ?: result.toString()
                    message(result.message ?: if (result.ok) "Request accepted." else "The host declined your request.")
                }
                if (session.phase == RoomPhase.IDLE) {
                    toastSeen.clear()
                    toastRequestId = null
                }
            }
        }
        viewModelScope.launch {
            while (isActive) {
                delay(500)
                // The clock is its own flow: the timeline redraws, the rest of the tree does not.
                // Nothing here touches the player while no film is open.
                if (state.value.playback.visible) {
                    val active = player
                    // Usage counts: the meter only fills while the player is really rendering.
                    app.telemetry.playerTick(active.isPlaying)
                    mutableProgress.value = PlayerProgress(
                        positionMs = active.currentPosition.coerceAtLeast(0),
                        bufferedMs = active.bufferedPosition.coerceAtLeast(0),
                        durationMs = active.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L,
                    )
                    if (room.session.value.role == RoomRole.GUEST && room.session.value.phase == RoomPhase.LIVE && playbackJob?.isActive != true) lastRemote?.let(::followClock)
                    saveProgressIfNeeded()
                }
                if (System.currentTimeMillis() - lastBroadcastAt >= 2_000) broadcast()
            }
        }
    }

    override fun onFirstFrame() {
        if (!firstFrame.complete(Unit)) return
        resumeRoomIfNeeded()
        // The update card is not urgent; a launch that only lasts a second still gets it next time.
        viewModelScope.launch {
            delay(2_000)
            updater.check()
        }
        viewModelScope.launch(Dispatchers.IO) {
            delay(5_000)
            runCatching { storageAudit.maintain() }
        }
    }

    private class LoadedStartup(
        val settings: AppSettings,
        val library: List<MediaItem>,
        val watched: Set<String>,
        val continueWatching: ContinueWatchingSnapshot,
    )

    /**
     * The host toast shows the newest ask that has not been shown yet. Dismissing it only hides
     * the nudge: the request stays in the Together tray, so nothing is lost.
     */
    private fun updateRequestToast(session: RoomSession) {
        if (session.role != RoomRole.HOST) {
            if (mutableState.value.requestToast != null) mutableState.update { it.copy(requestToast = null) }
            return
        }
        // Newest unseen ask first; once every ask has been seen the toast stays hidden and the
        // Together tray remains the durable list.
        val request = session.requests.firstOrNull { it.id == toastRequestId }
            ?: session.requests.firstOrNull { it.id !in toastSeen }
        toastRequestId = request?.id
        if (mutableState.value.requestToast?.id != request?.id) {
            mutableState.update { it.copy(requestToast = request) }
        }
    }

    override fun selectTab(tab: AppTab) {
        detailJob?.cancel()
        sourcesJob?.cancel()
        mutableState.update { it.copy(
            tab = tab,
            detail = null,
            loadingDetail = false,
            sourceSheet = false,
            subtitleSheet = false,
            // A tab tap closes the library sheet; it belongs to the tab it was opened from.
            libraryOpen = false,
            // Leaving Search abandons a pending "request a title" pick.
            requestingTitle = if (tab == AppTab.SEARCH) it.requestingTitle else false,
            // The name step belongs to Together alone, and closing it is remembered: the tab keeps
            // working and asks again when a room is actually started.
            profilePrompt = tab == AppTab.PARTY && !it.settings.namePrompted && !it.profileDismissed,
        ) }
        if (tab == AppTab.SETTINGS) checkEngineInSettings()
    }

    override fun saveProfileName(name: String) {
        val trimmed = name.trim().take(24)
        if (trimmed.isEmpty()) {
            message("Pick a name so people know who they are.")
            return
        }
        updateSettings(state.value.settings.copy(name = trimmed, namePrompted = true))
        mutableState.update { it.copy(profilePrompt = false, profileDismissed = false) }
        // The gate is opened on the way into a room, so saving continues into that room: the host
        // ask, or the share link whose code is already in the join field.
        val hosting = pendingHost
        pendingHost = false
        if (hosting) {
            lastJoinTarget = null
            hostRoom()
            return
        }
        val pending = state.value.joinDraft
        if (lastJoinTarget != null && pending.isNotBlank()) {
            lastJoinTarget = null
            joinRoom(pending)
        }
    }

    override fun openProfilePrompt() {
        mutableState.update { it.copy(profilePrompt = true, profileDismissed = false) }
    }

    override fun dismissProfilePrompt() {
        // Not now is a real answer. The name is only needed once a room is started, so the gate
        // steps aside instead of holding the screen; the room ask brings it back.
        pendingHost = false
        lastJoinTarget = null
        mutableState.update { it.copy(profilePrompt = false, profileDismissed = true) }
    }

    override fun focusSearch() {
        detailJob?.cancel()
        sourcesJob?.cancel()
        mutableState.update {
            it.copy(
                tab = AppTab.SEARCH,
                detail = null,
                loadingDetail = false,
                sourceSheet = false,
                subtitleSheet = false,
                searchFocus = it.searchFocus + 1,
            )
        }
    }

    override fun openImdb(id: String, fullCredits: Boolean) {
        val imdbId = id.trim()
        if (!imdbId.startsWith("tt")) { message("This title has no IMDb page."); return }
        val url = Uri.parse("https://www.imdb.com/title/$imdbId/" + if (fullCredits) "fullcredits/" else "")
        runCatching {
            app.startActivity(
                Intent(Intent.ACTION_VIEW, url)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.onFailure { message("Couldn't open IMDb.") }
    }

    override fun refreshHome() = loadHome(force = true)

    /** Restart an active load on retry or after the installed addon set changes. */
    private fun loadHome(force: Boolean) {
        val previous = homeJob
        if (!force && previous?.isActive == true) return
        previous?.cancel()
        val previousRails = state.value.rails.filterNot(CatalogRail::loading)
        val hadRails = previousRails.any { it.items.isNotEmpty() }
        homeJob = viewModelScope.launch {
            previous?.join()
            if (!hadRails) mutableState.update { it.copy(loadingHome = true, homeError = null) }
            com.axolet.tandem.util.Startup.mark("home started")
            var showedTitles = false
            try {
                val repo = withContext(Dispatchers.IO) { repository }
                val rails = repo.home { snapshot ->
                    // Settle Continue watching and the library before painting the catalog below them.
                    settingsLoaded.await()
                    val hasTitles = snapshot.any { it.items.isNotEmpty() }
                    if (hasTitles || (!hadRails && snapshot.any(CatalogRail::loading))) {
                        val feed = buildFeed(snapshot)
                        mutableState.update { it.copy(rails = feed, homeError = null) }
                    }
                    if (hasTitles && !showedTitles) {
                        showedTitles = true
                        com.axolet.tandem.util.Startup.mark("first rails")
                    }
                }
                com.axolet.tandem.util.Startup.mark("home done")
                val allFailed = rails.all { rail -> rail.items.isEmpty() }
                if (allFailed && !hadRails) {
                    // The designed full-screen state is reachable: one rail with an error for every
                    // catalog is not a feed, it is a failure.
                    mutableState.update {
                        it.copy(
                            rails = emptyList(),
                            loadingHome = false,
                            homeError = rails.firstNotNullOfOrNull { rail -> rail.error }
                                ?: "Catalogs could not load. Check your connection and try again.",
                        )
                    }
                } else if (allFailed) {
                    // A failed pull keeps the last good feed; the toast is the only feedback.
                    mutableState.update { it.copy(rails = previousRails, loadingHome = false, homeError = null) }
                    message("Couldn't refresh. Check your connection and try again.")
                } else {
                    mutableState.update { it.copy(rails = buildFeed(rails), loadingHome = false, homeError = null) }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (state.value.rails.any { it.items.isNotEmpty() }) {
                    mutableState.update { it.copy(rails = it.rails.filterNot(CatalogRail::loading), loadingHome = false, homeError = null) }
                    message("Couldn't refresh. Check your connection and try again.")
                } else {
                    mutableState.update {
                        it.copy(rails = emptyList(), loadingHome = false, homeError = friendlyError(e, "Catalogs could not load. Check your connection and try again."))
                    }
                }
            }
        }
    }

    /** Trending first, then every rail in the order the repository resolved, not arrival order. */
    private fun buildFeed(rails: List<CatalogRail>): List<CatalogRail> {
        val movies = rails.firstOrNull { it.key == "popular-movies" }
        val series = rails.firstOrNull { it.key == "popular-series" }
        if (movies?.loading == true || series?.loading == true) {
            return listOf(CatalogRail("trending", "Trending now", "mixed", loading = true)) + rails
        }
        val trending = (0 until 6)
            .flatMap { listOfNotNull(movies?.items?.getOrNull(it), series?.items?.getOrNull(it)) }
            .distinctBy { it.type + it.id }
        return if (trending.isNotEmpty()) {
            listOf(CatalogRail("trending", "Trending now", "mixed", trending)) + rails
        } else {
            rails
        }
    }

    override fun search(query: String) {
        val previous = state.value
        val term = cleanSearchInput(query)
        if (previous.query != query && cleanSearchInput(previous.query) == term) {
            mutableState.update { it.copy(query = query) }
            return
        }
        searchJob?.cancel()
        val retry = previous.query == query
        val ranker = term.takeIf { it.length >= 2 }?.let(::CatalogSearch)
        // Keep still-matching visible results in place as the user extends a query.
        val visibleMatches = when {
            ranker == null -> emptyList()
            retry -> previous.searchResults
            else -> previous.searchResults.filter(ranker::matches)
        }
        mutableState.update { it.copy(
            query = query,
            searching = ranker != null,
            searchError = null,
            searchResults = visibleMatches,
        ) }
        if (ranker == null) return
        searchJob = viewModelScope.launch {
            val local = withContext(Dispatchers.Default) {
                val known = previous.searchResults.asSequence() + previous.rails.asSequence().flatMap { it.items } +
                    previous.library.asSequence() + previous.continueWatching.asSequence().map { it.item }
                val matches = ranker.rank(known.distinctBy { it.type to it.id }.filter(ranker::matches).toList())
                (visibleMatches + matches.take(60)).distinctBy { it.type to it.id }
            }
            if (visibleMatches.isEmpty() && local.isNotEmpty() && !retry) {
                mutableState.update { it.copy(searchResults = local) }
            }
            if (!retry) delay(225)
            var partial: List<MediaItem> = emptyList()
            var publishPartial: Job? = null
            try {
                val repo = withContext(Dispatchers.IO) { repository }
                val remote = repo.search(term) { items ->
                    partial = items
                    if (publishPartial?.isActive != true) {
                        publishPartial = launch {
                            // Catalogs that finish close together should produce one placement pass.
                            delay(100)
                            val results = (local + partial).distinctBy { it.type to it.id }
                            mutableState.update { it.copy(searchResults = results) }
                        }
                    }
                }
                val results = (remote + local).distinctBy { it.type to it.id }
                mutableState.update { it.copy(searching = false, searchResults = results) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { mutableState.update { it.copy(searching = false, searchError = friendlyError(e, "Search could not load.")) } }
            finally { publishPartial?.cancel() }
        }
    }

    override fun openMedia(item: MediaItem) = openMedia(item, state.value.continueEntries[item.id]?.episode)

    override fun openContinueDetails(entry: ContinueItem) {
        val saved = state.value.continueEntries[entry.item.id] ?: return
        openMedia(saved.item, saved.episode)
    }

    private fun openMedia(item: MediaItem, preferredEpisode: Episode?) {
        // A guest in "request a title" mode is picking something for the host, not browsing.
        if (state.value.requestingTitle) {
            mutableState.update { it.copy(requestingTitle = false) }
            if (isGuest()) {
                requestMovie(item)
                return
            }
        }
        detailJob?.cancel()
        sourcesJob?.cancel()
        mutableState.update {
            it.copy(
                detail = item,
                loadingDetail = true,
                detailError = null,
                selectedSeason = preferredEpisode?.season ?: 1,
                selectedEpisode = preferredEpisode,
                sourceSheet = false,
                sources = emptyList(),
                sourceEntries = emptyList(),
                sourceError = null,
            )
        }
        detailJob = viewModelScope.launch {
            val meta = try {
                val repo = withContext(Dispatchers.IO) { repository }
                repo.meta(item.type, item.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutableState.update { it.copy(loadingDetail = false, detailError = friendlyError(e, "Could not load details.")) }
                return@launch
            }
            val selected = preferredEpisode?.let { episode ->
                meta.videos.firstOrNull { it.id == episode.id || (it.season == episode.season && it.episode == episode.episode) }
                    ?: episode
            }
                ?: meta.videos.firstOrNull { it.season > 0 }
            mutableState.update {
                it.copy(
                    detail = meta,
                    loadingDetail = false,
                    selectedSeason = selected?.season ?: 1,
                    selectedEpisode = selected,
                )
            }
            warmSources(meta, selected)
            try {
                withContext(Dispatchers.IO) {
                    rememberLock.withLock {
                        libraryStore.remember(meta)
                        libraryStore.rememberEpisodes(meta.id, meta.videos)
                    }
                }
                val account = activeAccount()
                if (meta.type == "series" && account != null) {
                    val remoteWatched = withContext(Dispatchers.IO) { stremioSync.watchedFromRemote(meta) }
                    if (remoteWatched.isNotEmpty() && activeAccount() == account) {
                        val watched = withContext(Dispatchers.IO) { libraryStore.addWatched(remoteWatched) }
                        mutableState.update { it.copy(watched = watched) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w(PLAYBACK_TAG, "Could not update the library for ${meta.id}", e)
            }
        }
    }

    override fun closeDetail() {
        detailJob?.cancel()
        sourcesJob?.cancel()
        cancelSourceWarmup()
        mutableState.update { it.copy(detail = null, sourceSheet = false, loadingDetail = false) }
    }
    override fun selectSeason(season: Int) { mutableState.update { state -> state.copy(selectedSeason = season, selectedEpisode = state.detail?.videos?.filter { it.season == season }?.minByOrNull { it.episode }) } }
    override fun selectEpisode(episode: Episode) { mutableState.update { it.copy(selectedEpisode = episode, selectedSeason = episode.season) }; showSources() }

    /** Series transport: step through the episode list without leaving the player. */
    override fun nextEpisode() = stepEpisode(forward = true)

    override fun previousEpisode() = stepEpisode(forward = false)

    /** Whether the transport's previous/next episode steps lead anywhere. */
    private fun episodeBounds(item: MediaItem?, episode: Episode?): Pair<Boolean, Boolean> {
        if (item == null || episode == null || item.type != "series") return false to false
        val episodes = item.videos.filter { it.season > 0 }
        val index = episodes.indexOfFirst { it.season == episode.season && it.episode == episode.episode }
        return (index > 0) to (index in 0 until episodes.lastIndex)
    }

    private fun stepEpisode(forward: Boolean) {
        val item = currentItem ?: state.value.detail ?: return
        val episodes = item.videos.filter { it.season > 0 }
            .sortedWith(compareBy<Episode> { it.season }.thenBy { it.episode })
        if (episodes.isEmpty()) return
        val playback = state.value.playback
        val selected = state.value.selectedEpisode
        val index = episodes.indexOfFirst { it.season == playback.season && it.episode == playback.episode }
            .takeIf { it >= 0 }
            ?: episodes.indexOfFirst { it.season == selected?.season && it.episode == selected?.episode }
        val target = episodes.getOrNull(if (index < 0) 0 else index + if (forward) 1 else -1) ?: return
        if (isGuest()) { requestMovie(item); return }
        mutableState.update { it.copy(selectedEpisode = target, selectedSeason = target.season) }
        playEpisode(item, target)
    }

    /**
     * Switch episodes in place. The source list belongs to the episode id, so it is fetched
     * again for the new one: reusing the previous stream would play the wrong episode.
     */
    private fun playEpisode(item: MediaItem, episode: Episode) {
        val title = "${item.name} · S${episode.season} E${episode.episode}"
        tapStartedAt = SystemClock.elapsedRealtime()
        currentItem = item
        lastRemote = null
        guestSourceKey = null
        currentSource = null
        // A subtitle file belongs to the title it was picked for, not the next episode.
        activeSubtitle = null
        mutableCues.value = emptyList()
        val (hasPrevious, hasNext) = episodeBounds(item, episode)
        playbackJob?.cancel()
        mutableState.update {
            it.copy(
                playback = it.playback.copy(
                    title = title,
                    buffering = true,
                    error = null,
                    noSources = false,
                    ended = false,
                    positionMs = 0,
                    durationMs = 0,
                    seriesId = item.id,
                    season = episode.season,
                    episode = episode.episode,
                    hasPrevious = hasPrevious,
                    hasNext = hasNext,
                ),
            )
        }
        playbackJob = viewModelScope.launch {
            try {
                player.stop()
                val memoryKey = progressKey(item.id, episode)
                val streams = rankedSources(item.type, episode.id, memoryKey)
                val next = streams.firstOrNull()?.source
                if (next == null) {
                    showNoSourcesError()
                    return@launch
                }
                currentSource = next
                val media = resolveSource(next, state.value.settings.engineMode)
                currentMedia = media
                rememberSource(memoryKey, next)
                if (room.session.value.local && room.session.value.role == RoomRole.HOST)
                    withContext(Dispatchers.IO) { streamProxy.setSource(media.url, listening = true) }
                startPlayer(media.url, title, item.poster, 0L, true)
                broadcast()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                mutableState.update { it.copy(playback = it.playback.copy(buffering = false, error = friendlyError(e, "Could not start this episode."))) }
            }
        }
    }

    private inline fun <T> sourceLet(block: () -> T): T = block()

    private fun showNoSourcesError() {
        mutableState.update { it.copy(playback = it.playback.copy(
            buffering = false,
            error = "No sources found",
            noSources = true,
        )) }
    }

    override fun showSources() {
        val current = state.value
        val detail = current.detail ?: currentItem ?: return
        if (room.session.value.role == RoomRole.GUEST && room.session.value.phase == RoomPhase.LIVE) { requestMovie(detail); return }
        val episode = current.selectedEpisode.takeIf { detail.type == "series" }
        val id = if (detail.type == "series") episode?.id else detail.id
        if (id.isNullOrBlank()) { message("Choose an episode first."); return }
        val memoryKey = progressKey(detail.id, episode)
        val refresh = current.playback.noSources ||
            (current.sourceSheet && !current.loadingSources && current.sourceEntries.isEmpty())
        sourcesJob?.cancel()
        // The detail screen warmed this list on open; show it on the same frame as the sheet.
        if (!refresh) {
            cachedEntries(detail.type, id, memoryKey)?.let { warm ->
                publishSources(warm)
                return
            }
        }
        mutableState.update { it.copy(sourceSheet = true, loadingSources = true, sources = emptyList(), sourceEntries = emptyList(), sourceError = null) }
        sourcesJob = viewModelScope.launch {
            try {
                publishSources(rankedSources(detail.type, id, memoryKey, refresh))
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { mutableState.update { it.copy(loadingSources = false, sourceError = friendlyError(e, "Could not load sources.")) } }
        }
    }

    private fun publishSources(entries: List<SourceEntry>) {
        mutableState.update {
            it.copy(
                sourceSheet = true,
                loadingSources = false,
                sources = entries.map { it.source },
                sourceEntries = entries,
                sourceError = null,
            )
        }
        preloadTopSource(entries)
    }

    override fun dismissSources() {
        sourcesJob?.cancel()
        cancelSourceWarmup()
        mutableState.update { it.copy(sourceSheet = false, loadingSources = false) }
    }

    /**
     * Metadata and peer discovery for the top-ranked torrent start while the person is still
     * reading the sheet. Files stay at IGNORE, so the cost is a few hundred KB of chatter, and
     * the same handle is reused if that row is the one tapped.
     */
    private fun preloadTopSource(entries: List<SourceEntry>) {
        if (state.value.settings.engineMode != EngineMode.STANDALONE) return
        val warm = entries.firstOrNull { !it.source.infoHash.isNullOrBlank() && it.source.url.isNullOrBlank() } ?: return
        val hash = warm.source.infoHash ?: return
        preloadJob?.cancel()
        preloadJob = viewModelScope.launch {
            getEngine().preload(hash, warm.source.sources, warm.source.fileIdx)
        }
    }

    private fun cancelSourceWarmup() {
        sourceWarmJob?.cancel()
        preloadJob?.cancel()
        engine?.cancelPreload()
    }

    /** A fresh, already-parsed list for this title/episode, if the detail warm-up built one. */
    private fun cachedEntries(type: String, id: String, memoryKey: String?): List<SourceEntry>? {
        val hit = entryCache[entryKey(type, id, memoryKey)] ?: return null
        return hit.entries.takeIf { System.currentTimeMillis() - hit.at < SOURCE_TTL_MS }
    }

    private fun entryKey(type: String, id: String, memoryKey: String?): String =
        "$type:$id|${memoryKey.orEmpty()}"

    /**
     * One ordered list: the remembered pick first, then the ranking. Parsing and sorting every
     * stream is real work on a large Comet response, so it all happens on a background thread.
     */
    private suspend fun rankedSources(type: String, id: String, memoryKey: String?, refresh: Boolean = false): List<SourceEntry> {
        if (!refresh) cachedEntries(type, id, memoryKey)?.let { return it }
        val cacheKey = "$type:$id"
        val now = System.currentTimeMillis()
        val hit = sourceCache[cacheKey]?.takeIf { !refresh && now - it.at < SOURCE_TTL_MS }?.list
        val repo = withContext(Dispatchers.IO) { repository }
        val sources = hit ?: repo.streams(type, id, refresh).also {
            sourceCache[cacheKey] = CachedSources(now, it)
        }
        val preferred = memoryKey?.let { key -> withContext(Dispatchers.IO) { libraryStore.lastSource(key) } }
        val entries = withContext(Dispatchers.Default) { SourceIndex.build(sources, preferred) }
        if (entries.isNotEmpty()) {
            if (entryCache.size >= 24) entryCache.clear()
            entryCache[entryKey(type, id, memoryKey)] = CachedEntries(System.currentTimeMillis(), entries)
        } else if (refresh) {
            entryCache.remove(entryKey(type, id, memoryKey))
        }
        return entries
    }

    /**
     * The sheet is usually opened after a few seconds of reading, so the addon round trip starts
     * as soon as the detail is known and the top torrent warms its metadata in the background.
     */
    private fun warmSources(item: MediaItem, episode: Episode?) {
        sourceWarmJob?.cancel()
        sourceWarmJob = viewModelScope.launch {
            try {
                val id = episode?.id ?: item.id
                val entries = rankedSources(item.type, id, progressKey(item.id, episode))
                val current = state.value
                if (current.detail?.id == item.id && current.selectedEpisode?.id == episode?.id) {
                    preloadTopSource(entries)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A warm-up that fails is invisible: the sheet does the real request.
            }
        }
    }

    private fun rememberSource(memoryKey: String, source: StreamOption) {
        val key = SourceRanking.key(source) ?: return
        viewModelScope.launch(Dispatchers.IO) { libraryStore.rememberSource(memoryKey, key) }
    }

    override fun play(source: StreamOption) {
        if (!state.value.settingsLoaded) {
            // A tap in the first few milliseconds would otherwise read default settings (wrong
            // engine, wrong server). Wait for the real ones instead of guessing.
            viewModelScope.launch { settingsLoaded.await(); play(source) }
            return
        }
        if (room.session.value.role == RoomRole.GUEST && room.session.value.phase == RoomPhase.LIVE) { message("Ask the host to change the film."); return }
        val item = state.value.detail ?: currentItem ?: return
        val episode = state.value.selectedEpisode
        tapStartedAt = SystemClock.elapsedRealtime()
        // Pause the previous selection for everyone while the next torrent obtains metadata.
        if (currentMedia != null) { player.pause(); broadcast() }
        currentSource = source
        currentItem = item
        lastRemote = null
        guestSourceKey = null
        val title = if (item.type == "series" && episode != null) "${item.name} · S${episode.season} E${episode.episode}" else item.name
        watchedForThisPlayback = false
        lastProgressSavedAt = 0L
        val (hasPrevious, hasNext) = episodeBounds(item, episode)
        mutableState.update { it.copy(sourceSheet = false, playback = PlaybackUi(visible = true, expanded = true, title = title, poster = item.poster, buffering = true, sourceLabel = source.name.replace('\n', ' '), seriesId = item.id.takeIf { item.type == "series" }, season = episode?.season ?: 0, episode = episode?.episode ?: 0, hasPrevious = hasPrevious, hasNext = hasNext)) }
        playbackJob?.cancel()
        playbackJob = viewModelScope.launch {
            try {
                player.stop()
                mutableCues.value = emptyList()
                val saved = withContext(Dispatchers.IO) {
                    libraryStore.entryFor(item.id, episode)?.takeIf { it.fraction < 0.95f }
                }
                val media = resolveSource(
                    source,
                    state.value.settings.engineMode,
                    startOffsetMs = saved?.positionMs ?: 0L,
                    durationMs = saved?.durationMs ?: 0L,
                )
                currentMedia = media
                rememberSource(progressKey(item.id, episode), source)
                if (room.session.value.local && room.session.value.role == RoomRole.HOST)
                    withContext(Dispatchers.IO) { streamProxy.setSource(media.url, listening = true) }
                activeSubtitle = null
                startPlayer(media.url, title, item.poster, saved?.positionMs ?: 0L, true)
                broadcast()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                mutableState.update { it.copy(playback = it.playback.copy(buffering = false, error = friendlyError(e, "Could not start this source."))) }
            }
        }
    }

    private suspend fun resolveSource(
        source: StreamOption,
        mode: EngineMode,
        startOffsetMs: Long = 0,
        durationMs: Long = 0,
    ): EngineMedia {
        val startedAt = SystemClock.elapsedRealtime()
        source.url?.takeIf { it.startsWith("http://") || it.startsWith("https://") }?.let {
            engine?.stop()
            android.util.Log.i(PLAYBACK_TAG, "direct stream resolved in ${SystemClock.elapsedRealtime() - startedAt} ms")
            return EngineMedia(it, "", 0)
        }
        val hash = source.infoHash ?: error("This source cannot be played here. Choose another source.")
        val provider = getEngine()
        val resolved = provider.prepare(
            EngineRequest(
                hash,
                source.fileIdx,
                source.behaviorHints?.get("filename")?.toString()?.trim('"'),
                source.sources,
                startOffsetMs = startOffsetMs,
                durationMs = durationMs,
            ),
        )
        android.util.Log.i(
            PLAYBACK_TAG,
            "${mode.name.lowercase()} prepared in ${SystemClock.elapsedRealtime() - startedAt} ms",
        )
        return resolved
    }

    private companion object {
        const val PLAYBACK_TAG = "TandemPlayback"
        const val ADDON_SUBTITLE_TRACK_ID = "tandem-addon-subtitle"

        /** Resume points are cheap; saving every few seconds keeps "Continue watching" honest. */
        const val PROGRESS_INTERVAL_MS = 8_000L

        /** This close to the end counts as finished rather than resumable. */
        const val FINISH_WINDOW_MS = 20_000L

        /** A prefetched addon response is still fresh enough to show without a second request. */
        const val SOURCE_TTL_MS = 60_000L

        /** A clock difference beyond this is a real jump, not drift to nudge with playback speed. */
        const val HARD_SEEK_MS = 5_000L

        /** Stay this far from the end so a seek never lands on ENDED. */
        const val END_GUARD_MS = 500L

        /** A guest ask older than this is treated as lost, not as a reason to block the next. */
        const val PENDING_ASK_MS = 30_000L

        /** A host frame older than this is stale (a stored join frame, not a live clock). */
        const val STALE_SNAPSHOT_MS = 30_000L

        /**
         * Resume points reach the account at most once a minute during playback, and at once on
         * pause or close. Every eight seconds would be a datastore write per viewer per minute
         * with no benefit: the Stremio apps treat the offset as a hint.
         */
        const val REMOTE_PROGRESS_INTERVAL_MS = 60_000L

        /** A foreground catch-up pull at most this often; every app switch would be wasteful. */
        const val AUTO_SYNC_INTERVAL_MS = 3 * 60_000L
    }

    /**
     * Engine ownership stays on Main and is serialised: a probe and a play can ask at the same
     * moment, and two instances would fight over the same local server port.
     */
    private fun getEngine(): TorrentEngine {
        val settings = state.value.settings
        val mode = settings.engineMode
        val base = if (mode == EngineMode.STANDALONE) "" else settings.stremioUrl
        if (mode == EngineMode.STREMIO && base.isBlank()) {
            throw EngineException("Enter a server address in Playback engine settings.")
        }
        synchronized(engineLock) {
            if (engine == null || engineMode != mode || (mode == EngineMode.STREMIO && engineBase != base)) {
                engineStatusJob?.cancel()
                engine?.close()
                val provider = if (mode == EngineMode.STREMIO) StremioEngine(app.client, base) else StandaloneEngine(app)
                engine = provider
                engineMode = mode
                engineBase = base
                engineStatusJob = viewModelScope.launch {
                    provider.status.collect { status -> mutableState.update { it.copy(engineStatus = status) } }
                }
            }
            return engine!!
        }
    }

    private fun startPlayer(url: String, title: String, poster: String?, position: Long, playing: Boolean) {
        playerStartedAt = SystemClock.elapsedRealtime()
        rememberItem(currentItem)
        loadAddonSubtitles(currentItem, state.value.selectedEpisode)
        watchedForThisPlayback = false
        lastProgressSavedAt = 0L
        android.util.Log.i(PLAYBACK_TAG, "media item attached; waiting for first frame")
        if (tapStartedAt != 0L) {
            android.util.Log.i(PLAYBACK_TAG, "tap→attached ${SystemClock.elapsedRealtime() - tapStartedAt} ms")
        }
        attachMedia(url, title, poster, position, playing, activeSubtitle)
        runCatching { app.startService(Intent(app, PlaybackService::class.java)) }
        mutableState.update { it.copy(playback = it.playback.copy(visible = true, expanded = true, title = title, poster = poster, error = null, buffering = true)) }
    }

    /** An explicit container hint saves ExoPlayer a sniffing read and a class of misdetection. */
    private fun mimeFor(url: String): String? = when (url.substringBefore('?').substringAfterLast('.', "").lowercase()) {
        "mp4", "m4v" -> MimeTypes.VIDEO_MP4
        "mkv" -> MimeTypes.VIDEO_MATROSKA
        "webm" -> MimeTypes.VIDEO_WEBM
        "ts", "m2ts", "mts" -> MimeTypes.VIDEO_MP2T
        "mov" -> MimeTypes.VIDEO_MP4
        "avi" -> MimeTypes.VIDEO_AVI
        else -> null
    }

    /**
     * Attaches the stream, with the chosen addon subtitle when there is one. Media3 only reads
     * subtitle configurations at prepare time, so switching a track re-attaches the same stream
     * at the current position.
     */
    private fun attachMedia(
        url: String,
        title: String,
        poster: String?,
        position: Long,
        playing: Boolean,
        subtitle: SubtitleOption?,
    ) {
        val builder = PlayerItem.Builder()
            .setUri(url)
            .setMimeType(mimeFor(url))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtworkUri(poster?.let(Uri::parse))
                    .build(),
            )
        if (subtitle != null) {
            val config = PlayerItem.SubtitleConfiguration.Builder(Uri.parse(subtitle.url))
                .setMimeType(AddonProtocol.subtitleMimeType(subtitle.url))
                .setId(ADDON_SUBTITLE_TRACK_ID)
                .setLabel(subtitle.lang)
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .setRoleFlags(C.ROLE_FLAG_SUBTITLE)
            // Add-ons usually name the language ("English"); only a real code becomes the tag.
            languageTagOrNull(subtitle.lang)?.let { config.setLanguage(it) }
            builder.setSubtitleConfigurations(listOf(config.build()))
        }
        selectAddonWhenReady = false
        player.setMediaItem(builder.build(), position)
        if (subtitle != null) {
            selectAddonWhenReady = true
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .build()
        }
        player.prepare()
        player.playWhenReady = playing
    }

    override fun closePlayer() {
        playbackJob?.cancel()
        subtitleJob?.cancel()
        recordContinueClosure()
        saveProgressIfNeeded(force = true)
        player.stop()
        if (room.session.value.role == RoomRole.HOST) room.leave()
        if (room.session.value.role == RoomRole.GUEST) room.leave()
        streamProxy.close()
        cancelSourceWarmup()
        engineProbeJob?.cancel()
        engineStatusJob?.cancel()
        engine?.close()
        engine = null
        engineMode = null
        engineBase = null
        currentMedia = null
        activeSubtitle = null
        mutableCues.value = emptyList()
        lastRemote = null
        guestSourceKey = null
        mutableState.update {
            it.copy(
                playback = PlaybackUi(),
                engineChecking = false,
                engineStatus = EngineStatus(),
                roomSheet = false,
                audioTracks = emptyList(),
                subtitleTracks = emptyList(),
                addonSubtitles = emptyList(),
                addonSubtitlesLoading = false,
                selectedSubtitle = null,
            )
        }
        app.stopService(Intent(app, PlaybackService::class.java))
    }

    /**
     * Leave the player without ending the room. The mini-player is gone, so staying on the
     * detail page with a hidden, still-downloading engine would be a trap: stop the stream and
     * hand the screen back, while the room roster and connection stay up.
     */
    override fun minimizePlayer() {
        playbackJob?.cancel()
        subtitleJob?.cancel()
        recordContinueClosure()
        saveProgressIfNeeded(force = true)
        player.stop()
        playerStartedAt = 0L
        val previous = engine
        viewModelScope.launch { previous?.stop() }
        streamProxy.close()
        currentMedia = null
        activeSubtitle = null
        mutableCues.value = emptyList()
        lastRemote = null
        guestSourceKey = null
        mutableState.update {
            it.copy(
                playback = PlaybackUi(),
                sourceSheet = false,
                audioTracks = emptyList(),
                subtitleTracks = emptyList(),
                addonSubtitles = emptyList(),
                addonSubtitlesLoading = false,
                selectedSubtitle = null,
            )
        }
        app.stopService(Intent(app, PlaybackService::class.java))
    }
    override fun expandPlayer() { mutableState.update { it.copy(playback = it.playback.copy(visible = true, expanded = true), detail = null) } }

    override fun togglePlayback() {
        if (isGuest()) { request(if (lastRemote?.playing == true) "pause" else "play"); return }
        // An ended player ignores play(); restart from the beginning instead of a dead tap.
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
        if (player.playWhenReady && player.playbackState != Player.STATE_ENDED) player.pause() else player.play()
        if (!player.playWhenReady) saveProgressIfNeeded(force = true)
        // Pausing or playing by hand is the answer a guest was waiting for: settle their ask now
        // instead of leaving the popup up after the thing it asked for already happened.
        acceptPendingPlaybackRequest(playing = player.playWhenReady)
        broadcast()
    }

    /** A manual host pause/play silently accepts the matching queued ask, if there is one. */
    private fun acceptPendingPlaybackRequest(playing: Boolean) {
        val session = room.session.value
        if (session.role != RoomRole.HOST || session.phase != RoomPhase.LIVE) return
        val kind = if (playing) "play" else "pause"
        // The action already happened, so every ask it satisfies is answered, not just the first.
        session.requests.filter { it.kind == kind }.forEach { room.resolve(it.id, true) }
    }
    override fun seekTo(positionMs: Long) {
        if (isGuest()) { message("The host controls seeking."); return }
        player.seekTo(clampToMedia(positionMs))
        broadcast()
    }
    override fun retryPlayback() {
        if (isGuest()) lastRemote?.let { guestSourceKey = null; applyRemote(it) }
        else currentSource?.let(::play)
    }

    private fun refreshPlayback() {
        mutableState.update { state ->
            if (!state.playback.visible) state else state.copy(playback = state.playback.copy(
                playing = player.isPlaying,
                ended = player.playbackState == Player.STATE_ENDED,
                positionMs = player.currentPosition.coerceAtLeast(0),
                durationMs = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L,
                bufferedMs = player.bufferedPosition.coerceAtLeast(0),
                buffering = playbackJob?.isActive == true || player.playbackState == Player.STATE_BUFFERING,
            ))
        }
    }

    /**
     * A room shows the host's or guest's name on the roster, so it cannot start without one.
     * A missing name opens the dismissible name step and remembers what was attempted, so saving
     * the name carries on into that room instead of dropping the user back at the list.
     */
    private fun roomNameReady(hosting: Boolean = false, join: JoinTarget? = null): Boolean {
        val settings = state.value.settings
        if (settings.name.isNotBlank() && settings.namePrompted) return true
        pendingHost = hosting
        if (join != null) lastJoinTarget = join
        mutableState.update {
            it.copy(
                tab = AppTab.PARTY,
                roomSheet = false,
                profilePrompt = true,
                profileDismissed = false,
                joinDraft = join?.let(::roomJoinDraft) ?: it.joinDraft,
            )
        }
        return false
    }

    override fun hostRoom() {
        val showSheet = state.value.let { it.tab != AppTab.PARTY || it.playback.visible || it.detail != null || it.loadingDetail }
        if (room.session.value.phase in listOf(RoomPhase.LIVE, RoomPhase.CONNECTING, RoomPhase.RECONNECTING)) {
            showRoom(showSheet)
            return
        }
        if (!roomNameReady(hosting = true)) return
        showRoom(showSheet)
        viewModelScope.launch {
            try {
                val settings = state.value.settings
                // Reuse the code already on screen (and in the last shared link) when this phone
                // is reopening its own room.
                val previousHost = roomStore.load()?.takeIf { it.role == RoomRole.HOST }
                val reuse = previousHost?.code
                if (settings.localRooms) {
                    room.hostLocal(settings.name, preferredCode = reuse)
                } else {
                    room.hostRelay(settings.name, settings.relayUrl, reuse, previousHost?.hostKey)
                }
                // Only a room on this phone's Wi-Fi serves the film from this phone. A relay room
                // hands guests the source address itself and opens no listener here.
                val media = currentMedia
                if (media != null && settings.localRooms) withContext(Dispatchers.IO) { streamProxy.setSource(media.url, listening = true) }
                broadcast()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message(e.message ?: "Could not create a room.") }
        }
    }

    override fun joinRoom(raw: String) {
        val target = JoinLinks.parse(raw)
        if (target == null) {
            message("Enter a six-character code or scan the host's room QR.")
            return
        }
        // Tapping a link to the room already on this phone — including the host's own share
        // link — must return to that room. Joining it again tore the room down and then asked
        // the relay for a code that had just been closed: the "room not found" dead end.
        val live = room.session.value
        val alreadyHere = live.phase in listOf(RoomPhase.LIVE, RoomPhase.CONNECTING, RoomPhase.RECONNECTING) &&
            live.code.isNotBlank() && live.code.equals(target.code, ignoreCase = true)
        if (alreadyHere) {
            lastJoinTarget = null
            mutableState.update {
                it.copy(
                    tab = AppTab.PARTY,
                    roomSheet = it.playback.visible || it.detail != null || it.loadingDetail,
                    joinDraft = roomJoinDraft(target),
                    profilePrompt = false,
                )
            }
            message(if (live.role == RoomRole.HOST) "You are hosting room ${target.code}." else "You are already in room ${target.code}.")
            return
        }
        if (!roomNameReady(join = target)) return
        lastJoinTarget = target
        playbackJob?.cancel()
        player.stop()
        playerStartedAt = 0L
        streamProxy.close()
        currentMedia = null
        activeSubtitle = null
        mutableCues.value = emptyList()
        currentSource = null
        lastRemote = null
        guestSourceKey = null
        mutableState.update {
            it.copy(
                tab = AppTab.PARTY,
                roomSheet = it.detail != null || it.loadingDetail,
                subtitleSheet = false,
                joinDraft = roomJoinDraft(target),
                playback = PlaybackUi(),
            )
        }
        room.join(target, state.value.settings.name, state.value.settings.relayUrl)
    }

    /**
     * A tap on https://tandem.axolet.com/j/CODE. With a name already set the join starts
     * immediately; otherwise the Together screen opens with the code filled in and the
     * dismissible name step over it. Closing the step keeps the code, so joining is one tap.
     */
    override fun handleJoinLink(raw: String) {
        val target = JoinLinks.parse(raw) ?: return
        val settings = state.value.settings
        if (settings.name.isNotBlank() && settings.namePrompted) {
            message("Joining room ${target.code}.")
            joinRoom(raw)
            return
        }
        lastJoinTarget = target
        mutableState.update {
            it.copy(
                tab = AppTab.PARTY,
                roomSheet = false,
                detail = null,
                sourceSheet = false,
                subtitleSheet = false,
                joinDraft = roomJoinDraft(target),
                profilePrompt = true,
                profileDismissed = false,
            )
        }
    }

    override fun updateJoinDraft(value: String) {
        mutableState.update { it.copy(joinDraft = value.take(200)) }
    }

    private fun roomJoinDraft(target: JoinTarget): String =
        if (target.host == null) target.code else JoinLinks.encode(target)

    override fun retryJoin() {
        val target = lastJoinTarget ?: return
        room.join(target, state.value.settings.name, state.value.settings.relayUrl)
        mutableState.update {
            it.copy(roomSheet = it.tab != AppTab.PARTY || it.playback.visible || it.detail != null || it.loadingDetail)
        }
    }

    override fun leaveRoom() {
        val guest = room.session.value.role == RoomRole.GUEST
        room.leave()
        streamProxy.close()
        lastRemote = null
        mutableState.update { it.copy(roomSheet = false) }
        if (guest) closePlayer()
    }
    override fun showRoom(show: Boolean) { mutableState.update { it.copy(roomSheet = show) } }
    private fun isGuest() = room.session.value.role == RoomRole.GUEST && room.session.value.phase in listOf(RoomPhase.LIVE, RoomPhase.RECONNECTING)

    private fun broadcast() {
        val session = room.session.value
        if (session.role != RoomRole.HOST || session.phase != RoomPhase.LIVE) return
        val media = currentMedia ?: return
        val playback = state.value.playback
        // The LAN link carries a secret that only ever travels inside the room.
        val sharedUrl = if (session.local) session.hostAddress?.let { streamProxy.sharedUrl(it) } else media.url.takeIf { !it.contains("127.0.0.1") && !it.contains("localhost") }
        // Intent, not `isPlaying`: a host that is buffering still wants guests to play.
        val playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED
        broadcastSeq += 1
        room.broadcast(
            PlaybackSnapshot(
                infoHash = media.infoHash,
                fileIdx = media.fileIndex,
                title = playback.title,
                poster = playback.poster,
                playing = playing,
                position = player.currentPosition.coerceAtLeast(0) / 1000.0,
                at = System.currentTimeMillis(),
                streamUrl = sharedUrl,
                trackers = currentSource?.sources.orEmpty(),
                filename = currentSource?.behaviorHints?.get("filename")?.toString()?.trim('"'),
                buffering = playback.buffering,
                seq = broadcastSeq,
            ),
        )
        lastBroadcastAt = System.currentTimeMillis()
    }

    private fun applyRemote(snapshot: PlaybackSnapshot) {
        if (snapshot.end) {
            player.pause()
            mutableState.update { it.copy(message = "The host ended the room.", roomSheet = true) }
            return
        }
        if (snapshot.infoHash.isBlank() && snapshot.streamUrl.isNullOrBlank()) return
        // A stored (or out-of-order) frame must not seek a fresh guest to an old position. Before
        // any clock sample exists, only the raw stamp can tell; afterwards the sequence does.
        if (snapshot.playing && snapshot.at > 0 && clockSamples == 0 &&
            System.currentTimeMillis() - snapshot.at > STALE_SNAPSHOT_MS
        ) return
        noteClock(snapshot)
        if (snapshot.seq > 0) {
            if (snapshot.seq == 1L) lastSnapshotSeq = 0L
            if (snapshot.seq < lastSnapshotSeq) return
            lastSnapshotSeq = snapshot.seq
        }
        val sourceKey = "${snapshot.infoHash}/${snapshot.fileIdx}/${snapshot.streamUrl.orEmpty()}"
        if (guestSourceKey != sourceKey || !state.value.playback.visible) {
            guestSourceKey = sourceKey
            playbackJob?.cancel()
            player.stop()
            mutableCues.value = emptyList()
            currentMedia = null
            mutableState.update { it.copy(roomSheet = false, detail = null, sourceSheet = false, playback = PlaybackUi(visible = true, title = snapshot.title, poster = snapshot.poster, buffering = true, sourceLabel = "Watching together")) }
            playbackJob = viewModelScope.launch {
                try {
                    val session = room.session.value
                    val direct = snapshot.streamUrl?.takeIf { it.startsWith("https://") || (session.local && it.startsWith("http://")) }
                        ?.let { raw ->
                            val url = raw.toHttpUrlOrNull()
                            // The address used to join is authoritative on LAN (aliases, VPNs,
                            // and forwarded connections may differ from the host's first IP).
                            if (session.local && url?.scheme == "http" && session.hostAddress != null)
                                url.newBuilder().host(session.hostAddress).build().toString()
                            else raw
                        }
                    val media = if (direct != null) {
                        engine?.stop()
                        EngineMedia(direct, snapshot.infoHash, snapshot.fileIdx)
                    } else {
                        getEngine().prepare(
                            EngineRequest(
                                infoHash = snapshot.infoHash,
                                fileIndex = snapshot.fileIdx,
                                fileName = snapshot.filename,
                                trackers = snapshot.trackers,
                                startOffsetMs = targetPosition(snapshot),
                            ),
                        )
                    }
                    currentMedia = media
                    val latest = lastRemote ?: snapshot
                    startPlayer(media.url, latest.title, latest.poster, targetPosition(latest), latest.playing)
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { mutableState.update { it.copy(playback = it.playback.copy(buffering = false, error = friendlyError(e, "Could not open the host's stream."))) } }
            }
        } else followClock(snapshot)
    }

    /**
     * The two phones do not share a clock. Each snapshot carries the host's send stamp, so its
     * distance from this phone's clock estimates the offset; an exponential average keeps a
     * single slow frame from shifting playback by seconds.
     */
    private fun noteClock(snapshot: PlaybackSnapshot) {
        if (snapshot.at <= 0) return
        val sample = snapshot.at - System.currentTimeMillis()
        clockOffsetMs = if (clockSamples == 0) sample else (clockOffsetMs * 0.8 + sample * 0.2).toLong()
        if (clockSamples < 30) clockSamples++
    }

    private fun targetPosition(snapshot: PlaybackSnapshot): Long {
        val elapsed = if (snapshot.playing) {
            (System.currentTimeMillis() + clockOffsetMs - snapshot.at).coerceAtLeast(0) / 1000.0
        } else {
            0.0
        }
        return ((snapshot.position + elapsed) * 1000).toLong().coerceAtLeast(0)
    }

    private fun followClock(snapshot: PlaybackSnapshot) {
        if (snapshot.end || !state.value.playback.visible || player.mediaItemCount == 0) return
        val target = targetPosition(snapshot)
        val current = player.currentPosition
        val drift = target - current
        // Small drift is corrected by playing 3% fast or slow for a moment; a big one is a real
        // jump (a join, a pause, a host seek) and is applied at once, clamped inside the film.
        if (snapshot.playing && player.playbackState == Player.STATE_READY &&
            abs(drift) in 250..HARD_SEEK_MS
        ) {
            val speed = (1.0 + drift.toDouble() / 4_000.0).coerceIn(0.97, 1.03)
            player.setPlaybackSpeed(speed.toFloat())
        } else {
            if (player.playbackParameters.speed != 1f) player.setPlaybackSpeed(1f)
            if (snapshot.playing || player.playbackState != Player.STATE_READY) {
                if (abs(drift) > HARD_SEEK_MS && snapshot.playing) player.seekTo(clampToMedia(target))
                else if (!snapshot.playing && abs(drift) > 2_000) player.seekTo(clampToMedia(target))
            } else if (abs(drift) > 2_000) {
                player.seekTo(clampToMedia(target))
            }
        }
        if (player.playWhenReady != snapshot.playing) {
            player.playWhenReady = snapshot.playing
            if (!snapshot.playing) player.setPlaybackSpeed(1f)
        }
    }

    /** Never seek to the last half second: ExoPlayer reports ENDED and the room jumps home. */
    private fun clampToMedia(positionMs: Long): Long {
        val duration = player.duration
        return if (duration > 0 && duration != C.TIME_UNSET) {
            positionMs.coerceIn(0, (duration - END_GUARD_MS).coerceAtLeast(0))
        } else {
            positionMs.coerceAtLeast(0)
        }
    }

    override fun request(kind: String) {
        if (blockedByPendingAsk()) return
        room.request(kind)
        message(if (kind == "pause") "Asked the host to pause." else "Asked the host to play.")
    }
    override fun requestMovie(item: MediaItem) {
        if (blockedByPendingAsk()) return
        room.request("movie", MovieRequest(item.id, item.name, item.poster))
        message("Asked the host to play “${item.name}”.")
    }

    /** An ask the host never answered stops blocking; the next tap sends a fresh one. */
    private fun blockedByPendingAsk(): Boolean {
        val session = room.session.value
        val pending = session.pendingRequest ?: return false
        if (System.currentTimeMillis() - session.pendingSince > PENDING_ASK_MS) {
            room.clearPending()
            return false
        }
        message(
            if (pending == "movie") "The host is still answering your last request."
            else "The host is still answering your last request.",
        )
        return true
    }
    override fun requestTitle() {
        if (!isGuest()) { message("Join a room to ask the host for a title."); return }
        detailJob?.cancel()
        sourcesJob?.cancel()
        mutableState.update {
            it.copy(
                tab = AppTab.SEARCH,
                requestingTitle = true,
                detail = null,
                loadingDetail = false,
                sourceSheet = false,
                searchFocus = it.searchFocus + 1,
            )
        }
        message("Find a title, then tap it to send the request.")
    }
    override fun dismissRequestToast() {
        val id = state.value.requestToast?.id
        if (id != null) toastSeen.add(id)
        updateRequestToast(room.session.value)
        // Showing the next queued ask right away; the toast itself hides when none is left.
        if (state.value.requestToast?.id == id) mutableState.update { it.copy(requestToast = null) }
    }
    override fun kick(id: String) = room.kick(id)
    override fun resolve(id: String, accepted: Boolean) {
        val pending = room.session.value.requests.find { it.id == id } ?: return
        room.resolve(id, accepted)
        if (!accepted) return
        when (pending.kind) {
            "pause" -> player.pause()
            "play" -> player.play()
            "movie" -> pending.payload?.let { acceptMovieRequest(MediaItem(it.imdbId, it.title, poster = it.poster)) }
        }
        broadcast()
    }

    /**
     * Host accepted a guest's title. Look it up, take the first playable source and start it,
     * so "Accept" loads the film rather than dropping the host on a detail page to tap again.
     */
    private fun acceptMovieRequest(item: MediaItem) {
        playbackJob?.cancel()
        sourcesJob?.cancel()
        currentItem = item
        currentSource = null
        currentMedia = null
        activeSubtitle = null
        mutableCues.value = emptyList()
        lastRemote = null
        guestSourceKey = null
        watchedForThisPlayback = false
        lastProgressSavedAt = 0L
        mutableState.update {
            it.copy(
                roomSheet = false,
                requestingTitle = false,
                detail = null,
                sourceSheet = false,
                playback = PlaybackUi(
                    visible = true,
                    expanded = true,
                    title = item.name,
                    poster = item.poster,
                    buffering = true,
                    sourceLabel = "Guest request",
                ),
            )
        }
        playbackJob = viewModelScope.launch {
            try {
                player.stop()
                val repo = withContext(Dispatchers.IO) { repository }
                val meta = repo.meta(item.type, item.id)
                val episode = meta.videos.filter { it.season > 0 }
                    .minWithOrNull(compareBy<Episode> { it.season }.thenBy { it.episode })
                val target: Episode? = episode
                val id = target?.id ?: meta.id
                val title = if (target != null) "${meta.name} · S${target.season} E${target.episode}" else meta.name
                currentItem = meta
                val (hasPrevious, hasNext) = episodeBounds(meta, target)
                mutableState.update {
                    it.copy(
                        detail = null,
                        selectedEpisode = target,
                        selectedSeason = target?.season ?: it.selectedSeason,
                        playback = it.playback.copy(
                            title = title,
                            buffering = true,
                            seriesId = meta.id.takeIf { meta.type == "series" },
                            season = target?.season ?: 0,
                            episode = target?.episode ?: 0,
                            hasPrevious = hasPrevious,
                            hasNext = hasNext,
                        ),
                    )
                }
                val memoryKey = progressKey(meta.id, target)
                val source = rankedSources(meta.type, id, memoryKey).firstOrNull()?.source
                if (source == null) {
                    showNoSourcesError()
                    return@launch
                }
                currentSource = source
                val media = resolveSource(source, state.value.settings.engineMode)
                currentMedia = media
                rememberSource(memoryKey, source)
                if (room.session.value.local && room.session.value.role == RoomRole.HOST)
                    withContext(Dispatchers.IO) { streamProxy.setSource(media.url, listening = true) }
                activeSubtitle = null
                startPlayer(media.url, title, item.poster, 0L, true)
                broadcast()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                mutableState.update {
                    it.copy(playback = it.playback.copy(buffering = false, error = friendlyError(e, "Could not start that title.")))
                }
            }
        }
    }

    // ------------------------------------------------------------------ library

    /** The account that should receive writes: signed in *and* the shelf set to Stremio. */
    private fun activeAccount(): StremioAccount? = state.value.account
        ?.takeIf { state.value.settings.syncsWithAccount(signedIn = true) }

    override fun toggleLibrary(item: MediaItem) = changeLibraryMembership(item, inLibrary = null)

    override fun addToLibrary(item: MediaItem) = changeLibraryMembership(item, inLibrary = true)

    private fun changeLibraryMembership(item: MediaItem, inLibrary: Boolean?) {
        viewModelScope.launch {
            settingsLoaded.await()
            libraryMembershipLock.withLock {
                val account = activeAccount()
                val next = withContext(Dispatchers.IO) {
                    val library = libraryStore.changeLibraryMembership(item, inLibrary)
                    if (account != null && inLibrary != false) {
                        rememberLock.withLock { libraryStore.remember(item) }
                    }
                    library
                }
                val saved = next.any { it.id == item.id }
                mutableState.update {
                    it.copy(library = next, libraryActionsFor = if (inLibrary == false) null else it.libraryActionsFor)
                }
                message(when {
                    saved -> "Added to your library."
                    inLibrary == false -> "Removed ${item.name} from your library."
                    else -> "Removed from your library."
                })
                if (account != null && account == activeAccount()) {
                    pushToAccount { stremioSync.pushItem(account, item, inLibrary = saved) }
                }
            }
        }
    }

    override fun toggleWatched(key: String, item: MediaItem?) {
        val account = activeAccount()
        viewModelScope.launch {
            settingsLoaded.await()
            val target = continueWatchingLock.withLock {
                val (watched, target) = withContext(Dispatchers.IO) {
                    val watched = libraryStore.toggleWatched(key)
                    val target = if (account == null) null else item ?: libraryStore.knownItem(key.substringBefore('|'))
                    if (target != null) rememberLock.withLock { libraryStore.remember(target) }
                    watched to target
                }
                mutableState.update { it.copy(watched = watched) }
                target
            }
            if (account != null && target != null && activeAccount() == account) {
                pushToAccount { stremioSync.pushItem(account, target) }
            }
        }
    }

    override fun openLibrary() {
        mutableState.update { it.copy(libraryOpen = true, libraryActionsFor = null) }
    }

    override fun closeLibrary() {
        mutableState.update { it.copy(libraryOpen = false, libraryActionsFor = null) }
    }

    override fun showLibraryActions(id: String?) {
        mutableState.update { it.copy(libraryActionsFor = id) }
    }

    override fun removeFromLibrary(item: MediaItem) = changeLibraryMembership(item, inLibrary = false)

    // ------------------------------------------------------------------ account

    override fun showAccount(show: Boolean) {
        // A sheet that closes must not keep polling Stremio for a code nobody can see.
        if (!show) cancelLinkSignIn()
        mutableState.update { it.copy(accountSheet = show, accountError = null) }
    }

    override fun signIn(email: String, password: String) = authenticate {
        accountClient.login(email, password)
    }

    override fun signInWithToken(token: String) = authenticate {
        accountClient.loginWithToken(token)
    }

    /**
     * Stremio's own password-free flow: create a code, show it as a QR, and read it until Stremio
     * confirms. Network work stays on IO, and the wait stops on cancel, success or failure.
     */
    override fun startLinkSignIn() {
        if (state.value.account != null || state.value.accountBusy) return
        linkSignInJob?.cancel()
        linkSignInJob = viewModelScope.launch {
            mutableState.update { it.copy(linkSignIn = LinkSignIn.Waiting(), accountError = null) }
            try {
                if (!withContext(Dispatchers.IO) { accountStore.secure }) {
                    val text = "This phone can't store a sign-in securely, so Tandem can't sign in here."
                    mutableState.update { it.copy(linkSignIn = LinkSignIn.Failed(text)) }
                    return@launch
                }
                val link = withContext(Dispatchers.IO) { accountClient.linkCreate() }
                mutableState.update { it.copy(linkSignIn = LinkSignIn.Waiting(link.code, link.link)) }
                val result = awaitLinkApproval(
                    code = link.code,
                    read = { code -> withContext(Dispatchers.IO) { accountClient.linkRead(code) } },
                )
                when (result) {
                    is StremioLinkRead.AuthKey -> {
                        mutableState.update { it.copy(linkSignIn = LinkSignIn.SigningIn) }
                        authenticate { accountClient.loginWithToken(result.key) }
                    }
                    is StremioLinkRead.Failed ->
                        mutableState.update { it.copy(linkSignIn = LinkSignIn.Failed(result.message)) }
                    // The wait retries dropped reads itself; this only keeps the branches honest.
                    is StremioLinkRead.Unreachable ->
                        mutableState.update { it.copy(linkSignIn = LinkSignIn.Failed(result.message)) }
                    StremioLinkRead.Pending -> Unit
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutableState.update { it.copy(linkSignIn = LinkSignIn.Failed(accountMessage(e))) }
            }
        }
    }

    override fun cancelLinkSignIn() {
        linkSignInJob?.cancel()
        linkSignInJob = null
        if (state.value.linkSignIn != LinkSignIn.Idle) {
            mutableState.update { it.copy(linkSignIn = LinkSignIn.Idle) }
        }
    }

    override fun signOut() {
        val account = state.value.account ?: return
        syncJob?.cancel()
        syncJob = null
        mutableState.update { it.copy(accountBusy = true, accountError = null) }
        viewModelScope.launch {
            // Detach first: a slow logout must not leave the sheet pointing at a session that is
            // already going away, and the shelf falls back to this phone.
            mutableState.update {
                it.copy(
                    account = null,
                    accountBusy = false,
                    accountError = null,
                    accountSheet = false,
                    sync = SyncStatus(),
                    settings = it.settings.copy(librarySource = LibrarySource.LOCAL),
                )
            }
            withContext(Dispatchers.IO) {
                settingsStore.saveLibrarySource(LibrarySource.LOCAL)
                accountStore.clear()
            }
            stremioSync.forget()
            runCatching { accountClient.logout(account) }
            message("Signed out of Stremio. The library stays on this phone.")
        }
    }

    override fun syncNow() = syncAccount(pushLocal = true)

    /**
     * The shelf switch. Moving to the account keeps everything this phone recorded while signed
     * out (the merge upload runs right after the pull); moving back stops all sync and leaves the
     * last mirrored copy in place, never a blank grid.
     */
    override fun setLibrarySource(source: LibrarySource) {
        val current = state.value.settings.librarySource
        if (source == current) return
        if (source == LibrarySource.STREMIO && state.value.account == null) {
            message("Sign in to Stremio before using its library.")
            return
        }
        if (source == LibrarySource.LOCAL) {
            // Nothing about the phone-only shelf needs the network: stop a pull that is already
            // running instead of letting it land after the switch.
            syncJob?.cancel()
            syncJob = null
        }
        mutableState.update {
            it.copy(
                settings = it.settings.copy(librarySource = source),
                sync = if (source == LibrarySource.LOCAL) SyncStatus() else it.sync,
            )
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { settingsStore.saveLibrarySource(source) }
        }
        when (source) {
            LibrarySource.STREMIO -> {
                message("Using your Stremio library.")
                syncAccount(pushLocal = true)
            }
            LibrarySource.LOCAL -> message("Using the library on this phone. Nothing syncs now.")
        }
    }

    private fun authenticate(block: suspend () -> StremioAccount) {
        if (state.value.accountBusy) return
        if (!accountStore.secure) {
            mutableState.update {
                it.copy(accountError = "This phone can't store a sign-in securely, so Tandem can't sign in here.")
            }
            return
        }
        viewModelScope.launch {
            mutableState.update { it.copy(accountBusy = true, accountError = null) }
            try {
                val account = block()
                accountStore.save(account)
                stremioSync.forget()
                // Signing in makes the account the shelf; the merge on that first sync carries
                // over anything this phone recorded while signed out.
                mutableState.update {
                    it.copy(
                        account = account,
                        accountBusy = false,
                        accountError = null,
                        linkSignIn = LinkSignIn.Idle,
                        settings = it.settings.copy(librarySource = LibrarySource.STREMIO),
                    )
                }
                withContext(Dispatchers.IO) { settingsStore.saveLibrarySource(LibrarySource.STREMIO) }
                message("Signed in to Stremio.")
                syncAccount(pushLocal = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val text = accountMessage(e)
                mutableState.update {
                    it.copy(
                        accountBusy = false,
                        accountError = text,
                        // An approved code that still failed to sign in belongs in the QR body,
                        // not in a "waiting" line that would never move again.
                        linkSignIn = when (it.linkSignIn) {
                            LinkSignIn.SigningIn -> LinkSignIn.Failed(text)
                            else -> it.linkSignIn
                        },
                    )
                }
            }
        }
    }

    /**
     * Pulls the account library into the local mirror, then (on sign-in, on a source switch and
     * on demand) uploads whatever the mirror has that the account does not. Every phase lands in
     * [SyncStatus] so the sheet can say what is actually happening instead of "Syncing…".
     */
    private fun syncAccount(pushLocal: Boolean) {
        val account = state.value.account ?: return
        if (state.value.settings.librarySource != LibrarySource.STREMIO) return
        if (state.value.sync.busy) return
        syncJob = viewModelScope.launch {
            mutableState.update {
                it.copy(sync = SyncStatus(phase = SyncPhase.PULLING), accountError = null)
            }
            try {
                val result = stremioSync.pull(account, keepLocal = pushLocal)
                updateContinueWatching {
                    it.copy(
                        sync = it.sync.copy(phase = SyncPhase.APPLYING, pulled = result.titles),
                        library = result.library,
                        watched = result.watched,
                    )
                }
                val pushed = if (pushLocal) {
                    stremioSync.pushAll(account) { id ->
                        libraryStore.knownItem(id) ?: libraryStore.library().firstOrNull { it.id == id }
                    }
                } else {
                    0
                }
                mutableState.update {
                    it.copy(sync = it.sync.copy(phase = SyncPhase.ADDONS, pushed = pushed))
                }
                val addedAddons = syncAddons(account, pushLocal)
                lastAutoSyncAt = System.currentTimeMillis()
                mutableState.update {
                    it.copy(
                        sync = SyncStatus(
                            phase = SyncPhase.DONE,
                            pulled = result.titles,
                            pushed = pushed,
                            addons = addedAddons,
                            at = System.currentTimeMillis(),
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val text = accountMessage(e)
                mutableState.update {
                    it.copy(
                        sync = it.sync.copy(phase = SyncPhase.FAILED, error = text),
                        accountError = text,
                    )
                }
            }
        }
    }

    /**
     * Writes a local change back without blocking or interrupting playback. A failed push is
     * reported in the account sheet; the local mirror remains the fallback and the next Sync now
     * retries it.
     */
    private fun pushToAccount(block: suspend () -> Unit) {
        if (activeAccount() == null) return
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutableState.update {
                    it.copy(accountError = accountMessage(e))
                }
            }
        }
    }

    private fun accountMessage(error: Throwable): String = when (error) {
        is StremioApiException -> error.message ?: "Stremio couldn't do that."
        else -> error.message?.takeIf { it.isNotBlank() }
            ?: "Couldn't reach Stremio. Check your connection and try again."
    }

    // ------------------------------------------------------------------ addons

    override fun showAddons(show: Boolean) {
        mutableState.update {
            it.copy(addonSheet = show, addonError = null, addonMessage = null, addonEditing = false)
        }
        if (show) {
            loadAddons()
            refreshConfiguredAddons()
        }
    }

    override fun addAddon(url: String) {
        if (state.value.addonBusy) return
        viewModelScope.launch {
            mutableState.update { it.copy(addonBusy = true, addonError = null, addonMessage = null) }
            try {
                val installed = withContext(Dispatchers.IO) { addonStore.install(url) }
                val all = withContext(Dispatchers.IO) { addonStore.addons() }
                mutableState.update {
                    it.copy(addons = all, addonBusy = false, addonMessage = "Added ${installed.name}.")
                }
                addonsChanged()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutableState.update { it.copy(addonBusy = false, addonError = addonMessageFor(e)) }
            }
        }
    }

    override fun removeAddon(transportUrl: String) {
        mutateAddons { addonStore.remove(transportUrl) }
    }

    override fun toggleAddon(transportUrl: String, enabled: Boolean) {
        mutateAddons { addonStore.setEnabled(transportUrl, enabled) }
    }

    override fun moveAddon(transportUrl: String, up: Boolean) {
        mutateAddons { addonStore.move(transportUrl, up) }
    }

    override fun setAddonEditing(editing: Boolean) {
        mutableState.update { it.copy(addonEditing = editing) }
    }

    override fun showAddonHub(show: Boolean) {
        mutableState.update { it.copy(addonHubVisible = show, addonHubError = null) }
        if (show && state.value.addonHub.isEmpty() && !state.value.addonHubLoading) refreshAddonHub()
    }

    override fun refreshAddonHub() {
        if (state.value.addonHubLoading) return
        viewModelScope.launch {
            mutableState.update { it.copy(addonHubLoading = true, addonHubError = null) }
            try {
                val entries = withContext(Dispatchers.IO) { addonStore.hub() }
                mutableState.update { it.copy(addonHub = entries, addonHubLoading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutableState.update {
                    it.copy(addonHubLoading = false, addonHubError = addonMessageFor(e))
                }
            }
        }
    }

    /**
     * Opens the configuration page the addon publishes at `<transport>/configure`, then re-reads
     * its manifest when the user comes back, because a configured addon serves a different one.
     */
    override fun configureAddon(transportUrl: String) {
        val addon = state.value.addons.firstOrNull { it.transportUrl == transportUrl } ?: return
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(addon.configureUrl))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val opened = runCatching { app.startActivity(intent) }.isSuccess
        if (!opened) {
            message("No browser is available to open this addon's settings.")
            return
        }
        pendingConfiguredUrl = transportUrl
        viewModelScope.launch {
            delay(2_000)
            runCatching { withContext(Dispatchers.IO) { addonStore.refresh(transportUrl) } }
            loadAddons()
        }
    }

    private fun loadAddons() {
        viewModelScope.launch {
            val installed = installedAddons()
            mutableState.update { it.copy(addons = installed) }
        }
    }

    /**
     * The installed addons, or none when the store cannot be read. This runs on every launch,
     * and a throw inside [viewModelScope] takes the whole process down, so an unreadable store
     * would crash the app on start instead of showing an empty shelf.
     */
    private suspend fun installedAddons(): List<InstalledAddon> = withContext(Dispatchers.IO) {
        try {
            addonStore.addons()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Configurable addons are the only ones whose manifest can change behind our back. */
    private fun refreshConfiguredAddons() {
        val targets = state.value.addons.filter { it.configurable }.map { it.transportUrl }
        if (targets.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            var changed = false
            targets.forEach { url ->
                if (runCatching { addonStore.refresh(url) }.isSuccess) changed = true
            }
            if (changed) {
                val installed = installedAddons()
                mutableState.update { it.copy(addons = installed) }
            }
        }
    }

    private fun mutateAddons(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { block() }
                loadAddons()
                addonsChanged()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutableState.update { it.copy(addonError = addonMessageFor(e)) }
            }
        }
    }

    /** A changed addon set changes catalogs, sources and, when the account owns the shelf, its collection. */
    private fun addonsChanged() {
        refreshHome()
        activeAccount()?.let { account ->
            viewModelScope.launch {
                try {
                    val descriptors = withContext(Dispatchers.IO) { addonStore.descriptors() }
                    accountClient.setAddons(account, descriptors)
                    withContext(Dispatchers.IO) { addonStore.markUploaded() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // The local set is authoritative for this phone; the next sync retries.
                }
            }
        }
    }

    /** Pulls the account's addon collection and writes back anything this phone added. */
    private suspend fun syncAddons(account: StremioAccount, pushLocal: Boolean): Int {
        return try {
            val remote = accountClient.addons(account)
            val merge = withContext(Dispatchers.IO) { addonStore.mergeRemote(remote) }
            val descriptors = withContext(Dispatchers.IO) { addonStore.descriptors() }
            // Order is part of the collection: it decides which source is listed first, so the
            // comparison is ordered, not a set.
            val remoteOrder = remote.mapNotNull { descriptor -> addonUrlOf(descriptor) }
            val localOrder = descriptors.mapNotNull { descriptor -> addonUrlOf(descriptor) }
            if (descriptors.isNotEmpty() &&
                (pushLocal || merge.added > 0 || merge.removed > 0 || remoteOrder != localOrder)
            ) {
                accountClient.setAddons(account, descriptors)
                withContext(Dispatchers.IO) { addonStore.markUploaded() }
            }
            val installed = withContext(Dispatchers.IO) { addonStore.addons() }
            mutableState.update { it.copy(addons = installed) }
            if (merge.added > 0 || merge.removed > 0) refreshHome()
            merge.added
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Signing in must not fail because the addon collection is unavailable.
            android.util.Log.w(PLAYBACK_TAG, "addon sync failed: ${e.message}")
            0
        }
    }

    /** The transport root of a `Descriptor`, or null when it has none. */
    private fun addonUrlOf(descriptor: kotlinx.serialization.json.JsonObject): String? {
        val raw = (descriptor["transportUrl"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: return null
        return normalizeAddonUrl(raw)?.lowercase()
    }

    private fun addonMessageFor(error: Throwable): String = when (error) {
        is AddonException -> error.message ?: "That addon couldn't be added."
        // Never surface raw exception text here: URL parser and HTTP errors can echo the install
        // link, which for configured addons carries a debrid API key in its path.
        else -> "That addon couldn't be added. Check the link and your connection."
    }

    // ------------------------------------------------------------------ subtitles

    /**
     * Asks every installed subtitle addon once per attach. Empty is a normal answer, so a failure
     * here never interrupts playback or surfaces an error over the film.
     */
    private fun loadAddonSubtitles(item: MediaItem?, episode: Episode?) {
        val id = when {
            item == null -> return
            item.type == "series" -> episode?.id
            else -> item.id
        }
        if (id.isNullOrBlank()) return
        subtitleJob?.cancel()
        mutableState.update {
            it.copy(addonSubtitles = emptyList(), addonSubtitlesLoading = true, selectedSubtitle = null)
        }
        subtitleJob = viewModelScope.launch {
            val tracks = try {
                val repo = withContext(Dispatchers.IO) { repository }
                repo.subtitles(item.type, id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            // Add-ons answer in their own order and often repeat the same file; one tidy list is
            // what the picker can actually show without making people scroll past duplicates.
            val ordered = orderSubtitleOptions(tracks)
            mutableState.update { it.copy(addonSubtitles = ordered, addonSubtitlesLoading = false) }
        }
    }

    override fun selectSubtitle(subtitle: SubtitleOption?) {
        if (subtitle == null) {
            selectTrack("text:off")
            return
        }
        val media = currentMedia ?: return
        val position = player.currentPosition.coerceAtLeast(0)
        val playing = player.playWhenReady
        activeSubtitle = subtitle
        attachMedia(
            url = media.url,
            title = state.value.playback.title,
            poster = state.value.playback.poster,
            position = position,
            playing = playing,
            subtitle = subtitle,
        )
        mutableState.update {
            it.copy(playback = it.playback.copy(buffering = true))
        }
    }

    /**
     * Metadata for anything played is kept in the background so a later account push can name a
     * watched mark created before the next detail fetch. Confined to one coroutine, so two plays
     * cannot lose each other's record in a read-modify-write.
     */
    private fun rememberItem(item: MediaItem?) {
        if (item == null || item.id.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            rememberLock.withLock { libraryStore.remember(item) }
        }
    }

    override fun removeFromContinueWatching(key: String) {
        viewModelScope.launch {
            updateContinueWatching(change = { libraryStore.dismissContinueWatching(key) })
            message("Removed from Continue watching.")
        }
    }

    /** Keep a queued playback save or account refresh from publishing an older rail snapshot. */
    private suspend fun updateContinueWatching(
        change: () -> Unit = {},
        update: (UiState) -> UiState = { it },
    ) = continueWatchingLock.withLock {
        val progress = withContext(Dispatchers.IO) {
            change()
            libraryStore.continueWatching()
        }
        mutableState.update {
            update(it).copy(
                continueWatching = progress.rail,
                continueEntries = progress.entriesByTitle,
                inProgressIds = progress.inProgressIds,
            )
        }
    }

    override fun openContinue(entry: ContinueItem) {
        if (entry.item.id in state.value.continueDetailsOnTap) {
            openContinueDetails(entry)
        } else {
            resumeContinue(entry)
        }
    }

    private fun recordContinueClosure() {
        val title = continuePlaybackTitle ?: return
        continuePlaybackTitle = null
        mutableState.update { it.copy(continueDetailsOnTap = it.continueDetailsOnTap + title) }
    }

    override fun resumeContinue(entry: ContinueItem) {
        val saved = state.value.continueEntries[entry.item.id] ?: return
        val detail = state.value.detail?.takeIf { it.id == saved.item.id }
        val item = detail ?: saved.item
        if (isGuest()) {
            requestMovie(item)
            return
        }
        val episode = saved.episode?.let { remembered ->
            item.videos.firstOrNull { it.id == remembered.id } ?: remembered
        }
        continuePlaybackTitle = item.id
        currentItem = item
        rememberItem(item)
        currentSource = null
        currentMedia = null
        activeSubtitle = null
        mutableCues.value = emptyList()
        lastRemote = null
        guestSourceKey = null
        watchedForThisPlayback = false
        lastProgressSavedAt = 0L
        tapStartedAt = SystemClock.elapsedRealtime()
        mutableProgress.value = PlayerProgress()
        val title = if (episode != null) "${item.name} · S${episode.season} E${episode.episode}" else item.name
        val (hasPrevious, hasNext) = episodeBounds(item, episode)
        mutableState.update {
            it.copy(
                sourceSheet = false,
                selectedSeason = episode?.season ?: 1,
                selectedEpisode = episode,
                playback = PlaybackUi(
                    visible = true,
                    title = title,
                    poster = item.poster,
                    buffering = true,
                    seriesId = item.id.takeIf { item.type == "series" },
                    season = episode?.season ?: 0,
                    episode = episode?.episode ?: 0,
                    hasPrevious = hasPrevious,
                    hasNext = hasNext,
                ),
            )
        }
        playbackJob?.cancel()
        playbackJob = viewModelScope.launch {
            try {
                player.stop()
                mutableCues.value = emptyList()
                val memoryKey = progressKey(item.id, episode)
                val source = rankedSources(item.type, episode?.id ?: item.id, memoryKey).firstOrNull()?.source
                if (source == null) {
                    showNoSourcesError()
                    return@launch
                }
                currentSource = source
                val media = resolveSource(
                    source,
                    state.value.settings.engineMode,
                    startOffsetMs = saved.positionMs,
                    durationMs = saved.durationMs,
                )
                currentMedia = media
                rememberSource(memoryKey, source)
                if (room.session.value.local && room.session.value.role == RoomRole.HOST)
                    withContext(Dispatchers.IO) { streamProxy.setSource(media.url, listening = true) }
                activeSubtitle = null
                startPlayer(media.url, title, item.poster, saved.positionMs, true)
                broadcast()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                mutableState.update { it.copy(playback = it.playback.copy(buffering = false, error = friendlyError(e, "Could not resume this title."))) }
            }
        }
    }

    /**
     * Save a resume point every few seconds while something is playing, and immediately when the
     * player is being closed or paused. Within 20 s of the end the title flips to watched instead,
     * so a film that stops one second short of the credits does not become a resume point.
     */
    private fun saveProgressIfNeeded(force: Boolean = false) {
        val playback = state.value.playback
        val item = currentItem ?: return
        if (!playback.visible) return
        val clock = mutableProgress.value
        val duration = clock.durationMs.takeIf { it > 0 } ?: playback.durationMs
        if (duration <= 0) return
        if (clock.positionMs >= duration - FINISH_WINDOW_MS) {
            finishWatching()
            return
        }
        if (playback.ended) return
        val now = System.currentTimeMillis()
        if (!force && now - lastProgressSavedAt < PROGRESS_INTERVAL_MS) return
        lastProgressSavedAt = now
        val episode = episodeFor(playback, item)
        val position = clock.positionMs
        val account = activeAccount()
        viewModelScope.launch {
            updateContinueWatching(change = {
                libraryStore.saveProgress(item, episode, position, duration)
            })
            rememberItem(item)
            if (account != null && (force || now - lastProgressPushAt >= REMOTE_PROGRESS_INTERVAL_MS)) {
                lastProgressPushAt = now
                val entry = withContext(Dispatchers.IO) { libraryStore.entryFor(item.id, episode) }
                if (entry != null) {
                    pushToAccount { stremioSync.pushItem(account, item, progress = entry) }
                }
            }
        }
    }

    /** Reaching the end marks the film or episode watched and drops its resume point. */
    private fun finishWatching() {
        if (watchedForThisPlayback) return
        val playback = state.value.playback
        val item = currentItem ?: return
        val played = mutableProgress.value.durationMs.takeIf { it > 0 } ?: playback.durationMs
        if (played <= 0) return
        watchedForThisPlayback = true
        app.telemetry.watched(item.type)
        val episode = episodeFor(playback, item)
        val key = progressKey(item.id, episode)
        val account = activeAccount()
        viewModelScope.launch {
            var watched = emptySet<String>()
            updateContinueWatching(change = {
                watched = libraryStore.markWatched(key)
                libraryStore.finishProgress(key)
            }) {
                it.copy(watched = watched)
            }
            if (account != null) {
                withContext(Dispatchers.IO) { rememberLock.withLock { libraryStore.remember(item) } }
                pushToAccount {
                    stremioSync.pushItem(account, item, clearProgress = true)
                }
            }
        }
    }

    private fun episodeFor(playback: PlaybackUi, item: MediaItem): Episode? {
        if (item.type != "series") return null
        return item.videos.firstOrNull { it.season == playback.season && it.episode == playback.episode }
            ?: state.value.selectedEpisode
    }

    // ------------------------------------------------------------------ storage

    override fun refreshStorage() {
        if (state.value.storageClearing) return
        storageScanJob?.cancel()
        storageScanJob = viewModelScope.launch { scanStorage() }
    }

    override fun clearStorage(bucketId: String) {
        if (state.value.storageClearing) return
        val targets = state.value.storage.filter {
            it.clearableBytes > 0 && (it.id == bucketId || bucketId == StorageAudit.ALL)
        }
        if (targets.isEmpty()) return
        storageScanJob?.cancel()
        mutableState.update { it.copy(storageClearing = true) }
        viewModelScope.launch {
            try {
                var cleared = true
                for (bucket in targets) {
                    val removed = if (bucket.id == StorageAudit.UPDATES) {
                        updater.clearCache()
                    } else {
                        withContext(Dispatchers.IO) { storageAudit.clear(bucket.id) }
                    }
                    if (!removed) cleared = false
                }
                scanStorage()
                // Name what was cleared: one row's Clear saying "Unused files cleared" read like
                // the whole cache had gone.
                val what = if (bucketId == StorageAudit.ALL) {
                    "Unused files"
                } else {
                    state.value.storage.firstOrNull { it.id == bucketId }?.label ?: "Cache"
                }
                message(if (cleared) "$what cleared." else "Some files couldn't be cleared.")
            } finally {
                mutableState.update { it.copy(storageClearing = false) }
            }
        }
    }

    private suspend fun scanStorage() {
        val protectUpdate = updater.cacheInUse
        val snapshot = withContext(Dispatchers.IO) { storageAudit.scan(protectUpdate) }
        mutableState.update {
            it.copy(
                storage = snapshot.buckets,
                storageTotal = snapshot.buckets.sumOf { bucket -> bucket.bytes },
                storageFree = snapshot.freeBytes,
            )
        }
    }

    // ------------------------------------------------------------------- engine

    override fun selectEnginePreset(preset: EnginePreset) {
        val settings = state.value.settings
        val next = when (preset) {
            EnginePreset.STREMIO_APP -> settings.copy(
                engineMode = EngineMode.STREMIO,
                stremioUrl = AppSettings.DEFAULT_STREMIO_URL,
                engineCustom = false,
            )
            EnginePreset.BUILT_IN -> settings.copy(
                engineMode = EngineMode.STANDALONE,
                stremioUrl = AppSettings.DEFAULT_STREMIO_URL,
                engineCustom = false,
            )
            EnginePreset.CUSTOM -> settings.copy(
                engineMode = EngineMode.STREMIO,
                stremioUrl = settings.customStremioUrl,
                engineCustom = true,
            )
        }
        updateSettings(next)
    }

    override fun updateSettings(settings: AppSettings) {
        val previous = state.value.settings
        val engineChanged = settings.enginePreset != previous.enginePreset || settings.stremioUrl != previous.stremioUrl
        // A failed session is a dead end; let the user switch engines from Settings to recover.
        if (engineChanged && state.value.playback.visible && state.value.playback.error == null) {
            message("Close playback before changing the streaming engine."); return
        }
        try {
            val saved = settingsStore.save(settings)
            if (engineChanged) {
                engineProbeJob?.cancel()
                cancelSourceWarmup()
                engineStatusJob?.cancel()
                engine?.close()
                engine = null
            }
            mutableState.update { current ->
                current.copy(
                    settings = saved.copy(
                        subtitles = current.settings.subtitles,
                        layoutMode = current.settings.layoutMode,
                    ),
                    engineAvailable = if (engineChanged) null else current.engineAvailable,
                    engineTestMessage = if (engineChanged) null else current.engineTestMessage,
                    engineChecking = !engineChanged && current.engineChecking,
                    engineStatus = if (engineChanged) EngineStatus() else current.engineStatus,
                )
            }
            if (engineChanged && state.value.playback.visible) {
                // The player is showing a failure; restart it on the new engine right away.
                retryPlayback()
            }
            if (engineChanged) checkSelectedEngine(force = true)
        }
        catch (e: Exception) { message(e.message ?: "Check your settings.") }
    }

    override fun setLayoutMode(mode: LayoutMode) {
        val current = state.value
        if (!current.settingsLoaded || current.settings.layoutMode == mode) return
        mutableState.update { it.copy(settings = it.settings.copy(layoutMode = mode)) }
        viewModelScope.launch(layoutSaveDispatcher) { settingsStore.saveLayoutMode(mode) }
    }

    override fun showSubtitleSettings(show: Boolean) {
        mutableState.update { it.copy(subtitleSheet = show) }
    }

    override fun updateSubtitleStyle(persist: Boolean, change: (SubtitleStyle) -> SubtitleStyle) {
        val updated = mutableState.updateAndGet { current ->
            val style = change(current.settings.subtitles).normalized()
            current.copy(settings = current.settings.copy(subtitles = style))
        }
        if (persist) subtitleSaves.trySend(updated.settings.subtitles)
    }

    override fun probeEngine() = checkSelectedEngine(force = true)

    private fun checkSelectedEngine(force: Boolean) {
        val current = state.value
        val settings = current.settings
        if (!current.settingsLoaded || current.engineChecking) return
        if (settings.enginePreset == EnginePreset.CUSTOM && settings.stremioUrl.isBlank()) return
        if (!force && current.engineAvailable == true && engine != null) return

        val seq = ++engineProbeSeq
        mutableState.update { it.copy(engineChecking = true, engineTestMessage = null) }
        engineProbeJob = viewModelScope.launch {
            try {
                val available = try {
                    getEngine().probe(force)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    false
                }
                val explanation = if (available) null else when (settings.enginePreset) {
                    EnginePreset.STREMIO_APP -> "Open Stremio on this phone, then check again."
                    EnginePreset.BUILT_IN -> "Tandem couldn't start its built-in engine. Check again to retry."
                    EnginePreset.CUSTOM -> "Check the address and whether this phone can reach the server."
                }
                mutableState.update {
                    it.copy(engineChecking = false, engineAvailable = available, engineTestMessage = explanation)
                }
            } finally {
                // A cancelled check must not leave Settings spinning forever.
                if (engineProbeSeq == seq) mutableState.update { it.copy(engineChecking = false) }
            }
        }
    }

    private fun checkEngineInSettings() {
        viewModelScope.launch {
            settingsLoaded.await()
            if (state.value.tab == AppTab.SETTINGS) checkSelectedEngine(force = false)
        }
    }

    override fun useBuiltInEngine() = selectEnginePreset(EnginePreset.BUILT_IN)

    override fun openStremio() {
        val intent = listOf("com.stremio.one", "com.stremio.two").firstNotNullOfOrNull { app.packageManager.getLaunchIntentForPackage(it) }
        if (intent != null) app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        else runCatching { app.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.stremio.com/downloads")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    override fun selectTrack(id: String) {
        val builder = player.trackSelectionParameters.buildUpon()
        if (id == "text:off") {
            activeSubtitle = null
            selectAddonWhenReady = false
            builder.clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            player.trackSelectionParameters = builder.build()
            return
        }
        val parts = id.split(':')
        if (parts.size != 3) return
        val type = parts[0].toIntOrNull() ?: return
        val groupIndex = parts[1].toIntOrNull() ?: return
        val trackIndex = parts[2].toIntOrNull() ?: return
        val groups = player.currentTracks.groups
        val remembered = trackGroups[id]
        val liveIndex = when {
            groups.getOrNull(groupIndex)
                ?.let { it.type == type && (remembered == null || it.mediaTrackGroup == remembered) } == true -> groupIndex
            remembered != null -> groups.indexOfFirst { it.type == type && it.mediaTrackGroup == remembered }
            else -> -1
        }
        val group = groups.getOrNull(liveIndex)
        if (group == null || group.type != type || trackIndex !in 0 until group.length) {
            // The stream changed while the sheet was open: redraw the rows instead of guessing.
            publishTracks(player.currentTracks)
            return
        }
        if (type == C.TRACK_TYPE_TEXT) {
            activeSubtitle = null
            selectAddonWhenReady = false
        }
        builder.setTrackTypeDisabled(type, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
        player.trackSelectionParameters = builder.build()
    }

    override fun refreshTracks() = publishTracks(player.currentTracks)

    /**
     * Rebuilds the audio and subtitle rows from Media3's current tracks.
     *
     * Every track the container reports is listed, including one this phone cannot decode: the
     * old list dropped unsupported tracks, so a stream whose only audio was AC-3 looked like it
     * had no audio at all and the audio button never appeared. The add-on's own subtitle file is
     * the one omission, because the add-on section already names it. Bitmap subtitles (PGS,
     * VobSub) are listed as unplayable, so a stream whose only subtitles are images no longer
     * looks like a stream with none.
     */
    private fun publishTracks(tracks: Tracks) {
        trackGroups.clear()
        val subtitleRows = ArrayList<PlayerTrack>()
        val audioRows = ArrayList<PlayerTrack>()
        var addonSelected = false
        var embeddedSubtitleSelected = false
        var addonTrack: TrackGroup? = null
        var addonTrackIndex = 0

        tracks.groups.forEachIndexed { groupIndex, group ->
            val type = group.type
            val isSubtitle = type == C.TRACK_TYPE_TEXT || type == C.TRACK_TYPE_IMAGE
            if (!isSubtitle && type != C.TRACK_TYPE_AUDIO) return@forEachIndexed
            for (trackIndex in 0 until group.length) {
                val format = group.getTrackFormat(trackIndex)
                val selected = group.isTrackSelected(trackIndex)
                val playable = group.isTrackSupported(trackIndex)
                if (isSubtitle) {
                    if (type == C.TRACK_TYPE_TEXT &&
                        format.id?.substringAfterLast(':') == ADDON_SUBTITLE_TRACK_ID
                    ) {
                        if (selected) addonSelected = true
                        addonTrack = group.mediaTrackGroup
                        addonTrackIndex = trackIndex
                        continue
                    }
                    if (selected && type == C.TRACK_TYPE_TEXT) embeddedSubtitleSelected = true
                    val id = "$type:$groupIndex:$trackIndex"
                    trackGroups[id] = group.mediaTrackGroup
                    // Bitmap subtitles (PGS, VobSub) are named but stay unplayable, so a stream
                    // whose only subtitles are images no longer looks like a stream with none.
                    val subtitlePlayable = playable && type == C.TRACK_TYPE_TEXT
                    subtitleRows += subtitleRow(id, format, subtitleRows.size, selected, subtitlePlayable)
                } else {
                    val id = "$type:$groupIndex:$trackIndex"
                    trackGroups[id] = group.mediaTrackGroup
                    audioRows += audioRow(id, format, audioRows.size, selected, playable)
                }
            }
        }

        if (selectAddonWhenReady) {
            selectAddonWhenReady = false
            val group = addonTrack
            if (group != null && !addonSelected) {
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setOverrideForType(TrackSelectionOverride(group, addonTrackIndex))
                    .build()
            }
        }

        val off = PlayerTrack(
            id = "text:off",
            label = "Off",
            selected = !addonSelected && !embeddedSubtitleSelected,
            detail = if (subtitleRows.isEmpty() && addonTrack == null) "No subtitles in this stream" else null,
        )
        android.util.Log.i(
            PLAYBACK_TAG,
            "tracks: ${audioRows.size} audio, ${subtitleRows.size} embedded subtitle",
        )
        mutableState.update {
            it.copy(
                audioTracks = audioRows,
                subtitleTracks = listOf(off) + subtitleRows,
                selectedSubtitle = activeSubtitle?.id?.takeIf { addonSelected },
            )
        }
    }

    private fun subtitleRow(
        id: String,
        format: Format,
        index: Int,
        selected: Boolean,
        playable: Boolean,
    ): PlayerTrack {
        val language = languageName(format.language)
        val label = trackNameOrNull(format.label?.toString())
        val title = label ?: language ?: "Subtitles ${index + 1}"
        return PlayerTrack(
            id = id,
            label = title,
            selected = selected,
            detail = trackDetail(language?.takeIf { !title.contains(it, ignoreCase = true) }),
            badges = subtitleBadges(
                label ?: language,
                forced = (format.selectionFlags and C.SELECTION_FLAG_FORCED) != 0,
                caption = (format.roleFlags and C.ROLE_FLAG_CAPTION) != 0,
            ),
            playable = playable,
        )
    }

    private fun audioRow(
        id: String,
        format: Format,
        index: Int,
        selected: Boolean,
        playable: Boolean,
    ): PlayerTrack {
        val language = languageName(format.language)
        val label = trackNameOrNull(format.label?.toString())
        val title = label ?: language ?: "Audio ${index + 1}"
        return PlayerTrack(
            id = id,
            label = title,
            selected = selected,
            detail = trackDetail(
                language?.takeIf { !title.contains(it, ignoreCase = true) },
                audioCodecName(format.sampleMimeType),
                audioChannelName(format.channelCount),
            ),
            badges = audioBadges(
                label ?: language,
                description = (format.roleFlags and C.ROLE_FLAG_DESCRIBES_VIDEO) != 0,
                dub = (format.roleFlags and C.ROLE_FLAG_DUB) != 0,
                commentary = (format.roleFlags and C.ROLE_FLAG_COMMENTARY) != 0,
            ),
            playable = playable,
        )
    }

    private fun message(message: String) { mutableState.update { it.copy(message = message) } }
    override fun clearMessage() { mutableState.update { it.copy(message = null) } }
    override fun checkForUpdates() = updater.check()
    override fun showUpdateSheet(show: Boolean) {
        mutableState.update { it.copy(updateSheet = show) }
    }
    override fun downloadUpdate() = updater.download()
    override fun installUpdate() = updater.install()
    override fun openUpdatePage() = updater.openPage()
    override fun dismissUpdate() = updater.dismiss()
    fun onResume() {
        if (firstFrame.isCompleted) updater.onResume()
        if (state.value.tab == AppTab.SETTINGS) checkEngineInSettings()
        resyncConfiguredAddon()
        autoSyncAccount()
        // The first frame does the restore; a later resume only re-checks if it never happened.
        if (firstFrame.isCompleted) resumeRoomIfNeeded()
    }

    /**
     * An addon is configured in a browser. Coming back is the one reliable moment to re-read its
     * manifest, so the row stops saying "Setup needed" without the person reopening the sheet.
     */
    private fun resyncConfiguredAddon() {
        val target = pendingConfiguredUrl ?: return
        pendingConfiguredUrl = null
        viewModelScope.launch(Dispatchers.IO) {
            if (runCatching { addonStore.refresh(target) }.isFailure) return@launch
            val installed = installedAddons()
            mutableState.update { it.copy(addons = installed) }
            addonsChanged()
        }
    }

    /**
     * A quiet catch-up pull when the foreground returns. It never pushes: local changes push as
     * they happen, so a resume only has to collect what another device wrote meanwhile.
     */
    private fun autoSyncAccount() {
        val account = activeAccount() ?: return
        if (!state.value.settingsLoaded || state.value.sync.busy) return
        val now = System.currentTimeMillis()
        if (now - lastAutoSyncAt < AUTO_SYNC_INTERVAL_MS) return
        lastAutoSyncAt = now
        viewModelScope.launch {
            try {
                val result = stremioSync.pull(account, keepLocal = true)
                updateContinueWatching {
                    it.copy(
                        library = result.library,
                        watched = result.watched,
                        sync = it.sync.copy(pulled = result.titles),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A failed background catch-up is not worth a red banner: Sync now reports it.
            }
        }
    }

    /**
     * A live room survives the app going to the background (the process keeps the socket and,
     * for a LAN host, a foreground service keeps the listener). After process death this
     * rebuilds it: a LAN host rebinds the same port and code, a guest rejoins the same code, and
     * a relay host opens a fresh room because the relay is authoritative for its own codes.
     */
    private fun resumeRoomIfNeeded() {
        if (resumeChecked) return
        resumeChecked = true
        if (state.value.room.phase != RoomPhase.IDLE) return
        viewModelScope.launch {
            settingsLoaded.await()
            // Reading preferences is disk work, and this now runs behind the first frame.
            val stored = withContext(Dispatchers.IO) { roomStore.load() } ?: return@launch
            if (room.session.value.phase != RoomPhase.IDLE) return@launch
            if (System.currentTimeMillis() - stored.at > RoomPersistence.MAX_AGE_MS) {
                // The relay's grace window expired long ago and the guests left; rebuilding this
                // room only bought a doomed reconnect and a tab switch on every launch.
                withContext(Dispatchers.IO) { roomStore.clear() }
                return@launch
            }
            // No tab switch: the room shows up in Together, and Discover stays the first screen.
            val settings = state.value.settings
            val name = settings.name.ifBlank { stored.name }
            if (stored.role == RoomRole.HOST) {
                if (stored.local) {
                    room.hostLocal(name, stored.port, stored.code)
                } else {
                    // The relay keeps a dropped room for a grace window; reclaim the code with
                    // the saved key so every link already shared still works.
                    room.hostRelay(name, settings.relayUrl, stored.code, stored.hostKey)
                }
            } else {
                room.join(JoinTarget(stored.code, stored.hostAddress, stored.port), name, settings.relayUrl)
            }
            message("Restoring room ${stored.code}.")
        }
    }

    private fun persistRoom(session: RoomSession) {
        // The initial IDLE emission arrives before the first resume; do not mistake it for
        // the user closing the room and wipe the session that is about to be restored.
        if (session.phase == RoomPhase.IDLE && !resumeChecked) return
        // The session flow emits on every roster and snapshot change; only a real identity or
        // phase change needs a disk write or a service call.
        val marker = "${session.phase}|${session.role}|${session.code}|${session.local}"
        if (marker == roomMarker) return
        roomMarker = marker
        when (session.phase) {
            RoomPhase.LIVE -> {
                roomStore.save(session, state.value.settings.name, room.currentHostKey())
                if (session.role == RoomRole.HOST) RoomService.start(app) else RoomService.stop(app)
            }
            RoomPhase.CONNECTING, RoomPhase.RECONNECTING -> {
                if (session.role == RoomRole.HOST) RoomService.start(app)
            }
            RoomPhase.IDLE, RoomPhase.ENDED, RoomPhase.ERROR -> {
                roomStore.clear()
                RoomService.stop(app)
            }
        }
    }

    /** One user-facing line for any failure: no DNS or socket plumbing in the UI. */
    private fun friendlyError(error: Throwable, fallback: String): String {
        val message = error.message?.trim().orEmpty()
        val network = error is UnknownHostException || error is ConnectException || error is SocketTimeoutException ||
            error is IOException && (
                message.contains("resolve host", true) ||
                    message.contains("no address associated", true) ||
                    message.contains("failed to connect", true) ||
                    message.contains("timeout", true) ||
                    message.contains("timed out", true) ||
                    message.contains("connection", true) && message.contains("refused", true)
                )
        if (network) return "You're offline. Check your connection and try again."
        return message.takeIf { it.isNotBlank() && it.length <= 200 } ?: fallback
    }

    private fun playbackError(error: PlaybackException): String = when (error.errorCode) {
        PlaybackException.ERROR_CODE_DECODING_FAILED, PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> "This phone cannot decode this source. Try a different source or a lower resolution."
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "The stream connection failed. Check the engine and try again."
        else -> "This source could not play (${error.errorCodeName}). Try another source."
    }

    override fun onCleared() {
        if (playerListenersAttached) {
            val active = app.player
            active.removeListener(playerListener)
            active.removeAnalyticsListener(analyticsListener)
            active.stop()
        }
        room.close()
        streamProxy.close()
        engineStatusJob?.cancel()
        subtitleSaves.close()
        subtitleSaveJob?.cancel()
        engine?.close()
        updater.close()
        RoomService.stop(app)
        app.stopService(Intent(app, PlaybackService::class.java))
        super.onCleared()
    }
}
