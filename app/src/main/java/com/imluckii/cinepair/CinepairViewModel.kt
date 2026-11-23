package com.imluckii.cinepair

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem as PlayerItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import com.imluckii.cinepair.data.AddonException
import com.imluckii.cinepair.data.AddonHubEntry
import com.imluckii.cinepair.data.AddonRepository
import com.imluckii.cinepair.data.AddonStore
import com.imluckii.cinepair.data.normalizeAddonUrl
import com.imluckii.cinepair.data.AddonProtocol
import com.imluckii.cinepair.data.AccountStore
import com.imluckii.cinepair.data.CatalogRail
import com.imluckii.cinepair.data.ContinueItem
import com.imluckii.cinepair.data.Episode
import com.imluckii.cinepair.data.InstalledAddon
import com.imluckii.cinepair.data.LibraryStore
import com.imluckii.cinepair.data.MediaItem
import com.imluckii.cinepair.data.OkHttpTransport
import com.imluckii.cinepair.data.SettingsStore
import com.imluckii.cinepair.data.StreamOption
import com.imluckii.cinepair.data.StremioAccount
import com.imluckii.cinepair.data.StremioAccountClient
import com.imluckii.cinepair.data.StremioApiException
import com.imluckii.cinepair.data.StremioSync
import com.imluckii.cinepair.data.SubtitleOption
import com.imluckii.cinepair.data.progressKey
import com.imluckii.cinepair.engine.EngineMedia
import com.imluckii.cinepair.engine.EngineMode
import com.imluckii.cinepair.engine.EngineRequest
import com.imluckii.cinepair.engine.EnginePhase
import com.imluckii.cinepair.engine.EngineStatus
import com.imluckii.cinepair.engine.StandaloneEngine
import com.imluckii.cinepair.engine.StremioEngine
import com.imluckii.cinepair.engine.TorrentEngine
import com.imluckii.cinepair.sync.JoinLinks
import com.imluckii.cinepair.sync.JoinTarget
import com.imluckii.cinepair.sync.PlaybackSnapshot
import com.imluckii.cinepair.sync.MovieRequest
import com.imluckii.cinepair.sync.RoomPersistence
import com.imluckii.cinepair.sync.RoomPhase
import com.imluckii.cinepair.sync.RoomRole
import com.imluckii.cinepair.sync.RoomSession
import com.imluckii.cinepair.sync.WatchRoom
import com.imluckii.cinepair.ui.AppSettings
import com.imluckii.cinepair.ui.AppTab
import com.imluckii.cinepair.ui.PlaybackUi
import com.imluckii.cinepair.ui.PlayerTrack
import com.imluckii.cinepair.ui.UiState
import com.imluckii.cinepair.ui.CinepairModel
import com.imluckii.cinepair.ui.EnginePreset
import com.imluckii.cinepair.update.UpdateManager
import com.imluckii.cinepair.util.LanStreamProxy
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class CinepairViewModel(application: Application) : AndroidViewModel(application), CinepairModel {
    private val app = application as CinepairApplication
    private val settingsStore = SettingsStore(app)
    private val mutableState = MutableStateFlow(UiState(settings = settingsStore.load()))
    override val state = mutableState.asStateFlow()
    override val player: ExoPlayer = app.player
    private val addonStore = AddonStore(app, OkHttpTransport(app.client))
    private val repository = AddonRepository(app, app.client) { addonStore.enabled() }
    private val room = WatchRoom(app.client, viewModelScope)
    private val roomStore = RoomPersistence(app)
    private val libraryStore = LibraryStore(app)
    // The keystore-backed store does disk and crypto work; build and read it off the main thread.
    private val accountStore by lazy { AccountStore(app) }
    private val accountClient by lazy { StremioAccountClient(OkHttpTransport(app.client)) }
    private val stremioSync by lazy { StremioSync(accountClient, libraryStore) }
    private val storageAudit by lazy { app.storageAudit }
    private val updater = UpdateManager(app, app.client, viewModelScope)
    private val streamProxy = LanStreamProxy(app.client)
    private var engine: TorrentEngine? = null
    private var engineMode: EngineMode? = null
    private var engineBase: String? = null
    private var engineStatusJob: Job? = null
    private var searchJob: Job? = null
    private var homeJob: Job? = null
    private var detailJob: Job? = null
    private var sourcesJob: Job? = null
    private var subtitleJob: Job? = null
    private var playbackJob: Job? = null
    private var currentMedia: EngineMedia? = null
    private var activeSubtitle: SubtitleOption? = null
    private var currentSource: StreamOption? = null
    private var currentItem: MediaItem? = null
    private var lastRemote: PlaybackSnapshot? = null
    private var guestSourceKey: String? = null
    private var lastResultRid: String? = null
    private var lastBroadcastAt = 0L
    private var lastJoinTarget: JoinTarget? = null
    private var resumeChecked = false
    private var playerStartedAt = 0L
    private var toastRequestId: String? = null
    private val toastSeen = mutableSetOf<String>()
    private var watchedForThisPlayback = false
    private var lastProgressSavedAt = 0L
    private var lastProgressPushAt = 0L
    private val rememberLock = Mutex()

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            refreshPlayback()
            if (events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_PLAYBACK_STATE_CHANGED)) broadcast()
        }
        override fun onPlayerError(error: PlaybackException) {
            mutableState.update { it.copy(playback = it.playback.copy(buffering = false, error = playbackError(error))) }
        }
        override fun onTracksChanged(tracks: Tracks) { refreshTracks(tracks) }
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY && playerStartedAt != 0L) {
                android.util.Log.i(PLAYBACK_TAG, "player ready after ${SystemClock.elapsedRealtime() - playerStartedAt} ms")
            }
            if (playbackState == Player.STATE_ENDED) finishWatching()
        }
    }

    /** First decoded frame is the real "video started" mark; STATE_READY only means buffered. */
    private val analyticsListener = object : AnalyticsListener {
        override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
            if (playerStartedAt != 0L) {
                android.util.Log.i(
                    PLAYBACK_TAG,
                    "first frame after ${SystemClock.elapsedRealtime() - playerStartedAt} ms (decode ${renderTimeMs} ms)",
                )
            }
        }
    }

    init {
        player.addListener(playerListener)
        player.addAnalyticsListener(analyticsListener)
        mutableState.update {
            it.copy(
                library = libraryStore.library(),
                watched = libraryStore.watched(),
                continueWatching = libraryStore.continueWatching(),
            )
        }
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) { accountStore.load() }
            if (saved != null && mutableState.value.account == null) {
                mutableState.update { it.copy(account = saved) }
                syncAccount(pushLocal = false)
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            // Reading the installed set touches assets and preferences; never on the main thread.
            val installed = addonStore.addons()
            mutableState.update { it.copy(addons = installed) }
        }
        refreshHome()
        probeEngine()
        updater.check()
        viewModelScope.launch { updater.state.collect { value -> mutableState.update { it.copy(update = value) } } }
        viewModelScope.launch { app.online.collect { online -> mutableState.update { it.copy(online = online) } } }
        viewModelScope.launch {
            room.session.collect { session ->
                val previous = mutableState.value.room
                mutableState.update { it.copy(room = session) }
                persistRoom(session)
                updateRequestToast(session)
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
                refreshPlayback()
                if (System.currentTimeMillis() - lastBroadcastAt >= 2_000) broadcast()
                if (room.session.value.role == RoomRole.GUEST && room.session.value.phase == RoomPhase.LIVE && playbackJob?.isActive != true) lastRemote?.let(::followClock)
                saveProgressIfNeeded()
            }
        }
    }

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
            // Leaving Search abandons a pending "request a title" pick.
            requestingTitle = if (tab == AppTab.SEARCH) it.requestingTitle else false,
            profilePrompt = if (tab == AppTab.PARTY && !it.settings.namePrompted) true else it.profilePrompt,
        ) }
    }

    override fun saveProfileName(name: String) {
        val trimmed = name.trim().take(24)
        if (trimmed.isEmpty()) {
            message("Pick a name so people know who they are.")
            return
        }
        updateSettings(state.value.settings.copy(name = trimmed, namePrompted = true))
        mutableState.update { it.copy(profilePrompt = false) }
        // Arriving through a share link prefills the code; once a name exists, finish the join.
        val pending = state.value.joinDraft
        if (lastJoinTarget != null && pending.isNotBlank()) {
            lastJoinTarget = null
            joinRoom(pending)
        }
    }

    override fun dismissProfilePrompt() {
        // The name step is mandatory: without a name a room cannot show who anybody is.
        if (state.value.settings.name.isBlank()) return
        updateSettings(state.value.settings.copy(namePrompted = true))
        mutableState.update { it.copy(profilePrompt = false) }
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
                searchFocus = it.searchFocus + 1,
            )
        }
    }

    override fun openImdb(id: String) {
        val imdbId = id.trim()
        if (!imdbId.startsWith("tt")) { message("This title has no IMDb page."); return }
        runCatching {
            app.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("https://www.imdb.com/title/$imdbId/"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.onFailure { message("Couldn't open IMDb.") }
    }

    override fun refreshHome() {
        homeJob?.cancel()
        val hadRails = state.value.rails.isNotEmpty()
        homeJob = viewModelScope.launch {
            mutableState.update { it.copy(loadingHome = true, homeError = null) }
            try {
                val rails = repository.home()
                val movies = rails.firstOrNull { it.key == "popular-movies" }?.items.orEmpty()
                val series = rails.firstOrNull { it.key == "popular-series" }?.items.orEmpty()
                val trending = (0 until 6).flatMap { listOfNotNull(movies.getOrNull(it), series.getOrNull(it)) }.distinctBy { it.type + it.id }
                val feed = if (trending.isNotEmpty()) listOf(CatalogRail("trending", "Trending now", "mixed", trending)) + rails else rails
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
                    mutableState.update { it.copy(loadingHome = false, homeError = null) }
                    message("Couldn't refresh. Check your connection and try again.")
                } else {
                    mutableState.update { it.copy(rails = feed, loadingHome = false, homeError = null) }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (hadRails) {
                    mutableState.update { it.copy(loadingHome = false, homeError = null) }
                    message("Couldn't refresh. Check your connection and try again.")
                } else {
                    mutableState.update {
                        it.copy(loadingHome = false, homeError = friendlyError(e, "Catalogs could not load. Check your connection and try again."))
                    }
                }
            }
        }
    }

    override fun search(query: String) {
        searchJob?.cancel()
        mutableState.update { it.copy(query = query, searching = query.trim().length >= 2, searchError = null, searchResults = if (query.isBlank()) emptyList() else it.searchResults) }
        if (query.trim().length < 2) { mutableState.update { it.copy(searching = false, searchResults = emptyList()) }; return }
        searchJob = viewModelScope.launch {
            delay(300)
            try {
                val results = repository.search(query.trim())
                mutableState.update { it.copy(searching = false, searchResults = results) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { mutableState.update { it.copy(searching = false, searchError = friendlyError(e, "Search could not load.")) } }
        }
    }

    override fun openMedia(item: MediaItem) {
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
        mutableState.update { it.copy(detail = item, loadingDetail = true, detailError = null, selectedEpisode = null, sourceSheet = false, sources = emptyList(), sourceError = null) }
        detailJob = viewModelScope.launch {
            try {
                val meta = repository.meta(item.type, item.id)
                val remoteWatched = if (meta.type == "series") {
                    stremioSync.watchedFromRemote(meta)
                } else {
                    emptySet()
                }
                val mergedWatched = withContext(Dispatchers.IO) {
                    libraryStore.remember(meta)
                    if (remoteWatched.isNotEmpty()) libraryStore.addWatched(remoteWatched) else null
                }
                val first = meta.videos.filter { it.season > 0 }.minWithOrNull(compareBy<Episode> { it.season }.thenBy { it.episode })
                mutableState.update {
                    it.copy(
                        detail = meta,
                        loadingDetail = false,
                        selectedSeason = first?.season ?: 1,
                        selectedEpisode = first,
                        watched = mergedWatched ?: it.watched,
                    )
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { mutableState.update { it.copy(loadingDetail = false, detailError = friendlyError(e, "Could not load details.")) } }
        }
    }

    override fun closeDetail() { detailJob?.cancel(); sourcesJob?.cancel(); mutableState.update { it.copy(detail = null, sourceSheet = false, loadingDetail = false) } }
    override fun selectSeason(season: Int) { mutableState.update { state -> state.copy(selectedSeason = season, selectedEpisode = state.detail?.videos?.filter { it.season == season }?.minByOrNull { it.episode }) } }
    override fun selectEpisode(episode: Episode) { mutableState.update { it.copy(selectedEpisode = episode, selectedSeason = episode.season) }; showSources() }

    /** Series transport: step through the episode list without leaving the player. */
    override fun nextEpisode() = stepEpisode(forward = true)

    override fun previousEpisode() = stepEpisode(forward = false)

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
        currentItem = item
        lastRemote = null
        guestSourceKey = null
        currentSource = null
        // A subtitle file belongs to the title it was picked for, not the next episode.
        activeSubtitle = null
        playbackJob?.cancel()
        mutableState.update {
            it.copy(
                playback = it.playback.copy(
                    title = title,
                    buffering = true,
                    error = null,
                    ended = false,
                    positionMs = 0,
                    durationMs = 0,
                    seriesId = item.id,
                    season = episode.season,
                    episode = episode.episode,
                ),
            )
        }
        playbackJob = viewModelScope.launch {
            try {
                player.stop()
                currentMedia = null
                val streams = repository.streams(item.type, episode.id)
                val next = streams.firstOrNull { it.infoHash != null } ?: streams.firstOrNull()
                    ?: error("No sources found for this episode.")
                currentSource = next
                val media = resolveSource(next, state.value.settings.engineMode)
                currentMedia = media
                if (room.session.value.local && room.session.value.role == RoomRole.HOST)
                    withContext(Dispatchers.IO) { streamProxy.setSource(media.url) }
                startPlayer(media.url, title, item.poster, 0L, true)
                broadcast()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                mutableState.update { it.copy(playback = it.playback.copy(buffering = false, error = friendlyError(e, "Could not start this episode."))) }
            }
        }
    }

    private inline fun <T> sourceLet(block: () -> T): T = block()

    override fun showSources() {
        val detail = state.value.detail ?: currentItem ?: return
        if (room.session.value.role == RoomRole.GUEST && room.session.value.phase == RoomPhase.LIVE) { requestMovie(detail); return }
        val id = if (detail.type == "series") state.value.selectedEpisode?.id else detail.id
        if (id.isNullOrBlank()) { message("Choose an episode first."); return }
        sourcesJob?.cancel()
        mutableState.update { it.copy(sourceSheet = true, loadingSources = true, sources = emptyList(), sourceError = null) }
        sourcesJob = viewModelScope.launch {
            try {
                val sources = repository.streams(detail.type, id)
                mutableState.update { it.copy(loadingSources = false, sources = sources, sourceError = if (sources.isEmpty()) "No sources found for this title. Try another episode or check again later." else null) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { mutableState.update { it.copy(loadingSources = false, sourceError = friendlyError(e, "Could not load sources.")) } }
        }
    }

    override fun dismissSources() { sourcesJob?.cancel(); mutableState.update { it.copy(sourceSheet = false, loadingSources = false) } }

    override fun play(source: StreamOption) {
        if (room.session.value.role == RoomRole.GUEST && room.session.value.phase == RoomPhase.LIVE) { message("Ask the host to change the film."); return }
        val item = state.value.detail ?: currentItem ?: return
        val episode = state.value.selectedEpisode
        // Pause the previous selection for everyone while the next torrent obtains metadata.
        if (currentMedia != null) { player.pause(); broadcast() }
        currentSource = source
        currentItem = item
        lastRemote = null
        guestSourceKey = null
        val title = if (item.type == "series" && episode != null) "${item.name} · S${episode.season} E${episode.episode}" else item.name
        watchedForThisPlayback = false
        lastProgressSavedAt = 0L
        mutableState.update { it.copy(sourceSheet = false, playback = PlaybackUi(visible = true, expanded = true, title = title, poster = item.poster, buffering = true, sourceLabel = source.name.replace('\n', ' '), seriesId = item.id.takeIf { item.type == "series" }, season = episode?.season ?: 0, episode = episode?.episode ?: 0)) }
        playbackJob?.cancel()
        playbackJob = viewModelScope.launch {
            try {
                player.stop()
                currentMedia = null
                val media = resolveSource(source, state.value.settings.engineMode)
                currentMedia = media
                if (room.session.value.local && room.session.value.role == RoomRole.HOST)
                    withContext(Dispatchers.IO) { streamProxy.setSource(media.url) }
                val resume = libraryStore.entryFor(item.id, episode)
                    ?.takeIf { it.fraction < 0.95f }
                    ?.positionMs
                    ?: 0L
                activeSubtitle = null
                startPlayer(media.url, title, item.poster, resume, true)
                broadcast()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                mutableState.update { it.copy(playback = it.playback.copy(buffering = false, error = friendlyError(e, "Could not start this source."))) }
            }
        }
    }

    private suspend fun resolveSource(source: StreamOption, mode: EngineMode): EngineMedia {
        val startedAt = SystemClock.elapsedRealtime()
        source.url?.takeIf { it.startsWith("http://") || it.startsWith("https://") }?.let {
            android.util.Log.i(PLAYBACK_TAG, "direct stream resolved in ${SystemClock.elapsedRealtime() - startedAt} ms")
            return EngineMedia(it, "", 0)
        }
        val hash = source.infoHash ?: error("This source cannot be played here. Choose another source.")
        val provider = getEngine(mode)
        // Re-picking another file from the torrent already running would throw away a warm
        // session and re-fetch metadata (tens of seconds). Only stop for a real switch.
        if (currentMedia?.infoHash != hash) provider.stop()
        val resolved = provider.prepare(EngineRequest(hash, source.fileIdx, source.behaviorHints?.get("filename")?.toString()?.trim('"'), source.sources))
        android.util.Log.i(
            PLAYBACK_TAG,
            "${mode.name.lowercase()} prepared in ${SystemClock.elapsedRealtime() - startedAt} ms",
        )
        return resolved
    }

    private companion object {
        const val PLAYBACK_TAG = "CinepairPlayback"

        /** Resume points are cheap; saving every few seconds keeps "Continue watching" honest. */
        const val PROGRESS_INTERVAL_MS = 8_000L

        /** This close to the end counts as finished rather than resumable. */
        const val FINISH_WINDOW_MS = 20_000L

        /**
         * Resume points reach the account at most once a minute during playback, and at once on
         * pause or close. Every eight seconds would be a datastore write per viewer per minute
         * with no benefit: the Stremio apps treat the offset as a hint.
         */
        const val REMOTE_PROGRESS_INTERVAL_MS = 60_000L
    }

    private fun getEngine(mode: EngineMode): TorrentEngine {
        val base = state.value.settings.stremioUrl
        if (engine == null || engineMode != mode || (mode == EngineMode.STREMIO && engineBase != base)) {
            engineStatusJob?.cancel()
            engine?.close()
            engine = if (mode == EngineMode.STREMIO) StremioEngine(app.client, base) else StandaloneEngine(app)
            engineMode = mode
            engineBase = base
            engineStatusJob = viewModelScope.launch { engine!!.status.collect { status -> mutableState.update { it.copy(engineStatus = status) } } }
        }
        return engine!!
    }

    private fun startPlayer(url: String, title: String, poster: String?, position: Long, playing: Boolean) {
        playerStartedAt = SystemClock.elapsedRealtime()
        rememberItem(currentItem)
        loadAddonSubtitles(currentItem, state.value.selectedEpisode)
        watchedForThisPlayback = false
        lastProgressSavedAt = 0L
        android.util.Log.i(PLAYBACK_TAG, "media item attached; waiting for first frame")
        attachMedia(url, title, poster, position, playing, activeSubtitle)
        runCatching { app.startService(Intent(app, PlaybackService::class.java)) }
        mutableState.update { it.copy(playback = it.playback.copy(visible = true, expanded = true, title = title, poster = poster, error = null, buffering = true)) }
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
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtworkUri(poster?.let(Uri::parse))
                    .build(),
            )
        if (subtitle != null) {
            builder.setSubtitleConfigurations(
                listOf(
                    PlayerItem.SubtitleConfiguration.Builder(Uri.parse(subtitle.url))
                        .setMimeType(AddonProtocol.subtitleMimeType(subtitle.url))
                        .setLanguage(subtitle.lang.take(12))
                        .setLabel(subtitle.lang)
                        .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                        .build(),
                ),
            )
        }
        player.setMediaItem(builder.build(), position)
        player.prepare()
        player.playWhenReady = playing
    }

    override fun closePlayer() {
        playbackJob?.cancel()
        subtitleJob?.cancel()
        saveProgressIfNeeded(force = true)
        player.stop()
        if (room.session.value.role == RoomRole.HOST) room.leave()
        if (room.session.value.role == RoomRole.GUEST) room.leave()
        streamProxy.close()
        viewModelScope.launch {
            engine?.stop()
            // Playback is over for the session: close the engine so its private download
            // folder is deleted now rather than lingering until the next app start.
            engine?.close()
            engine = null
            engineMode = null
            engineBase = null
        }
        currentMedia = null
        activeSubtitle = null
        lastRemote = null
        guestSourceKey = null
        mutableState.update {
            it.copy(
                playback = PlaybackUi(),
                roomSheet = false,
                addonSubtitles = emptyList(),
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
        saveProgressIfNeeded(force = true)
        player.stop()
        playerStartedAt = 0L
        viewModelScope.launch { engine?.stop() }
        streamProxy.close()
        currentMedia = null
        activeSubtitle = null
        lastRemote = null
        guestSourceKey = null
        mutableState.update {
            it.copy(
                playback = PlaybackUi(),
                sourceSheet = false,
                addonSubtitles = emptyList(),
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
        broadcast()
    }
    override fun seekTo(positionMs: Long) {
        if (isGuest()) { message("The host controls seeking."); return }
        player.seekTo(positionMs.coerceIn(0, player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE))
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

    override fun hostRoom() {
        if (room.session.value.phase in listOf(RoomPhase.LIVE, RoomPhase.CONNECTING, RoomPhase.RECONNECTING)) { showRoom(true); return }
        mutableState.update { it.copy(roomSheet = true) }
        viewModelScope.launch {
            try {
                val settings = state.value.settings
                // Reuse the code already on screen (and in the last shared link) when this phone
                // is reopening its own room.
                val reuse = roomStore.load()?.takeIf { it.role == RoomRole.HOST }?.code
                if (settings.localRooms) room.hostLocal(settings.name, preferredCode = reuse) else room.hostRelay(settings.name, settings.relayUrl, reuse)
                if (currentMedia != null) withContext(Dispatchers.IO) { streamProxy.setSource(currentMedia!!.url) }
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
                it.copy(tab = AppTab.PARTY, roomSheet = true, joinDraft = target.code, profilePrompt = false)
            }
            message(if (live.role == RoomRole.HOST) "You are hosting room ${target.code}." else "You are already in room ${target.code}.")
            return
        }
        lastJoinTarget = target
        playbackJob?.cancel()
        player.stop()
        playerStartedAt = 0L
        streamProxy.close()
        currentMedia = null
        currentSource = null
        lastRemote = null
        guestSourceKey = null
        mutableState.update { it.copy(tab = AppTab.PARTY, roomSheet = true, joinDraft = target.code, playback = PlaybackUi()) }
        room.join(target, state.value.settings.name, state.value.settings.relayUrl)
    }

    /**
     * A tap on https://cinepair.imlucky.me/j/CODE. With a name already set the join starts
     * immediately; otherwise the Together screen opens with the code prefilled and the
     * mandatory name step in front of it.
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
                joinDraft = target.code,
                profilePrompt = true,
            )
        }
    }

    override fun updateJoinDraft(value: String) {
        mutableState.update { it.copy(joinDraft = value.take(200)) }
    }

    override fun retryJoin() {
        val target = lastJoinTarget ?: return
        room.join(target, state.value.settings.name, state.value.settings.relayUrl)
        mutableState.update { it.copy(roomSheet = true) }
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
        val sharedUrl = if (session.local) session.hostAddress?.let { "http://$it:${LanStreamProxy.PORT}/stream" } else media.url.takeIf { !it.contains("127.0.0.1") && !it.contains("localhost") }
        room.broadcast(PlaybackSnapshot(media.infoHash, media.fileIndex, playback.title, playback.poster, player.isPlaying, player.currentPosition.coerceAtLeast(0) / 1000.0, System.currentTimeMillis(), streamUrl = sharedUrl))
        lastBroadcastAt = System.currentTimeMillis()
    }

    private fun applyRemote(snapshot: PlaybackSnapshot) {
        if (snapshot.end) {
            player.pause()
            mutableState.update { it.copy(message = "The host ended the room.", roomSheet = true) }
            return
        }
        if (snapshot.infoHash.isBlank() && snapshot.streamUrl.isNullOrBlank()) return
        val sourceKey = "${snapshot.infoHash}/${snapshot.fileIdx}/${snapshot.streamUrl.orEmpty()}"
        if (guestSourceKey != sourceKey || !state.value.playback.visible) {
            guestSourceKey = sourceKey
            playbackJob?.cancel()
            player.stop()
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
                    val media = if (direct != null) EngineMedia(direct, snapshot.infoHash, snapshot.fileIdx) else {
                        var mode = state.value.settings.engineMode
                        if (mode == EngineMode.STREMIO && !getEngine(mode).probe()) { mode = EngineMode.STANDALONE; message("Using the built-in engine for this room.") }
                        getEngine(mode).prepare(EngineRequest(snapshot.infoHash, snapshot.fileIdx))
                    }
                    currentMedia = media
                    val latest = lastRemote ?: snapshot
                    startPlayer(media.url, latest.title, latest.poster, targetPosition(latest), latest.playing)
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { mutableState.update { it.copy(playback = it.playback.copy(buffering = false, error = friendlyError(e, "Could not open the host's stream."))) } }
            }
        } else followClock(snapshot)
    }

    private fun targetPosition(snapshot: PlaybackSnapshot): Long {
        val elapsed = if (snapshot.playing) (System.currentTimeMillis() - snapshot.at).coerceAtLeast(0) / 1000.0 else 0.0
        return ((snapshot.position + elapsed) * 1000).toLong().coerceAtLeast(0)
    }

    private fun followClock(snapshot: PlaybackSnapshot) {
        if (snapshot.end || !state.value.playback.visible || player.mediaItemCount == 0) return
        val target = targetPosition(snapshot)
        // A moving clock must wait for an in-flight read/decoder startup. A paused
        // clock is fixed, so apply it once even while buffering (including host seeks).
        if ((player.playbackState == Player.STATE_READY || !snapshot.playing) &&
            abs(player.currentPosition - target) > 2_000) player.seekTo(target)
        if (player.playWhenReady != snapshot.playing) player.playWhenReady = snapshot.playing
    }

    override fun request(kind: String) {
        if (room.session.value.pendingRequest != null) { message("The host is still answering your last request."); return }
        room.request(kind)
        message(if (kind == "pause") "Asked the host to pause." else "Asked the host to play.")
    }
    override fun requestMovie(item: MediaItem) {
        if (room.session.value.pendingRequest != null) { message("The host is still answering your last request."); return }
        room.request("movie", MovieRequest(item.id, item.name, item.poster))
        message("Asked the host to play “${item.name}”.")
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
                val meta = repository.meta(item.type, item.id)
                val episode = meta.videos.filter { it.season > 0 }
                    .minWithOrNull(compareBy<Episode> { it.season }.thenBy { it.episode })
                val target: Episode? = episode
                val id = target?.id ?: meta.id
                val title = if (target != null) "${meta.name} · S${target.season} E${target.episode}" else meta.name
                currentItem = meta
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
                        ),
                    )
                }
                val streams = repository.streams(meta.type, id)
                val source = streams.firstOrNull { it.infoHash != null } ?: streams.firstOrNull()
                    ?: error("No sources found for that title right now.")
                currentSource = source
                val media = resolveSource(source, state.value.settings.engineMode)
                currentMedia = media
                if (room.session.value.local && room.session.value.role == RoomRole.HOST)
                    withContext(Dispatchers.IO) { streamProxy.setSource(media.url) }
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

    override fun toggleLibrary(item: MediaItem) {
        libraryStore.remember(item)
        val next = libraryStore.toggleLibrary(item)
        mutableState.update { it.copy(library = next) }
        message(if (next.any { it.id == item.id }) "Added to your library." else "Removed from your library.")
        val account = state.value.account ?: return
        val onShelf = next.any { it.id == item.id }
        pushToAccount { stremioSync.pushItem(account, item, inLibrary = onShelf) }
    }

    override fun toggleWatched(key: String, item: MediaItem?) {
        val watched = libraryStore.toggleWatched(key)
        mutableState.update { it.copy(watched = watched) }
        val account = state.value.account ?: return
        val target = item ?: libraryStore.knownItem(key.substringBefore('|')) ?: return
        libraryStore.remember(target)
        pushToAccount { stremioSync.pushItem(account, target) }
    }

    // ------------------------------------------------------------------ account

    override fun showAccount(show: Boolean) {
        mutableState.update { it.copy(accountSheet = show, accountError = null) }
    }

    override fun signIn(email: String, password: String) = authenticate {
        accountClient.login(email, password)
    }

    override fun signInWithToken(token: String) = authenticate {
        accountClient.loginWithToken(token)
    }

    override fun signOut() {
        val account = state.value.account ?: return
        mutableState.update { it.copy(accountBusy = true, accountError = null) }
        viewModelScope.launch {
            accountClient.logout(account)
            accountStore.clear()
            stremioSync.forget()
            mutableState.update {
                it.copy(
                    account = null,
                    accountBusy = false,
                    accountError = null,
                    accountSheet = false,
                    syncing = false,
                    lastSyncAt = 0,
                    syncMessage = null,
                )
            }
            message("Signed out of Stremio. The library stays on this phone.")
        }
    }

    override fun syncNow() = syncAccount(pushLocal = true)

    private fun authenticate(block: suspend () -> StremioAccount) {
        if (state.value.accountBusy) return
        if (!accountStore.secure) {
            mutableState.update {
                it.copy(accountError = "This phone can't store a sign-in securely, so Cinepair can't sign in here.")
            }
            return
        }
        viewModelScope.launch {
            mutableState.update { it.copy(accountBusy = true, accountError = null) }
            try {
                val account = block()
                accountStore.save(account)
                stremioSync.forget()
                mutableState.update {
                    it.copy(
                        account = account,
                        accountBusy = false,
                        accountError = null,
                        accountSheet = false,
                    )
                }
                message("Signed in to Stremio.")
                syncAccount(pushLocal = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutableState.update {
                    it.copy(accountBusy = false, accountError = accountMessage(e))
                }
            }
        }
    }

    /**
     * Pulls the Stremio library into the local mirror, then (on sign-in and on demand) uploads
     * whatever the mirror has that the account does not. The first upload is how marks made
     * before signing in become the account's.
     */
    private fun syncAccount(pushLocal: Boolean) {
        val account = state.value.account ?: return
        if (state.value.syncing) return
        viewModelScope.launch {
            mutableState.update { it.copy(syncing = true, accountError = null, syncMessage = null) }
            try {
                val result = stremioSync.pull(account)
                val pushed = if (pushLocal) {
                    stremioSync.pushAll(account) { id ->
                        libraryStore.knownItem(id) ?: libraryStore.library().firstOrNull { it.id == id }
                    }
                } else {
                    0
                }
                val addedAddons = syncAddons(account, pushLocal)
                mutableState.update {
                    it.copy(
                        library = result.library,
                        watched = result.watched,
                        continueWatching = result.progress
                            .filter { entry -> entry.fraction < 0.95f }
                            .sortedByDescending { entry -> entry.at }
                            .take(12),
                        syncing = false,
                        lastSyncAt = System.currentTimeMillis(),
                        syncMessage = when {
                            pushed > 0 -> "Uploaded $pushed titles."
                            addedAddons > 0 -> "Added $addedAddons addons from Stremio."
                            else -> null
                        },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutableState.update {
                    it.copy(syncing = false, accountError = accountMessage(e))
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
        if (state.value.account == null) return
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
        mutableState.update { it.copy(addonSheet = show, addonError = null, addonMessage = null) }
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
        viewModelScope.launch {
            delay(2_000)
            runCatching { withContext(Dispatchers.IO) { addonStore.refresh(transportUrl) } }
            loadAddons()
        }
    }

    private fun loadAddons() {
        viewModelScope.launch(Dispatchers.IO) {
            val installed = addonStore.addons()
            mutableState.update { it.copy(addons = installed) }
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
                val installed = addonStore.addons()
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

    /** A changed addon set changes catalogs, sources and the account's collection. */
    private fun addonsChanged() {
        refreshHome()
        state.value.account?.let { account ->
            viewModelScope.launch {
                try {
                    val descriptors = withContext(Dispatchers.IO) { addonStore.descriptors() }
                    accountClient.setAddons(account, descriptors)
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
            val added = withContext(Dispatchers.IO) { addonStore.mergeRemote(remote) }
            val descriptors = withContext(Dispatchers.IO) { addonStore.descriptors() }
            // Order is part of the collection: it decides which source is listed first, so the
            // comparison is ordered, not a set.
            val remoteOrder = remote.mapNotNull { descriptor -> addonUrlOf(descriptor) }
            val localOrder = descriptors.mapNotNull { descriptor -> addonUrlOf(descriptor) }
            if (descriptors.isNotEmpty() && (pushLocal || added > 0 || remoteOrder != localOrder)) {
                accountClient.setAddons(account, descriptors)
            }
            val installed = withContext(Dispatchers.IO) { addonStore.addons() }
            mutableState.update { it.copy(addons = installed) }
            if (added > 0) refreshHome()
            added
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
        else -> error.message?.takeIf { it.isNotBlank() }
            ?: "That addon couldn't be added. Check the link and your connection."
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
        mutableState.update { it.copy(addonSubtitles = emptyList(), selectedSubtitle = null) }
        subtitleJob = viewModelScope.launch {
            val tracks = try {
                repository.subtitles(item.type, id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            mutableState.update { it.copy(addonSubtitles = tracks) }
        }
    }

    override fun selectSubtitle(subtitle: SubtitleOption?) {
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
            it.copy(selectedSubtitle = subtitle?.id, playback = it.playback.copy(buffering = true))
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

    /**
     * Continue watching opens the exact spot: the item is bookmarked from its saved progress,
     * the first usable source is resolved, and the player starts at the stored position.
     */
    override fun openContinue(entry: ContinueItem) {
        val item = entry.item
        val episode = entry.episode
        currentItem = item
        rememberItem(item)
        currentSource = null
        currentMedia = null
        lastRemote = null
        guestSourceKey = null
        watchedForThisPlayback = false
        lastProgressSavedAt = 0L
        val title = if (episode != null) "${item.name} · S${episode.season} E${episode.episode}" else item.name
        mutableState.update {
            it.copy(
                tab = AppTab.DISCOVER,
                detail = null,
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
                ),
            )
        }
        playbackJob?.cancel()
        playbackJob = viewModelScope.launch {
            try {
                player.stop()
                val streams = repository.streams(item.type, episode?.id ?: item.id)
                val source = streams.firstOrNull { it.infoHash != null } ?: streams.firstOrNull()
                    ?: error("No sources found for this title right now.")
                currentSource = source
                val media = resolveSource(source, state.value.settings.engineMode)
                currentMedia = media
                if (room.session.value.local && room.session.value.role == RoomRole.HOST)
                    withContext(Dispatchers.IO) { streamProxy.setSource(media.url) }
                activeSubtitle = null
                startPlayer(media.url, title, item.poster, entry.positionMs, true)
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
        if (!playback.visible || playback.durationMs <= 0) return
        if (playback.positionMs >= playback.durationMs - FINISH_WINDOW_MS) {
            finishWatching()
            return
        }
        if (playback.ended) return
        val now = System.currentTimeMillis()
        if (!force && now - lastProgressSavedAt < PROGRESS_INTERVAL_MS) return
        lastProgressSavedAt = now
        val episode = episodeFor(playback, item)
        val saved = libraryStore.saveProgress(item, episode, playback.positionMs, playback.durationMs)
        val rail = saved
            .filter { entry: ContinueItem -> entry.fraction < 0.95f }
            .sortedByDescending { entry: ContinueItem -> entry.at }
            .take(12)
        mutableState.update { it.copy(continueWatching = rail) }
        rememberItem(item)
        val account = state.value.account
        if (account != null && (force || now - lastProgressPushAt >= REMOTE_PROGRESS_INTERVAL_MS)) {
            lastProgressPushAt = now
            libraryStore.entryFor(item.id, episode)?.let { entry ->
                pushToAccount { stremioSync.pushItem(account, item, progress = entry) }
            }
        }
    }

    /** Reaching the end marks the film or episode watched and drops its resume point. */
    private fun finishWatching() {
        if (watchedForThisPlayback) return
        val playback = state.value.playback
        val item = currentItem ?: return
        if (playback.durationMs <= 0) return
        watchedForThisPlayback = true
        val episode = episodeFor(playback, item)
        val key = progressKey(item.id, episode)
        val watched = libraryStore.markWatched(key)
        libraryStore.removeProgress(key)
        mutableState.update { it.copy(watched = watched, continueWatching = libraryStore.continueWatching()) }
        val account = state.value.account ?: return
        libraryStore.remember(item)
        pushToAccount {
            stremioSync.pushItem(account, item, clearProgress = true)
        }
    }

    private fun episodeFor(playback: PlaybackUi, item: MediaItem): Episode? {
        if (item.type != "series") return null
        return item.videos.firstOrNull { it.season == playback.season && it.episode == playback.episode }
            ?: state.value.selectedEpisode
    }

    // ------------------------------------------------------------------ storage

    override fun refreshStorage() {
        viewModelScope.launch {
            val buckets = withContext(Dispatchers.IO) { storageAudit.scan() }
            mutableState.update { it.copy(storage = buckets, storageTotal = buckets.sumOf { bucket -> bucket.bytes }) }
        }
    }

    override fun clearStorage(bucketId: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { storageAudit.clear(bucketId) }
            refreshStorage()
            message("Cleared.")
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
            EnginePreset.BUILT_IN -> settings.copy(engineMode = EngineMode.STANDALONE, engineCustom = false)
            EnginePreset.CUSTOM -> settings.copy(
                engineMode = EngineMode.STREMIO,
                // The remembered address is the whole point of the preset; a first use starts
                // from the loopback default so the field is editable rather than empty.
                stremioUrl = settings.customStremioUrl.ifBlank { AppSettings.DEFAULT_STREMIO_URL },
                engineCustom = true,
            )
        }
        updateSettings(next)
    }

    override fun updateSettings(settings: AppSettings) {
        val previous = state.value.settings
        val engineChanged = settings.engineMode != previous.engineMode || settings.stremioUrl != previous.stremioUrl
        // A failed session is a dead end; let the user switch engines from Settings to recover.
        if (engineChanged && state.value.playback.visible && state.value.playback.error == null) {
            message("Close playback before changing the streaming engine."); return
        }
        try {
            val saved = settingsStore.save(settings)
            mutableState.update { current ->
                current.copy(
                    settings = saved,
                    engineAvailable = if (engineChanged) null else current.engineAvailable,
                    engineTestMessage = if (engineChanged) null else current.engineTestMessage,
                )
            }
            if (engineChanged && state.value.playback.visible) {
                // The player is showing a failure; restart it on the new engine right away.
                retryPlayback()
            }
            if (engineChanged) probeEngine()
        }
        catch (e: Exception) { message(e.message ?: "Check your settings.") }
    }

    override fun probeEngine() {
        if (state.value.engineChecking) return
        viewModelScope.launch {
            val settings = state.value.settings
            mutableState.update { it.copy(engineChecking = true, engineAvailable = null, engineTestMessage = null) }
            var provider: TorrentEngine? = null
            try {
                provider = withContext(Dispatchers.IO) {
                    if (settings.engineMode == EngineMode.STREMIO) StremioEngine(app.client, settings.stremioUrl)
                    else StandaloneEngine(app)
                }
                val available = withContext(Dispatchers.IO) { provider.probe() }
                val explanation = when {
                    available && settings.engineMode == EngineMode.STREMIO ->
                        "Working: Stremio answered at ${settings.stremioUrl}."
                    available -> "Working: the built-in engine is ready on this phone."
                    settings.engineMode == EngineMode.STREMIO ->
                        "No answer from ${settings.stremioUrl}. Open Stremio on this phone and keep it running, or choose the built-in engine."
                    else -> "The built-in engine could not start on this phone. Try this phone's Stremio app instead."
                }
                mutableState.update { it.copy(engineChecking = false, engineAvailable = available, engineTestMessage = explanation) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mutableState.update {
                    it.copy(
                        engineChecking = false,
                        engineAvailable = false,
                        engineTestMessage = "The test could not finish. Check the address and try again.",
                    )
                }
            } finally {
                withContext(kotlinx.coroutines.NonCancellable) { runCatching { provider?.close() } }
            }
        }
    }

    override fun useBuiltInEngine() {
        val settings = state.value.settings.copy(engineMode = EngineMode.STANDALONE)
        try {
            val saved = settingsStore.save(settings)
            mutableState.update { it.copy(settings = saved, engineAvailable = null) }
        } catch (e: Exception) {
            message(e.message ?: "Could not switch the engine.")
            return
        }
        val source = currentSource
        if (source != null) play(source) else probeEngine()
    }

    override fun openStremio() {
        val intent = listOf("com.stremio.one", "com.stremio.two").firstNotNullOfOrNull { app.packageManager.getLaunchIntentForPackage(it) }
        if (intent != null) app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        else runCatching { app.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.stremio.com/downloads")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    override fun selectTrack(id: String) {
        val parts = id.split(':')
        val builder = player.trackSelectionParameters.buildUpon()
        if (id == "text:off") builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        else if (parts.size == 3) {
            val type = parts[0].toIntOrNull() ?: return
            val group = player.currentTracks.groups.getOrNull(parts[1].toIntOrNull() ?: return) ?: return
            val index = parts[2].toIntOrNull() ?: return
            builder.setTrackTypeDisabled(type, false).setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
        }
        player.trackSelectionParameters = builder.build()
    }

    private fun refreshTracks(tracks: Tracks) {
        fun options(type: Int) = tracks.groups.flatMapIndexed { groupIndex, group ->
            if (group.type != type) emptyList() else (0 until group.length).filter { group.isTrackSupported(it) }.map { trackIndex ->
                val format = group.getTrackFormat(trackIndex)
                val language = format.language?.takeIf { it != "und" }?.let { java.util.Locale.forLanguageTag(it).displayLanguage }
                PlayerTrack("$type:$groupIndex:$trackIndex", format.label ?: language ?: if (type == C.TRACK_TYPE_AUDIO) "Audio ${trackIndex + 1}" else "Subtitles ${trackIndex + 1}", group.isTrackSelected(trackIndex))
            }
        }
        val text = options(C.TRACK_TYPE_TEXT)
        mutableState.update { it.copy(audioTracks = options(C.TRACK_TYPE_AUDIO), subtitleTracks = listOf(PlayerTrack("text:off", "Off", text.none { track -> track.selected })) + text) }
    }

    private fun message(message: String) { mutableState.update { it.copy(message = message) } }
    override fun clearMessage() { mutableState.update { it.copy(message = null) } }
    override fun checkForUpdates() = updater.check()
    override fun downloadUpdate() = updater.download()
    override fun installUpdate() = updater.install()
    override fun dismissUpdate() = updater.dismiss()
    fun onResume() {
        updater.onResume()
        probeEngine()
        resumeRoomIfNeeded()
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
        val stored = roomStore.load() ?: return
        val settings = state.value.settings
        val name = settings.name.ifBlank { stored.name }
        mutableState.update { it.copy(tab = AppTab.PARTY) }
        if (stored.role == RoomRole.HOST) {
            if (stored.local) {
                viewModelScope.launch { room.hostLocal(name, stored.port, stored.code) }
            } else {
                // The relay keeps a dropped room for a grace window; reclaim the code so every
                // link already shared still works.
                room.hostRelay(name, settings.relayUrl, stored.code)
            }
        } else {
            room.join(JoinTarget(stored.code, stored.hostAddress, stored.port), name, settings.relayUrl)
        }
        message("Restoring room ${stored.code}.")
    }

    private fun persistRoom(session: RoomSession) {
        // The initial IDLE emission arrives before the first resume; do not mistake it for
        // the user closing the room and wipe the session that is about to be restored.
        if (session.phase == RoomPhase.IDLE && !resumeChecked) return
        when (session.phase) {
            RoomPhase.LIVE -> {
                roomStore.save(session, state.value.settings.name)
                if (session.role == RoomRole.HOST && session.local) RoomService.start(app) else RoomService.stop(app)
            }
            RoomPhase.CONNECTING, RoomPhase.RECONNECTING -> {
                if (session.role == RoomRole.HOST && session.local) RoomService.start(app)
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
        player.removeListener(playerListener)
        player.removeAnalyticsListener(analyticsListener)
        player.stop()
        room.close()
        streamProxy.close()
        engineStatusJob?.cancel()
        engine?.close()
        updater.close()
        RoomService.stop(app)
        app.stopService(Intent(app, PlaybackService::class.java))
        super.onCleared()
    }
}
