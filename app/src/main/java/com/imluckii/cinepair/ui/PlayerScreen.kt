@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.imluckii.cinepair.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.PlayerView
import com.imluckii.cinepair.LocalInPictureInPicture
import com.imluckii.cinepair.engine.EngineMode
import com.imluckii.cinepair.engine.EnginePhase
import com.imluckii.cinepair.engine.EngineStatus
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Media3 video surface with hand-drawn Cupertino controls. The activity owns player setup and
 * lifecycle; this composable only binds [CinepairModel.player] to the view and overlays
 * chrome. Controls auto-hide while playing, and everything but the video hides in PiP.
 */
@Composable
fun PlayerScreen(model: CinepairModel, state: UiState) {
    val playback = state.playback
    val inPip = LocalInPictureInPicture.current
    var controlsVisible by rememberSaveable { mutableStateOf(true) }
    var showTracks by remember { mutableStateOf(false) }

    BackHandler(enabled = playback.visible && !inPip && !state.sourceSheet) { model.minimizePlayer() }

    Box(Modifier.fillMaxSize().background(Wp.Canvas)) {
        AndroidView(
            factory = { context ->
                PlayerView(context).apply {
                    setBackgroundColor(android.graphics.Color.BLACK)
                    useController = false
                    player = model.player
                }
            },
            update = { view -> if (view.player !== model.player) view.player = model.player },
            onRelease = { view -> view.player = null },
            modifier = Modifier.fillMaxSize(),
        )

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
                visible = controlsVisible || playback.error != null,
                enter = fadeIn(tween(180)),
                exit = fadeOut(tween(220)),
            ) {
                Controls(
                    model = model,
                    state = state,
                    onOpenTracks = { showTracks = true },
                    onOpenRoom = { model.showRoom(true) },
                )
            }
        }
    }

    if (showTracks && !inPip) {
        TrackSheet(model, state, onDismiss = { showTracks = false })
    }
}

@Composable
private fun Controls(model: CinepairModel, state: UiState, onOpenTracks: () -> Unit, onOpenRoom: () -> Unit) {
    val playback = state.playback
    val hasError = playback.error != null

    Column(Modifier.fillMaxSize()) {
        val engine = if (!playback.buffering && state.engineStatus.phase == EnginePhase.BUFFERING) state.engineStatus.copy(phase = EnginePhase.READY) else state.engineStatus
        TopBar(model, playback.title, playback.sourceLabel, engine, onOpenTracks, onOpenRoom, error = hasError)
        if (hasError) {
            ErrorPanel(
                message = playback.error ?: "Playback failed.",
                engineName = state.settings.engineMode,
                onRetry = model::retryPlayback,
                onChangeSource = model::showSources,
                onUseBuiltIn = model::useBuiltInEngine,
                modifier = Modifier.weight(1f),
            )
        } else {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Row {
                    SeekStepButton(back = true, iconSize = 34.dp) {
                        model.seekTo((playback.positionMs - 15_000).coerceAtLeast(0))
                    }
                    Spacer(Modifier.width(28.dp))
                    Box(
                        Modifier
                            .size(72.dp)
                            .clickableNoRipple(model::togglePlayback),
                        contentAlignment = Alignment.Center,
                    ) {
                        // A spinner behind the play glyph is invisible; swap the glyph instead.
                        if (playback.buffering) {
                            Spinner(size = 30.dp, color = Wp.Label)
                        } else {
                            Icon(
                                if (playback.playing) WpIcons.Pause else WpIcons.Play,
                                contentDescription = if (playback.playing) "Pause" else "Play",
                                tint = Wp.Label,
                                modifier = Modifier.size(38.dp),
                            )
                        }
                    }
                    Spacer(Modifier.width(28.dp))
                    SeekStepButton(back = false, iconSize = 34.dp) {
                        if (playback.durationMs > 0) {
                            model.seekTo((playback.positionMs + 15_000).coerceAtMost(playback.durationMs))
                        }
                    }
                }
            }
            Timeline(model, playback.positionMs, playback.bufferedMs, playback.durationMs)
        }
    }
}

@Composable
private fun TopBar(
    model: CinepairModel,
    title: String,
    sourceLabel: String,
    engine: EngineStatus,
    onOpenTracks: () -> Unit,
    onOpenRoom: () -> Unit,
    error: Boolean,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Wp.Chrome)
            .statusBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircleIconButton(
            icon = WpIcons.ChevronLeft,
            contentDescription = "Minimize player",
            onClick = model::minimizePlayer,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            WpText(
                title,
                WpType.Title,
                Wp.Label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // The error body already says what failed; repeating it under the title is noise.
            val status = if (error) null else engineStatusLine(engine)
            if (status != null) {
                WpText(status, WpType.Micro, Wp.SecondaryLabel, Modifier.padding(top = 1.dp), maxLines = 1)
            } else if (!error && sourceLabel.isNotBlank()) {
                WpText(sourceLabel, WpType.Micro, Wp.SecondaryLabel, Modifier.padding(top = 1.dp), maxLines = 1)
            }
        }
        if (!error) {
            Icon(
                WpIcons.Together,
                contentDescription = "Room",
                tint = Wp.Label,
                modifier = Modifier
                    .size(WpMetrics.MinTouch)
                    .clickableNoRipple(onOpenRoom)
                    .padding(10.dp),
            )
            Icon(
                WpIcons.Layers,
                contentDescription = "Change source",
                tint = Wp.Label,
                modifier = Modifier
                    .size(WpMetrics.MinTouch)
                    .clickableNoRipple(model::showSources)
                    .padding(10.dp),
            )
            Icon(
                WpIcons.Subtitles,
                contentDescription = "Audio and subtitles",
                tint = Wp.Label,
                modifier = Modifier
                    .size(WpMetrics.MinTouch)
                    .clickableNoRipple(onOpenTracks)
                    .padding(10.dp),
            )
        }
    }
}

@Composable
private fun ErrorPanel(
    message: String,
    engineName: EngineMode,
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
                .padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            WpText(message, WpType.Sub, Wp.Label, textAlign = TextAlign.Center)
            Spacer(Modifier.height(14.dp))
            PrimaryButton("Change source", onClick = onChangeSource, modifier = Modifier.width(200.dp))
            Spacer(Modifier.height(8.dp))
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

@Composable
private fun SeekStepButton(back: Boolean, iconSize: Dp, onClick: () -> Unit) {
    Box(
        Modifier
            .size(64.dp)
            .clickableNoRipple(onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (back) WpIcons.Back15 else WpIcons.Fwd15,
            contentDescription = if (back) "Back 15 seconds" else "Forward 15 seconds",
            tint = Wp.Label,
            modifier = Modifier.size(iconSize),
        )
        // The numeral inside the circular arrow.
        WpText(
            "15",
            WpType.Caption.copy(fontSize = 11.sp),
            Wp.Label,
            Modifier.offset(y = 4.dp),
        )
    }
}

/** Elapsed / slider / remaining, Cupertino style: blue played track, white knob. */
@Composable
private fun Timeline(model: CinepairModel, positionMs: Long, bufferedMs: Long, durationMs: Long) {
    var dragFraction by remember { mutableStateOf<Float?>(null) }

    Column(
        Modifier
            .fillMaxWidth()
            .background(Wp.Chrome)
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
        Row(Modifier.fillMaxWidth()) {
            WpText(formatTime(positionMs), WpType.Micro, Wp.Label)
            Spacer(Modifier.weight(1f))
            if (durationMs > 0) {
                WpText("-" + formatTime((durationMs - positionMs).coerceAtLeast(0)), WpType.Micro, Wp.Label)
            }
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
private fun TrackSheet(model: CinepairModel, state: UiState, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val maxListHeight = LocalConfiguration.current.screenHeightDp.dp * 0.70f
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = WpSheetShape,
        containerColor = Wp.Raised,
        contentColor = Wp.Label,
        dragHandle = { SheetHandle() },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = WpMetrics.ScreenMargin, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WpText("Audio & subtitles", WpType.Title, Wp.Label, Modifier.weight(1f))
            Box(
                Modifier
                    .size(WpMetrics.MinTouch)
                    .clickableNoRipple(onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                WpText("Done", WpType.SubMedium, Wp.Accent)
            }
        }
        LazyColumn(Modifier.heightIn(max = maxListHeight)) {
            item {
                if (state.audioTracks.isEmpty() && state.subtitleTracks.isEmpty()) {
                    WpText(
                        "No selectable tracks in this stream.",
                        WpType.Sub,
                        Wp.SecondaryLabel,
                        Modifier.padding(horizontal = WpMetrics.ScreenMargin, vertical = 14.dp),
                    )
                }
            }
            if (state.audioTracks.isNotEmpty()) {
                item {
                    WpText("Audio", WpType.Sub, Wp.SecondaryLabel, Modifier.padding(start = WpMetrics.ScreenMargin + 16.dp, top = 10.dp, bottom = 6.dp))
                    GroupDivider()
                }
                itemsIndexed(state.audioTracks, key = { _, track -> "a-${track.id}" }) { index, track ->
                    if (index > 0) GroupDivider()
                    TrackRow(track) { model.selectTrack(track.id); onDismiss() }
                }
            }
            if (state.subtitleTracks.isNotEmpty()) {
                item {
                    WpText("Subtitles", WpType.Sub, Wp.SecondaryLabel, Modifier.padding(start = WpMetrics.ScreenMargin + 16.dp, top = 10.dp, bottom = 6.dp))
                    GroupDivider()
                }
                itemsIndexed(state.subtitleTracks, key = { _, track -> "s-${track.id}" }) { index, track ->
                    if (index > 0) GroupDivider()
                    TrackRow(track) { model.selectTrack(track.id); onDismiss() }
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
private fun engineStatusLine(status: EngineStatus): String? {
    val base = when (status.phase) {
        EnginePhase.CHECKING -> "Connecting"
        EnginePhase.METADATA -> "Loading torrent metadata"
        EnginePhase.BUFFERING -> "Buffering"
        EnginePhase.READY -> null // nothing to say once it just plays
        EnginePhase.ERROR -> status.message.ifBlank { "Engine error" }
        EnginePhase.IDLE -> null
    } ?: return null
    val parts = mutableListOf<String>()
    if (status.downloadBytesPerSecond > 0) parts.add("%.1f MB/s".format(status.downloadBytesPerSecond / 1_000_000.0))
    if (status.peers > 0) parts.add("${status.peers} peers")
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
