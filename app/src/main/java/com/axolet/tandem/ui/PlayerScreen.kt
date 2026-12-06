@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.axolet.tandem.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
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
import com.axolet.tandem.LocalInPictureInPicture
import com.axolet.tandem.engine.EngineMode
import com.axolet.tandem.engine.EnginePhase
import com.axolet.tandem.engine.EngineStatus
import com.axolet.tandem.sync.RoomPhase
import com.axolet.tandem.sync.RoomRole
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** The two round seek steps, ten seconds each like the players people already know. */
private const val SEEK_STEP_MS = 10_000L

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

/**
 * Media3 video surface with hand-drawn Cupertino controls. The activity owns player setup and
 * lifecycle; this composable only binds [TandemModel.player] to the view and overlays
 * chrome. Controls auto-hide while playing, and everything but the video hides in PiP.
 */
@Composable
fun PlayerScreen(model: TandemModel, state: UiState, showTracks: Boolean, onShowTracks: (Boolean) -> Unit) {
    val playback = state.playback
    // The clock is a small separate flow: only this screen redraws while a film plays.
    val progress by model.progress.collectAsState()
    val positionMs = progress.positionMs
    val bufferedMs = progress.bufferedMs
    val durationMs = progress.durationMs.takeIf { it > 0 } ?: playback.durationMs
    val inPip = LocalInPictureInPicture.current
    val sheetOpen = showTracks || state.sourceSheet || state.roomSheet || state.updateSheet
    val layout = LocalTandemLayout.current
    val sidePanelOpen = !inPip && sheetOpen && layout.sheetPlacement(modal = false) == SheetPlacement.Trailing
    val cues by model.cues.collectAsState()
    val isGuest = state.room.role == RoomRole.GUEST && state.room.phase in listOf(RoomPhase.LIVE, RoomPhase.RECONNECTING)
    var controlsVisible by rememberSaveable { mutableStateOf(true) }
    val density = LocalDensity.current
    val defaultFit = if (layout.width < layout.height) PlayerFit.FIT else PlayerFit.FILL
    var fitOverride by rememberSaveable { mutableStateOf<PlayerFit?>(null) }
    val fit = fitOverride ?: defaultFit
    var timelineHeight by remember { mutableStateOf(88.dp) }

    Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black).clipToBounds()) {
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
            LaunchedEffect(controlsVisible, playback.playing, playback.error) {
                if (controlsVisible && playback.playing && playback.error == null) {
                    delay(3500)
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
                enter = fadeIn(tween(180)),
                exit = fadeOut(tween(220)),
            ) {
                Controls(
                    model = model,
                    state = state,
                    fit = fit,
                    isGuest = isGuest,
                    onCycleFit = { fitOverride = fit.next() },
                    onTimelineHeight = { timelineHeight = with(density) { it.toDp() } },
                    onOpenTracks = { onShowTracks(true) },
                    onOpenRoom = { model.showRoom(true) },
                )
            }
        }
        if (showTracks && !inPip) {
            TrackSheet(model, state, onDismiss = { onShowTracks(false) })
        }
    }
}

@Composable
private fun Controls(
    model: TandemModel,
    state: UiState,
    fit: PlayerFit,
    isGuest: Boolean,
    onCycleFit: () -> Unit,
    onTimelineHeight: (Int) -> Unit,
    onOpenTracks: () -> Unit,
    onOpenRoom: () -> Unit,
) {
    val playback = state.playback
    val progress by model.progress.collectAsState()
    val positionMs = progress.positionMs
    val bufferedMs = progress.bufferedMs
    val durationMs = progress.durationMs.takeIf { it > 0 } ?: playback.durationMs
    val hasError = playback.error != null

    val short = LocalTandemLayout.current.short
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
                            .size(if (short) 68.dp else 84.dp)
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
                    onCycleFit = onCycleFit,
                    onOpenTracks = onOpenTracks,
                    modifier = Modifier.widthIn(max = 760.dp).onSizeChanged { onTimelineHeight(it.height) },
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
            .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = if (LocalTandemLayout.current.short) 6.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircleIconButton(
            icon = WpIcons.ChevronLeft,
            contentDescription = "Minimize player",
            onClick = model::minimizePlayer,
            tooltip = "Minimize",
        )
        Spacer(Modifier.width(12.dp))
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
            Icon(
                WpIcons.Together,
                contentDescription = "Watch Together",
                tint = Wp.Label,
                modifier = Modifier
                    .size(WpMetrics.MinTouch)
                    .clickableNoRipple(onOpenRoom)
                    .padding(10.dp),
            )
            if (!isGuest) {
                Icon(
                    WpIcons.Layers,
                    contentDescription = "Change source",
                    tint = Wp.Label,
                    modifier = Modifier
                        .size(WpMetrics.MinTouch)
                        .clickableNoRipple(model::showSources)
                        .padding(10.dp),
                )
            }
        }
    }
}

/** A small translucent pill for the transport row: size, subtitles. */
@Composable
private fun ControlPill(
    icon: ImageVector,
    label: String,
    description: String,
    accent: Boolean = false,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = rememberHaptics()
    Row(
        Modifier
            .pressScale(pressed, minScale = 0.92f)
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0x66000000))
            .clickable(interactionSource = interaction, indication = null) {
                haptics.tap()
                onClick()
            }
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = description,
            tint = if (accent) Wp.Accent else Wp.Label,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        WpText(label, WpType.Caption, Wp.Label, maxLines = 1)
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
            WpText(
                "Try again",
                WpType.SubMedium,
                Wp.Accent,
                Modifier
                    .heightIn(min = WpMetrics.MinTouch)
                    .clickableNoRipple(onRetry),
            )
            if (engineName == EngineMode.STREMIO) {
                WpText(
                    "Use the built-in engine",
                    WpType.SubMedium,
                    Wp.Accent,
                    Modifier
                        .heightIn(min = WpMetrics.MinTouch)
                        .clickableNoRipple(onUseBuiltIn),
                )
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
            .size(48.dp)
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
            .size(64.dp)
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
            modifier = Modifier.size(34.dp),
        )
        // The numeral inside the circular arrow.
        WpText(
            "10",
            WpType.Caption.copy(fontSize = 11.sp),
            Wp.Label,
            Modifier.offset(y = 4.dp),
        )
    }
}

/** Elapsed / slider / remaining, Cupertino style: blue played track, white knob. */
@Composable
private fun Timeline(
    model: TandemModel,
    positionMs: Long,
    bufferedMs: Long,
    durationMs: Long,
    fit: PlayerFit,
    subtitlesOn: Boolean,
    onCycleFit: () -> Unit,
    onOpenTracks: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var dragFraction by remember { mutableStateOf<Float?>(null) }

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
            .padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
        val fraction = dragFraction ?: if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
        val bufferedFraction = if (durationMs > 0) (bufferedMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

        SeekTrack(
            fraction = fraction,
            bufferedFraction = bufferedFraction,
            dragging = dragFraction != null,
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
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
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            WpText(formatTime(positionMs), WpType.Micro, Wp.Label)
            Spacer(Modifier.weight(1f))
            // The size control lives in the transport bar, where the rest of the playback
            // chrome is, instead of floating over the title.
            Row(verticalAlignment = Alignment.CenterVertically) {
                ControlPill(
                    icon = WpIcons.Subtitles,
                    label = "Subtitles",
                    description = if (subtitlesOn) "Subtitles on, change track" else "Choose subtitles",
                    accent = subtitlesOn,
                    onClick = onOpenTracks,
                )
                Spacer(Modifier.width(8.dp))
                ControlPill(
                    icon = WpIcons.Aspect,
                    label = fit.label,
                    description = "Video size: ${fit.label}",
                    onClick = onCycleFit,
                )
            }
            Spacer(Modifier.weight(1f))
            WpText(
                if (durationMs > 0) "-" + formatTime((durationMs - positionMs).coerceAtLeast(0)) else "—",
                WpType.Micro,
                Wp.Label,
            )
        }
    }
}

@Composable
private fun SeekTrack(fraction: Float, bufferedFraction: Float, dragging: Boolean, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val centerY = size.height / 2f
        val strokeWidth = 4.dp.toPx()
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
@Composable
private fun TrackSheet(model: TandemModel, state: UiState, onDismiss: () -> Unit) {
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
        SheetTitleRow("Audio & subtitles", onDismiss = sheet::close)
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
                if (state.audioTracks.isEmpty() && state.subtitleTracks.isEmpty() && state.addonSubtitles.isEmpty()) {
                    WpText(
                        "No selectable tracks in this stream.",
                        WpType.Sub,
                        Wp.SecondaryLabel,
                        Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    )
                }
            }
            if (state.audioTracks.isNotEmpty()) {
                item {
                    WpText("Audio", WpType.Sub, Wp.SecondaryLabel, Modifier.padding(start = 16.dp, top = 10.dp, bottom = 6.dp))
                    GroupDivider()
                }
                itemsIndexed(state.audioTracks, key = { _, track -> "a-${track.id}" }) { index, track ->
                    if (index > 0) GroupDivider()
                    TrackRow(track) { sheet.closeThen { model.selectTrack(track.id) } }
                }
            }
            if (state.subtitleTracks.isNotEmpty()) {
                item {
                    WpText("Subtitles", WpType.Sub, Wp.SecondaryLabel, Modifier.padding(start = 16.dp, top = 10.dp, bottom = 6.dp))
                    GroupDivider()
                }
                itemsIndexed(state.subtitleTracks, key = { _, track -> "s-${track.id}" }) { index, track ->
                    if (index > 0) GroupDivider()
                    TrackRow(track) { sheet.closeThen { model.selectTrack(track.id) } }
                }
            }
            // Subtitles from the installed addons. They are a separate list from the tracks
            // muxed into the stream, and choosing one re-attaches the same stream with the
            // file as a Media3 subtitle configuration.
            if (state.addonSubtitles.isNotEmpty()) {
                item {
                    WpText(
                        "Addon subtitles",
                        WpType.Sub,
                        Wp.SecondaryLabel,
                        Modifier.padding(start = 16.dp, top = 10.dp, bottom = 6.dp),
                    )
                    GroupDivider()
                }
                itemsIndexed(state.addonSubtitles, key = { _, option -> "x-${option.id}" }) { index, option ->
                    if (index > 0) GroupDivider()
                    GroupRow(onClick = {
                        sheet.closeThen { model.selectSubtitle(option) }
                    }, pressedColor = Wp.PressedRaised) {
                        WpText(
                            option.lang,
                            WpType.Body,
                            if (state.selectedSubtitle == option.id) Wp.Accent else Wp.Label,
                            Modifier.weight(1f),
                        )
                        if (option.addon.isNotBlank()) {
                            WpText(option.addon, WpType.Micro, Wp.SecondaryLabel)
                        }
                        if (state.selectedSubtitle == option.id) {
                            Spacer(Modifier.width(8.dp))
                            Icon(WpIcons.Check, contentDescription = "Selected", tint = Wp.Accent, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
        Spacer(Modifier.navigationBarsPadding().height(10.dp))
    }
}

@Composable
private fun TrackRow(track: PlayerTrack, onClick: () -> Unit) {
    GroupRow(onClick = onClick, pressedColor = Wp.PressedRaised) {
        WpText(track.label, WpType.Body, if (track.selected) Wp.Accent else Wp.Label, Modifier.weight(1f))
        if (track.selected) {
            Icon(WpIcons.Check, contentDescription = "Selected", tint = Wp.Accent, modifier = Modifier.size(20.dp))
        }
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
