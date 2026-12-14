@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.axolet.tandem.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.axolet.tandem.BuildConfig
import com.axolet.tandem.LocalInPictureInPicture
import com.axolet.tandem.data.SubtitleOption
import com.axolet.tandem.engine.EngineMode
import com.axolet.tandem.engine.EnginePhase
import com.axolet.tandem.engine.EngineStatus
import com.axolet.tandem.sync.RoomPhase
import com.axolet.tandem.sync.RoomRole
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** The two round seek steps, ten seconds each like the players people already know. */
private const val SEEK_STEP_MS = 10_000L

/** One shared target size for the transport, so every control centres on the same line. */
private val PlayTargetSize = 72.dp
private val TransportPillHeight = 36.dp

/** How the video surface fills the window; cycles like a mainstream player. */
enum class PlayerFit(val label: String, val mode: Int, val extraScale: Float = 1f) {
    /** Crops the sides to fill the screen; no bars. The default for a full-bleed player. */
    FILL("Fill", AspectRatioFrameLayout.RESIZE_MODE_ZOOM),
    /** Whole frame, bars where the aspect differs. */
    FIT("Fit", AspectRatioFrameLayout.RESIZE_MODE_FIT),
    /** Fills the frame and distorts to the screen aspect. */
    STRETCH("Stretch", AspectRatioFrameLayout.RESIZE_MODE_FILL),
    /** Crops further into the frame. */
    ZOOM("Zoom", AspectRatioFrameLayout.RESIZE_MODE_ZOOM, extraScale = 1.18f);

    fun next(): PlayerFit = entries[(ordinal + 1) % entries.size]
}

/** The player sheets that sit over the film, opened from the transport bar. */
internal enum class PlayerSheet { SUBTITLES, AUDIO }

/** Set while the TV key map is being brought up on an emulator; quiet in normal builds. */
private val tvLog = BuildConfig.DEBUG
private const val TV_LOG_TAG = "TandemTv"

/**
 * Media3 video surface with hand-drawn Cupertino controls. The activity owns player setup and
 * lifecycle; this composable only binds [TandemModel.player] to the view and overlays
 * chrome. Controls auto-hide while playing, and everything but the video hides in PiP.
 */
@Composable
internal fun PlayerScreen(
    model: TandemModel,
    state: UiState,
    sheet: PlayerSheet?,
    onSheet: (PlayerSheet?) -> Unit,
) {
    val playback = state.playback
    // The clock is a small separate flow: only this screen redraws while a film plays.
    val progress by model.progress.collectAsState()
    val positionMs = progress.positionMs
    val bufferedMs = progress.bufferedMs
    val durationMs = progress.durationMs.takeIf { it > 0 } ?: playback.durationMs
    val inPip = LocalInPictureInPicture.current
    val sheetOpen = sheet != null || state.sourceSheet || state.roomSheet || state.updateSheet
    val layout = LocalTandemLayout.current
    val tv = layout.tv
    val context = LocalContext.current
    val sidePanelOpen = !inPip && sheetOpen && layout.sheetPlacement(modal = false) == SheetPlacement.Trailing
    val cues by model.cues.collectAsState()
    val isGuest = state.room.role == RoomRole.GUEST && state.room.phase in listOf(RoomPhase.LIVE, RoomPhase.RECONNECTING)
    var controlsVisible by rememberSaveable { mutableStateOf(true) }
    val density = LocalDensity.current
    val defaultFit = if (layout.width < layout.height) PlayerFit.FIT else PlayerFit.FILL
    var fitOverride by rememberSaveable { mutableStateOf<PlayerFit?>(null) }
    val fit = fitOverride ?: defaultFit
    var timelineHeight by remember { mutableStateOf(88.dp) }

    val surfaceFocus = remember { FocusRequester() }
    val playFocus = remember { FocusRequester() }
    val requestTvFocus = rememberTvFocusRequester()
    var interactionTick by remember { mutableIntStateOf(0) }
    var seekPuffDelta by remember { mutableStateOf<Long?>(null) }
    var seekPuffTarget by remember { mutableLongStateOf(0L) }
    var seekPuffTick by remember { mutableIntStateOf(0) }
    var volumeHud by remember { mutableStateOf<TvVolumeState?>(null) }
    var volumeHudTick by remember { mutableIntStateOf(0) }
    var lastKeyBackAt by remember { mutableLongStateOf(0L) }

    fun tvBack() {
        if (tvLog) android.util.Log.d(TV_LOG_TAG, "tvBack: controlsVisible=$controlsVisible error=${playback.error} noSources=${playback.noSources}")
        if (controlsVisible && playback.error == null && !playback.noSources) {
            controlsVisible = false
        } else {
            model.minimizePlayer()
        }
    }

    LaunchedEffect(seekPuffTick) {
        if (seekPuffTick == 0) return@LaunchedEffect
        delay(1300)
        seekPuffDelta = null
    }
    LaunchedEffect(volumeHudTick) {
        if (volumeHudTick == 0) return@LaunchedEffect
        delay(1600)
        volumeHud = null
    }
    LaunchedEffect(tv, controlsVisible, sheetOpen, playback.error, playback.noSources, inPip) {
        if (!tv || inPip || sheetOpen) return@LaunchedEffect
        if (controlsVisible && playback.error == null && !playback.noSources) {
            if (!requestTvFocus(playFocus)) surfaceFocus.safeRequestFocus()
        } else if (!controlsVisible) {
            // The controls leave composition: hold focus on the invisible key surface so the
            // remote keeps working with a clean picture.
            surfaceFocus.safeRequestFocus()
        }
    }
    BackHandler(enabled = tv && !inPip && !sheetOpen) {
        // A remote's Back reaches the key handler below first. With predictive back enabled the
        // framework also runs this dispatcher for the same key press; never act on it twice.
        val sinceKey = android.os.SystemClock.uptimeMillis() - lastKeyBackAt
        if (tvLog) android.util.Log.d(TV_LOG_TAG, "BackHandler: sinceKey=$sinceKey controlsVisible=$controlsVisible")
        if (sinceKey > 500) tvBack()
    }
    // If anything ever leaves this screen with nothing focused, the shell's safety net brings the
    // ring straight back here instead of to a screen that is not on the TV.
    val tvFocusFallback = LocalTvFocusFallback.current
    DisposableEffect(tvFocusFallback) {
        val fallback = tvFocusFallback
        if (tv && fallback != null) {
            fallback.value = { playFocus.safeRequestFocus() || surfaceFocus.safeRequestFocus() }
        }
        onDispose { fallback?.value = null }
    }

    val performSeekBy: (Long) -> Unit = { deltaMs ->
        val maxDuration = if (durationMs > 0) durationMs else Long.MAX_VALUE
        val target = (positionMs + deltaMs).coerceIn(0L, maxDuration)
        model.seekTo(target)
        seekPuffDelta = deltaMs
        seekPuffTarget = target
        seekPuffTick++
    }

    val tvKeyModifier = if (tv && !inPip) {
        Modifier
            .focusRequester(surfaceFocus)
            .onPreviewKeyEvent { keyEvent ->
                val code = keyEvent.nativeKeyEvent.keyCode
                val back = code == android.view.KeyEvent.KEYCODE_BACK || code == android.view.KeyEvent.KEYCODE_ESCAPE
                if (tvLog) android.util.Log.d(TV_LOG_TAG, "key ${keyEvent.type} code=$code controlsVisible=$controlsVisible sheetOpen=$sheetOpen")
                if (keyEvent.type == KeyEventType.KeyUp) {
                    // Swallow the release of a Back the down stroke already answered.
                    return@onPreviewKeyEvent back && controlsVisible.not() && lastKeyBackAt != 0L &&
                        android.os.SystemClock.uptimeMillis() - lastKeyBackAt < 500
                }
                if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                if (controlsVisible) interactionTick++
                when (val action = resolveTvPlayerKey(code, controlsVisible, sheetOpen, playback.error != null || playback.noSources)) {
                    TvPlayerAction.PassThrough -> false
                    is TvPlayerAction.SeekBy -> {
                        performSeekBy(action.deltaMs)
                        true
                    }
                    is TvPlayerAction.Volume -> {
                        volumeHud = adjustTvVolume(context, action.direction)
                        volumeHudTick++
                        true
                    }
                    is TvPlayerAction.TogglePlayPause -> {
                        model.togglePlayback()
                        if (action.revealScrim) {
                            controlsVisible = true
                            interactionTick++
                        }
                        true
                    }
                    is TvPlayerAction.SetPlaying -> {
                        if (action.play != playback.playing) model.togglePlayback()
                        controlsVisible = true
                        interactionTick++
                        true
                    }
                    TvPlayerAction.ShowScrim -> {
                        controlsVisible = true
                        interactionTick++
                        true
                    }
                    TvPlayerAction.HideScrim -> {
                        lastKeyBackAt = android.os.SystemClock.uptimeMillis()
                        controlsVisible = false
                        true
                    }
                    TvPlayerAction.OpenSubtitles -> {
                        model.refreshTracks()
                        onSheet(PlayerSheet.SUBTITLES)
                        true
                    }
                    TvPlayerAction.ExitPlayer -> {
                        lastKeyBackAt = android.os.SystemClock.uptimeMillis()
                        model.minimizePlayer()
                        true
                    }
                }
            }
            .focusable()
    } else {
        Modifier
    }

    Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black).clipToBounds().then(tvKeyModifier)) {
        AndroidView(
            factory = { context ->
                PlayerView(context).apply {
                    setBackgroundColor(android.graphics.Color.BLACK)
                    useController = false
                    resizeMode = fit.mode
                    subtitleView?.visibility = android.view.View.GONE
                    player = model.player
                }
            },
            update = { view ->
                if (view.player !== model.player) view.player = model.player
                if (view.resizeMode != fit.mode) view.resizeMode = fit.mode
                if (view.subtitleView?.visibility != android.view.View.GONE) {
                    view.subtitleView?.visibility = android.view.View.GONE
                }
            },
            onRelease = { view -> view.player = null },
            // Full-bleed: the surface covers the window, bars only appear in Fit mode.
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = fit.extraScale
                    scaleY = fit.extraScale
                },
        )

        // Subtitles render outside the video zoom transform so Zoom fit never clips dialogue.
        BoxWithConstraints(Modifier.fillMaxSize().safeHorizontalPadding()) {
            SubtitleOverlay(
                cues = cues,
                style = state.settings.subtitles,
                bottomControlsInset = if (controlsVisible && !inPip && playback.error == null && !sheetOpen) timelineHeight else 0.dp,
                endControlsInset = if (sidePanelOpen) trailingSheetWidth(maxWidth, modal = false) + TrailingSheetMargin else 0.dp,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Buffering indicator stays visible in PiP: it is playback state, not chrome.
        if (inPip && playback.buffering && playback.error == null) {
            Spinner(size = 26.dp, color = Wp.Label, modifier = Modifier.align(Alignment.Center))
        }

        if (!inPip) {
            LaunchedEffect(controlsVisible, playback.playing, playback.error, sheetOpen, interactionTick, tv) {
                if (controlsVisible && playback.playing && playback.error == null && !sheetOpen) {
                    delay(if (tv) TV_SCRIM_TIMEOUT_MS else 3500L)
                    controlsVisible = false
                }
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures { controlsVisible = !controlsVisible }
                    },
            )
            AnimatedVisibility(
                visible = (controlsVisible || playback.error != null) && !sidePanelOpen,
                enter = fadeIn(tween(if (tv) 120 else 180)),
                exit = fadeOut(tween(if (tv) 140 else 220)),
            ) {
                Controls(
                    model = model,
                    state = state,
                    fit = fit,
                    isGuest = isGuest,
                    playFocus = playFocus,
                    onCycleFit = { fitOverride = fit.next() },
                    onTimelineHeight = { timelineHeight = with(density) { it.toDp() } },
                    onOpenSheet = { model.refreshTracks(); onSheet(it) },
                    onOpenRoom = { model.showRoom(true) },
                )
            }
            if (tv) {
                TvSeekPuff(
                    deltaMs = seekPuffDelta,
                    targetPositionMs = seekPuffTarget,
                    modifier = Modifier.align(Alignment.Center),
                )
                TvVolumeHud(
                    volume = volumeHud,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 27.dp, end = 48.dp),
                )
                if (!controlsVisible && playback.error == null) {
                    val engine = if (!playback.buffering && state.engineStatus.phase == EnginePhase.BUFFERING) {
                        state.engineStatus.copy(phase = EnginePhase.READY)
                    } else {
                        state.engineStatus
                    }
                    TvBufferingBadge(
                        status = engineStatusLine(engine, playback.buffering),
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = 48.dp, bottom = 27.dp),
                    )
                }
            }
        }
        if (sheet != null && !inPip) {
            when (sheet) {
                PlayerSheet.SUBTITLES -> SubtitleTrackSheet(model, state, onDismiss = { onSheet(null) })
                PlayerSheet.AUDIO -> AudioTrackSheet(model, state, onDismiss = { onSheet(null) })
            }
        }
    }
}

@Composable
private fun Controls(
    model: TandemModel,
    state: UiState,
    fit: PlayerFit,
    isGuest: Boolean,
    playFocus: FocusRequester,
    onCycleFit: () -> Unit,
    onTimelineHeight: (Int) -> Unit,
    onOpenSheet: (PlayerSheet) -> Unit,
    onOpenRoom: () -> Unit,
) {
    val playback = state.playback
    val progress by model.progress.collectAsState()
    val positionMs = progress.positionMs
    val bufferedMs = progress.bufferedMs
    val durationMs = progress.durationMs.takeIf { it > 0 } ?: playback.durationMs
    val hasError = playback.error != null

    Column(Modifier.fillMaxSize().safeHorizontalPadding()) {
        val engine = if (!playback.buffering && state.engineStatus.phase == EnginePhase.BUFFERING) state.engineStatus.copy(phase = EnginePhase.READY) else state.engineStatus
        TopBar(
            model = model,
            playback = playback,
            engine = engine,
            isGuest = isGuest,
            onOpenRoom = onOpenRoom,
            error = hasError,
        )
        if (playback.noSources) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .padding(horizontal = WpMetrics.ScreenMargin)
                        .widthIn(max = 360.dp)
                        .fillMaxWidth()
                        .clip(WpGroupShape)
                        .background(Wp.Raised)
                        .padding(vertical = 8.dp),
                ) {
                    SourcesUnavailable(
                        heading = "No sources found",
                        message = noSourcesMessage(playback.episode > 0),
                        action = "Check sources",
                        onAction = model::showSources,
                    )
                }
            }
        } else if (hasError) {
            ErrorPanel(
                message = playback.error ?: "Playback failed.",
                engineName = state.settings.engineMode,
                showSourceAction = !isGuest,
                onRetry = model::retryPlayback,
                onChangeSource = model::showSources,
                onUseBuiltIn = model::useBuiltInEngine,
                // A weighted child in a Column only takes the remaining height; without this the
                // card hugs its text and sits against the left edge in landscape.
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        } else {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val showEpisodes = playback.seriesId != null && !isGuest
                val playInteraction = remember { MutableInteractionSource() }
                val playPressed by playInteraction.collectIsPressedAsState()
                val haptics = rememberHaptics()
                // One line, symmetric: the play button stays dead centre whether or not this
                // title has episodes on either side of it.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    EpisodeStep(
                        forward = false,
                        visible = showEpisodes,
                        enabled = playback.hasPrevious,
                        onClick = model::previousEpisode,
                    )
                    SeekStepButton(back = true) {
                        model.seekTo((positionMs - SEEK_STEP_MS).coerceAtLeast(0))
                    }
                    Box(
                        Modifier
                            .pressScale(playPressed, minScale = 0.92f)
                            .size(PlayTargetSize)
                            .focusRequester(playFocus)
                            .tvFocus(shape = CircleShape, scale = 1.1f, focusedBackground = Wp.Raised)
                            .clip(CircleShape)
                            .testTag("tv-player-play")
                            .clickable(interactionSource = playInteraction, indication = null) {
                                haptics.tap()
                                model.togglePlayback()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        // A spinner behind the play glyph is invisible; swap the glyph instead.
                        if (playback.buffering) {
                            Spinner(size = 40.dp, color = Wp.Label)
                        } else {
                            Icon(
                                if (playback.playing) WpIcons.Pause else WpIcons.Play,
                                contentDescription = if (playback.playing) "Pause" else "Play",
                                tint = Wp.Label,
                                modifier = Modifier.size(40.dp),
                            )
                        }
                    }
                    SeekStepButton(back = false) {
                        if (durationMs > 0) {
                            model.seekTo((positionMs + SEEK_STEP_MS).coerceAtMost(durationMs))
                        }
                    }
                    EpisodeStep(
                        forward = true,
                        visible = showEpisodes,
                        enabled = playback.hasNext,
                        onClick = model::nextEpisode,
                    )
                }
            }
            val subtitlesOn = state.selectedSubtitle != null ||
                state.subtitleTracks.any { it.selected && it.id != "text:off" }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Timeline(
                    model = model,
                    positionMs = positionMs,
                    bufferedMs = bufferedMs,
                    durationMs = durationMs,
                    fit = fit,
                    subtitlesOn = subtitlesOn,
                    audioTracks = state.audioTracks,
                    onCycleFit = onCycleFit,
                    onOpenSubtitles = { onOpenSheet(PlayerSheet.SUBTITLES) },
                    onOpenAudio = { onOpenSheet(PlayerSheet.AUDIO) },
                    modifier = Modifier.widthIn(max = if (LocalTandemLayout.current.tv) 960.dp else 760.dp)
                        .onSizeChanged { onTimelineHeight(it.height) },
                )
            }
        }
    }
}

@Composable
private fun TopBar(
    model: TandemModel,
    playback: PlaybackUi,
    engine: EngineStatus,
    isGuest: Boolean,
    onOpenRoom: () -> Unit,
    error: Boolean,
) {
    val layout = LocalTandemLayout.current
    val tv = layout.tv
    // Chrome floats over the video: a soft top scrim instead of an opaque bar that would both
    // push the picture down and reintroduce the letterbox the full-bleed player just removed.
    Row(
        Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    0f to Color(0xCC000000),
                    0.72f to Color(0x66000000),
                    1f to Color.Transparent,
                ),
            )
            .statusBarsPadding()
            .padding(
                start = if (tv) 48.dp else 14.dp,
                end = if (tv) 48.dp else 10.dp,
                top = if (tv) 27.dp else 8.dp,
                bottom = if (layout.short) 6.dp else 16.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!tv) {
            CircleIconButton(
                icon = WpIcons.ChevronLeft,
                contentDescription = "Minimize player",
                onClick = model::minimizePlayer,
                tooltip = "Minimize",
            )
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            WpText(
                playback.title,
                WpType.Title,
                Wp.Label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // The error body already says what failed; repeating it under the title is noise.
            val status = if (error) null else engineStatusLine(engine, playback.buffering)
            if (status != null) {
                WpText(status, WpType.Micro, Wp.Label, Modifier.padding(top = 1.dp), maxLines = 1)
            } else if (!error && playback.sourceLabel.isNotBlank()) {
                WpText(playback.sourceLabel, WpType.Micro, Wp.SecondaryLabel, Modifier.padding(top = 1.dp), maxLines = 1)
            }
        }
        if (!error) {
            // Watch Together lives here as one icon: mid-film is exactly when someone decides to
            // watch with a friend, and the room sheet opens over the video. Invites are the
            // room's job, so the QR stays in Together.
            Box(
                Modifier
                    .size(if (tv) 52.dp else WpMetrics.MinTouch)
                    .tvFocus(shape = CircleShape, scale = 1.08f, focusedBackground = Wp.Raised)
                    .clip(CircleShape)
                    .clickableNoRipple(onOpenRoom),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    WpIcons.Together,
                    contentDescription = "Watch Together",
                    tint = Wp.Label,
                    modifier = Modifier.size(if (tv) 26.dp else 28.dp),
                )
            }
            if (!isGuest) {
                if (tv) Spacer(Modifier.width(10.dp))
                Box(
                    Modifier
                        .size(if (tv) 52.dp else WpMetrics.MinTouch)
                        .tvFocus(shape = CircleShape, scale = 1.08f, focusedBackground = Wp.Raised)
                        .clip(CircleShape)
                        .clickableNoRipple(model::showSources),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        WpIcons.Layers,
                        contentDescription = "Change source",
                        tint = Wp.Label,
                        modifier = Modifier.size(if (tv) 26.dp else 28.dp),
                    )
                }
            }
        }
    }
}

/** A transport control: same height for every control, with no plate behind it. */
@Composable
private fun ControlPill(
    icon: ImageVector,
    label: String?,
    description: String,
    accent: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = rememberHaptics()
    val tv = LocalTandemLayout.current.tv
    val height = if (tv) 46.dp else TransportPillHeight
    val shape = RoundedCornerShape(height / 2f)
    Row(
        modifier
            .pressScale(pressed, minScale = 0.92f)
            .height(height)
            .then(if (label == null) Modifier.width(height) else Modifier)
            .tvFocus(shape = shape, scale = 1.06f, focusedBackground = Wp.Raised)
            .clip(shape)
            .clickable(interactionSource = interaction, indication = null) {
                haptics.tap()
                onClick()
            }
            .padding(horizontal = if (label == null) 0.dp else if (tv) 16.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(
            icon,
            contentDescription = description,
            tint = if (accent) Wp.Accent else Wp.Label,
            modifier = Modifier.size(if (tv) 20.dp else 16.dp),
        )
        if (label != null) {
            Spacer(Modifier.width(if (tv) 8.dp else 6.dp))
            WpText(label, WpType.Caption, Wp.Label, maxLines = 1)
        }
    }
}

@Composable
private fun ErrorPanel(
    message: String,
    engineName: EngineMode,
    showSourceAction: Boolean,
    onRetry: () -> Unit,
    onChangeSource: () -> Unit,
    onUseBuiltIn: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .padding(horizontal = WpMetrics.ScreenMargin)
                .clip(WpGroupShape)
                .background(Wp.Raised)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            WpText(message, WpType.Sub, Wp.Label, textAlign = TextAlign.Center)
            Spacer(Modifier.height(14.dp))
            if (showSourceAction) {
                PrimaryButton("Change source", onClick = onChangeSource, modifier = Modifier.widthIn(max = 200.dp).fillMaxWidth())
                Spacer(Modifier.height(8.dp))
            }
            Box(
                Modifier
                    .heightIn(min = WpMetrics.MinTouch)
                    .tvFocus(shape = WpButtonShape, scale = 1.04f, focusedBackground = Wp.PressedRaised)
                    .clip(WpButtonShape)
                    .clickableNoRipple(onRetry)
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                WpText("Try again", WpType.SubMedium, Wp.Accent)
            }
            if (engineName == EngineMode.STREMIO) {
                Box(
                    Modifier
                        .heightIn(min = WpMetrics.MinTouch)
                        .tvFocus(shape = WpButtonShape, scale = 1.04f, focusedBackground = Wp.PressedRaised)
                        .clip(WpButtonShape)
                        .clickableNoRipple(onUseBuiltIn)
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    WpText("Use the built-in engine", WpType.SubMedium, Wp.Accent)
                }
            }
        }
    }
}

/** Previous/next episode as transport glyphs, so the row reads as one control strip. */
@Composable
private fun EpisodeStep(
    forward: Boolean,
    visible: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = rememberHaptics()
    if (!visible) {
        Spacer(Modifier.size(48.dp))
        return
    }
    Box(
        Modifier
            .pressScale(pressed, minScale = 0.9f)
            .size(if (LocalTandemLayout.current.tv) 56.dp else 48.dp)
            .tvFocus(enabled = enabled, shape = CircleShape, scale = 1.08f, focusedBackground = Wp.Raised)
            .clip(CircleShape)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled) {
                haptics.tap()
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (forward) WpIcons.EpisodeNext else WpIcons.EpisodePrev,
            contentDescription = if (forward) "Next episode" else "Previous episode",
            tint = Wp.Label,
            modifier = Modifier
                .size(26.dp)
                .alpha(if (enabled) 1f else 0.3f),
        )
    }
}

@Composable
private fun SeekStepButton(back: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = rememberHaptics()
    Box(
        Modifier
            .pressScale(pressed, minScale = 0.9f)
            .size(PlayTargetSize)
            .tvFocus(shape = CircleShape, scale = 1.08f, focusedBackground = Wp.Raised)
            .clip(CircleShape)
            .clickable(interactionSource = interaction, indication = null) {
                haptics.tap()
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (back) WpIcons.Back15 else WpIcons.Fwd15,
            contentDescription = if (back) "Back 10 seconds" else "Forward 10 seconds",
            tint = Wp.Label,
            // The arc is drawn a touch below the viewport centre; lift it so the three transport
            // controls share one optical centre line.
            modifier = Modifier.size(34.dp).offset(y = (-1).dp),
        )
        // The numeral inside the circular arrow.
        WpText(
            "10",
            WpType.Caption.copy(fontSize = 11.sp),
            Wp.Label,
            Modifier.offset(y = 3.dp),
            scaleForTv = false,
        )
    }
}

/** Elapsed / slider / remaining, Cupertino style: blue played track, light knob. */
@Composable
private fun Timeline(
    model: TandemModel,
    positionMs: Long,
    bufferedMs: Long,
    durationMs: Long,
    fit: PlayerFit,
    subtitlesOn: Boolean,
    audioTracks: List<PlayerTrack>,
    onCycleFit: () -> Unit,
    onOpenSubtitles: () -> Unit,
    onOpenAudio: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val tv = LocalTandemLayout.current.tv
    var seekFocused by remember { mutableStateOf(false) }

    Column(
        modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.45f to Color(0x99000000),
                    1f to Color(0xCC000000),
                ),
            )
            .navigationBarsPadding()
            .padding(
                start = if (tv) 48.dp else 20.dp,
                end = if (tv) 48.dp else 20.dp,
                top = 8.dp,
                bottom = if (tv) 27.dp else 8.dp,
            ),
    ) {
        val fraction = dragFraction ?: if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
        val bufferedFraction = if (durationMs > 0) (bufferedMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

        SeekTrack(
            fraction = fraction,
            bufferedFraction = bufferedFraction,
            dragging = dragFraction != null || (tv && seekFocused),
            focused = tv && seekFocused,
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .then(
                    if (tv) {
                        Modifier
                            .testTag("tv-player-seekbar")
                            .tvFocus(shape = RoundedCornerShape(10.dp), insetRing = true, onFocusChange = { seekFocused = it })
                            .onPreviewKeyEvent { event ->
                                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                when (event.key) {
                                    Key.DirectionLeft -> {
                                        model.seekTo((positionMs - SEEK_STEP_MS).coerceAtLeast(0L))
                                        true
                                    }
                                    Key.DirectionRight -> {
                                        val limit = if (durationMs > 0) durationMs else Long.MAX_VALUE
                                        model.seekTo((positionMs + SEEK_STEP_MS).coerceAtMost(limit))
                                        true
                                    }
                                    else -> false
                                }
                            }
                            .focusable()
                    } else {
                        Modifier
                    },
                )
                .pointerInput(durationMs) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val width = size.width.toFloat().coerceAtLeast(1f)
                        dragFraction = (down.position.x / width).coerceIn(0f, 1f)
                        var active = true
                        while (active) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: continue
                            when (event.type) {
                                PointerEventType.Move ->
                                    dragFraction = (change.position.x / width).coerceIn(0f, 1f)
                                PointerEventType.Release -> {
                                    val f = dragFraction
                                    if (durationMs > 0 && f != null) model.seekTo((f * durationMs).toLong())
                                    dragFraction = null
                                    active = false
                                }
                                else -> if (!change.pressed) {
                                    dragFraction = null
                                    active = false
                                }
                            }
                            change.consume()
                        }
                    }
                },
        )
        if (dragFraction != null && durationMs > 0) {
            SeekBubble(fraction, (fraction * durationMs).toLong())
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // The two labelled pills, the size glyph and two clocks need about 310dp at normal
            // text size; the clock text grows with the system font, so the labels drop earlier
            // when it is large. Icons keep their hit size and every pill keeps its TalkBack name.
            val fontScale = LocalDensity.current.fontScale
            val compact = maxWidth < 300.dp * fontScale
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                WpText(formatTime(positionMs), WpType.Micro, Wp.Label, maxLines = 1)
                Spacer(Modifier.weight(1f))
                // The track and size controls live in the transport bar, where the rest of the
                // playback chrome is, instead of floating over the title.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ControlPill(
                        icon = WpIcons.Subtitles,
                        label = if (compact && !tv) null else "Subtitles",
                        description = if (subtitlesOn) "Subtitles on, change track" else "Choose subtitles",
                        accent = subtitlesOn,
                        modifier = Modifier.testTag("tv-player-subtitles"),
                        onClick = onOpenSubtitles,
                    )
                    // The stream has to report audio for the button to exist: an empty list used
                    // to happen whenever the only track was one this phone could not decode.
                    if (audioTracks.isNotEmpty()) {
                        Spacer(Modifier.width(12.dp))
                        ControlPill(
                            icon = WpIcons.Audio,
                            label = if (compact && !tv) null else "Audio",
                            description = if (audioTracks.size == 1) {
                                "Choose audio track"
                            } else {
                                "Choose audio track, ${audioTracks.size} available"
                            },
                            modifier = Modifier.testTag("tv-player-audio"),
                            onClick = onOpenAudio,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    // The size mode is the one pill that stays a glyph: its four corners say it
                    // and the spoken label names the mode.
                    ControlPill(
                        icon = WpIcons.Aspect,
                        label = if (tv) fit.label else null,
                        description = "Video size: ${fit.label}",
                        modifier = Modifier.testTag("tv-player-fit"),
                        onClick = onCycleFit,
                    )
                }
                Spacer(Modifier.weight(1f))
                WpText(
                    if (durationMs > 0) "-" + formatTime((durationMs - positionMs).coerceAtLeast(0)) else "—",
                    WpType.Micro,
                    Wp.Label,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun SeekTrack(
    fraction: Float,
    bufferedFraction: Float,
    dragging: Boolean,
    focused: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val centerY = size.height / 2f
        val strokeWidth = if (focused) 6.dp.toPx() else 4.dp.toPx()
        val end = size.width * fraction
        val bufferedEnd = size.width * bufferedFraction
        drawLine(Wp.Tertiary, Offset(0f, centerY), Offset(size.width, centerY), strokeWidth, cap = StrokeCap.Round)
        if (bufferedEnd > end) {
            drawLine(
                Color(0xFF5A5A5E),
                Offset(0f, centerY),
                Offset(bufferedEnd, centerY),
                strokeWidth,
                cap = StrokeCap.Round,
            )
        }
        drawLine(Wp.Accent, Offset(0f, centerY), Offset(end, centerY), strokeWidth, cap = StrokeCap.Round)
        if (focused) {
            drawCircle(
                Wp.Accent.copy(alpha = 0.35f),
                radius = 14.dp.toPx(),
                center = Offset(end, centerY),
            )
        }
        drawCircle(
            Wp.Label,
            radius = if (dragging) 9.dp.toPx() else 6.5f.dp.toPx(),
            center = Offset(end, centerY),
        )
    }
}

@Composable
private fun SeekBubble(fraction: Float, timeMs: Long) {
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val bubbleWidth = 56.dp
        val x = with(density) {
            (fraction * maxWidth.toPx() - bubbleWidth.toPx() / 2)
                .coerceIn(0f, (maxWidth.toPx() - bubbleWidth.toPx()).coerceAtLeast(0f))
        }
        Box(
            Modifier
                .offset { IntOffset(x.roundToInt(), (-14.dp).roundToPx()) }
                .width(bubbleWidth)
                .clip(RoundedCornerShape(8.dp))
                .background(Wp.Raised)
                .padding(vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            WpText(formatTime(timeMs), WpType.Micro, Wp.Label)
        }
    }
}

/** Audio and subtitle picks in one raised sheet. */
/** Subtitle picks: the stream's own tracks, the add-on files, and the appearance entry. */
@Composable
private fun SubtitleTrackSheet(model: TandemModel, state: UiState, onDismiss: () -> Unit) {
    var customizingSubtitles by rememberSaveable { mutableStateOf(false) }

    WpSheet(
        onDismiss = onDismiss,
        modal = false,
        onBackToParent = if (customizingSubtitles) ({ customizingSubtitles = false }) else null,
    ) { sheet ->
        if (customizingSubtitles) {
            SubtitleCustomizerBody(
                style = state.settings.subtitles,
                onChange = model::updateSubtitleStyle,
                onDismiss = sheet::close,
                onBack = { customizingSubtitles = false },
                sidePanel = sheet.isSidePanel,
            )
            return@WpSheet
        }
        SheetTitleRow("Subtitles", onDismiss = sheet::close)
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
            item {
                GroupRow(onClick = { customizingSubtitles = true }, pressedColor = Wp.PressedRaised) {
                    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                        WpText("Subtitle appearance", WpType.Body, Wp.Label)
                        WpText(
                            state.settings.subtitles.summary(),
                            WpType.Micro,
                            Wp.SecondaryLabel,
                            Modifier.padding(top = 1.dp),
                        )
                    }
                    Icon(WpIcons.ChevronRight, contentDescription = null, tint = Wp.Tertiary, modifier = Modifier.size(16.dp))
                }
                GroupDivider()
            }
            item {
                WpText(
                    "In this stream",
                    WpType.Sub,
                    Wp.SecondaryLabel,
                    Modifier.padding(start = 16.dp, top = 12.dp, bottom = 6.dp),
                )
                GroupDivider()
            }
            itemsIndexed(state.subtitleTracks, key = { _, track -> "s-${track.id}" }) { index, track ->
                if (index > 0) GroupDivider()
                TrackRow(track, onClick = track.onClick(model, sheet))
            }
            if (state.addonSubtitlesLoading) {
                item {
                    WpText(
                        "From add-ons",
                        WpType.Sub,
                        Wp.SecondaryLabel,
                        Modifier.padding(start = 16.dp, top = 12.dp, bottom = 6.dp),
                    )
                    GroupDivider()
                    GroupRow {
                        Spinner(size = 18.dp)
                        Spacer(Modifier.width(10.dp))
                        WpText("Looking for subtitles…", WpType.Sub, Wp.SecondaryLabel)
                    }
                }
            }
            // Subtitles from the installed addons. They are a separate list from the tracks
            // muxed into the stream, and choosing one re-attaches the same stream with the
            // file as a Media3 subtitle configuration.
            if (state.addonSubtitles.isNotEmpty()) {
                item {
                    WpText(
                        "From add-ons",
                        WpType.Sub,
                        Wp.SecondaryLabel,
                        Modifier.padding(start = 16.dp, top = 12.dp, bottom = 6.dp),
                    )
                    GroupDivider()
                }
                itemsIndexed(state.addonSubtitles, key = { _, option -> "x-${option.id}" }) { index, option ->
                    if (index > 0) GroupDivider()
                    AddonSubtitleRow(option, selected = state.selectedSubtitle == option.id) {
                        sheet.closeThen { model.selectSubtitle(option) }
                    }
                }
            }
            if (!state.addonSubtitlesLoading &&
                state.addonSubtitles.isEmpty() &&
                state.subtitleTracks.size <= 1
            ) {
                item {
                    WpText(
                        "No subtitles found for this title. Subtitles add-ons can be installed in Settings.",
                        WpType.Sub,
                        Wp.SecondaryLabel,
                        Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    )
                }
            }
        }
        Spacer(Modifier.navigationBarsPadding().height(10.dp))
    }
}

/** Audio picks, on their own so the subtitle sheet never decides which language someone hears. */
@Composable
private fun AudioTrackSheet(model: TandemModel, state: UiState, onDismiss: () -> Unit) {
    WpSheet(onDismiss = onDismiss, modal = false) { sheet ->
        SheetTitleRow("Audio tracks", onDismiss = sheet::close)
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
            if (state.audioTracks.isEmpty()) {
                item {
                    WpText(
                        "This stream reports no audio tracks.",
                        WpType.Sub,
                        Wp.SecondaryLabel,
                        Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    )
                }
            } else {
                itemsIndexed(state.audioTracks, key = { _, track -> "a-${track.id}" }) { index, track ->
                    if (index > 0) GroupDivider()
                    TrackRow(track, onClick = track.onClick(model, sheet))
                }
            }
        }
        Spacer(Modifier.navigationBarsPadding().height(10.dp))
    }
}

/** A row that closes the sheet and applies its track, or null when the phone cannot decode it. */
private fun PlayerTrack.onClick(model: TandemModel, sheet: SheetDismiss): (() -> Unit)? {
    if (!playable) return null
    return { sheet.closeThen { model.selectTrack(id) } }
}

@Composable
private fun TrackRow(track: PlayerTrack, onClick: (() -> Unit)?) {
    GroupRow(onClick = onClick, pressedColor = Wp.PressedRaised) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                WpText(
                    track.label,
                    WpType.Body,
                    when {
                        !track.playable -> Wp.SecondaryLabel
                        track.selected -> Wp.Accent
                        else -> Wp.Label
                    },
                    Modifier.weight(1f, fill = false),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                track.badges.forEach { badge -> TrackBadge(badge) }
            }
            val detail = listOfNotNull(track.detail, "Not supported on this phone".takeIf { !track.playable })
                .joinToString(" · ")
                .ifEmpty { null }
            if (detail != null) {
                WpText(
                    detail,
                    WpType.Micro,
                    Wp.SecondaryLabel,
                    Modifier.padding(top = 2.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (track.playable && track.selected) {
            Icon(WpIcons.Check, contentDescription = "Selected", tint = Wp.Accent, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun AddonSubtitleRow(option: SubtitleOption, selected: Boolean, onClick: () -> Unit) {
    // Add-ons name the language however they like; a real tag becomes its name, and a file that
    // only says "und" still gets a row instead of a blank title.
    val title = languageName(option.lang)
        ?: option.lang.takeUnless { it.isBlank() || it.equals("und", ignoreCase = true) }
        ?: "Subtitle file"
    GroupRow(onClick = onClick, pressedColor = Wp.PressedRaised) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            WpText(
                title,
                WpType.Body,
                if (selected) Wp.Accent else Wp.Label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (option.addon.isNotBlank()) {
                WpText(
                    option.addon,
                    WpType.Micro,
                    Wp.SecondaryLabel,
                    Modifier.padding(top = 2.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (selected) {
            Icon(WpIcons.Check, contentDescription = "Selected", tint = Wp.Accent, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun TrackBadge(text: String) {
    Box(
        Modifier
            .padding(start = 6.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(Wp.PressedRaised)
            .padding(horizontal = 5.dp, vertical = 1.dp),
    ) {
        WpText(text, WpType.Micro, Wp.SecondaryLabel, maxLines = 1)
    }
}

/** One quiet status line under the title while the engine does its work. */
private fun engineStatusLine(status: EngineStatus, buffering: Boolean): String? {
    val base = when {
        status.phase == EnginePhase.ERROR -> status.message.ifBlank { "Engine error" }
        status.phase == EnginePhase.METADATA -> "Loading torrent metadata"
        status.phase == EnginePhase.CHECKING -> "Connecting"
        buffering && status.phase == EnginePhase.READY -> "Buffering"
        status.phase == EnginePhase.BUFFERING -> "Buffering"
        else -> return null
    }
    val parts = mutableListOf<String>()
    if (status.peers > 0) parts.add("${status.peers} peers")
    if (status.downloadBytesPerSecond > 0) parts.add("%.1f MB/s".format(status.downloadBytesPerSecond / 1_000_000.0))
    if (status.phase == EnginePhase.BUFFERING && status.progress > 0f) {
        parts.add("%.0f%%".format(status.progress * 100))
    }
    return if (parts.isEmpty()) base else "$base · ${parts.joinToString(" · ")}"
}

private fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    val seconds = total % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%d:%02d".format(minutes, seconds)
}
