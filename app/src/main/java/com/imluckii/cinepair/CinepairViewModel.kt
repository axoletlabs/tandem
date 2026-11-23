package com.imluckii.cinepair

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem as VideoItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import com.imluckii.cinepair.data.AddonRepository
import com.imluckii.cinepair.data.CatalogRail
import com.imluckii.cinepair.data.Episode
import com.imluckii.cinepair.data.MediaItem
import com.imluckii.cinepair.data.SettingsStore
import com.imluckii.cinepair.data.StreamOption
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
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class CinepairViewModel(application: Application) : AndroidViewModel(application), CinepairModel {
    private val app = application as CinepairApplication
    private val settingsStore = SettingsStore(app)
    private val mutableState = MutableStateFlow(UiState(settings = settingsStore.load()))
    override val state = mutableState.asStateFlow()
    override val player: ExoPlayer = app.player
    private val repository = AddonRepository(app, app.client)
    private val room = WatchRoom(app.client, viewModelScope)
    private val roomStore = RoomPersistence(app)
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
    private var playbackJob: Job? = null
    private var currentMedia: EngineMedia? = null
    private var currentSource: StreamOption? = null
    private var currentItem: MediaItem? = null
    private var lastRemote: PlaybackSnapshot? = null
    private var guestSourceKey: String? = null
    private var lastResultRid: String? = null
    private var lastBroadcastAt = 0L
    private var lastJoinTarget: JoinTarget? = null
    private var resumeChecked = false
    private var playerStartedAt = 0L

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
                if (session.role == RoomRole.HOST && session.requests.size > previous.requests.size) {
                    message("A guest sent a request. Open the room to respond.")
                }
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
            }
        }
        viewModelScope.launch {
            while (isActive) {
                delay(500)
                refreshPlayback()
                if (System.currentTimeMillis() - lastBroadcastAt >= 2_000) broadcast()
                if (room.session.value.role == RoomRole.GUEST && room.session.value.phase == RoomPhase.LIVE && playbackJob?.isActive != true) lastRemote?.let(::followClock)
            }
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
        detailJob?.cancel()
        sourcesJob?.cancel()
        mutableState.update { it.copy(detail = item, loadingDetail = true, detailError = null, selectedEpisode = null, sourceSheet = false, sources = emptyList(), sourceError = null) }
        detailJob = viewModelScope.launch {
            try {
                val meta = repository.meta(item.type, item.id)
                val first = meta.videos.filter { it.season > 0 }.minWithOrNull(compareBy<Episode> { it.season }.thenBy { it.episode })
                mutableState.update { it.copy(detail = meta, loadingDetail = false, selectedSeason = first?.season ?: 1, selectedEpisode = first) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { mutableState.update { it.copy(loadingDetail = false, detailError = friendlyError(e, "Could not load details.")) } }
        }
    }

    override fun closeDetail() { detailJob?.cancel(); sourcesJob?.cancel(); mutableState.update { it.copy(detail = null, sourceSheet = false, loadingDetail = false) } }
    override fun selectSeason(season: Int) { mutableState.update { state -> state.copy(selectedSeason = season, selectedEpisode = state.detail?.videos?.filter { it.season == season }?.minByOrNull { it.episode }) } }
    override fun selectEpisode(episode: Episode) { mutableState.update { it.copy(selectedEpisode = episode, selectedSeason = episode.season) }; showSources() }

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
        mutableState.update { it.copy(sourceSheet = false, playback = PlaybackUi(visible = true, expanded = true, title = title, poster = item.poster, buffering = true, sourceLabel = source.name.replace('\n', ' '))) }
        playbackJob?.cancel()
        playbackJob = viewModelScope.launch {
            try {
                player.stop()
                currentMedia = null
                val media = resolveSource(source, state.value.settings.engineMode)
                currentMedia = media
                if (room.session.value.local && room.session.value.role == RoomRole.HOST)
                    withContext(Dispatchers.IO) { streamProxy.setSource(media.url) }
                startPlayer(media.url, title, item.poster, 0L, true)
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
        android.util.Log.i(PLAYBACK_TAG, "media item attached; waiting for first frame")
        player.setMediaItem(VideoItem.Builder().setUri(url).setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtworkUri(poster?.let(Uri::parse)).build()).build(), position)
        player.prepare()
        player.playWhenReady = playing
        runCatching { app.startService(Intent(app, PlaybackService::class.java)) }
        mutableState.update { it.copy(playback = it.playback.copy(visible = true, expanded = true, title = title, poster = poster, error = null, buffering = true)) }
    }

    override fun closePlayer() {
        playbackJob?.cancel()
        player.stop()
        if (room.session.value.role == RoomRole.HOST) room.leave()
        if (room.session.value.role == RoomRole.GUEST) room.leave()
        streamProxy.close()
        viewModelScope.launch { engine?.stop() }
        currentMedia = null
        lastRemote = null
        guestSourceKey = null
        mutableState.update { it.copy(playback = PlaybackUi(), roomSheet = false) }
        app.stopService(Intent(app, PlaybackService::class.java))
    }

    /**
     * Leave the player without ending the room. The mini-player is gone, so staying on the
     * detail page with a hidden, still-downloading engine would be a trap: stop the stream and
     * hand the screen back, while the room roster and connection stay up.
     */
    override fun minimizePlayer() {
        playbackJob?.cancel()
        player.stop()
        playerStartedAt = 0L
        viewModelScope.launch { engine?.stop() }
        streamProxy.close()
        currentMedia = null
        lastRemote = null
        guestSourceKey = null
        mutableState.update { it.copy(playback = PlaybackUi(), sourceSheet = false) }
        app.stopService(Intent(app, PlaybackService::class.java))
    }
    override fun expandPlayer() { mutableState.update { it.copy(playback = it.playback.copy(visible = true, expanded = true), detail = null) } }

    override fun togglePlayback() {
        if (isGuest()) { request(if (lastRemote?.playing == true) "pause" else "play"); return }
        // An ended player ignores play(); restart from the beginning instead of a dead tap.
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
        if (player.playWhenReady && player.playbackState != Player.STATE_ENDED) player.pause() else player.play()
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
                if (settings.localRooms) room.hostLocal(settings.name) else room.hostRelay(settings.name, settings.relayUrl)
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

    override fun request(kind: String) { room.request(kind); message("Request sent to the host.") }
    override fun requestMovie(item: MediaItem) { room.request("movie", MovieRequest(item.id, item.name, item.poster)); message("Film request sent to the host.") }
    override fun kick(id: String) = room.kick(id)
    override fun resolve(id: String, accepted: Boolean) {
        val pending = room.session.value.requests.find { it.id == id } ?: return
        room.resolve(id, accepted)
        if (!accepted) return
        when (pending.kind) {
            "pause" -> player.pause()
            "play" -> player.play()
            "movie" -> pending.payload?.let { minimizePlayer(); showRoom(false); openMedia(MediaItem(it.imdbId, it.title, poster = it.poster)) }
        }
        broadcast()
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
            mutableState.update { it.copy(engineChecking = true, engineAvailable = null) }
            var provider: TorrentEngine? = null
            try {
                provider = withContext(Dispatchers.IO) {
                    if (settings.engineMode == EngineMode.STREMIO) StremioEngine(app.client, settings.stremioUrl)
                    else StandaloneEngine(app)
                }
                val available = withContext(Dispatchers.IO) { provider.probe() }
                mutableState.update { it.copy(engineChecking = false, engineAvailable = available) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mutableState.update { it.copy(engineChecking = false, engineAvailable = false) }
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
                room.hostRelay(name, settings.relayUrl)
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
