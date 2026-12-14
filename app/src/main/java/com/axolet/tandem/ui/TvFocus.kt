package com.axolet.tandem.ui

import android.os.Handler
import android.os.Looper
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay

/** Dark outer halo behind the accent ring so focus stays >= 3:1 contrast over bright poster art. */
internal val TvFocusHaloColor = Color(0xE60B0B0C)
internal val TvFocusRingWidth = 2.5.dp
internal val TvFocusHaloWidth = 4.5.dp

/** D-pad and Select keys, which on a TV should always land on a visible focus ring. */
internal val TvDirectionKeys = setOf(
    Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight,
    Key.DirectionCenter, Key.Enter, Key.NumPadEnter,
)

/** Shared focus requesters bridging the TV left navigation rail and the active content pane. */
@Immutable
internal class TvFocusBridge(
    val railFocus: FocusRequester = FocusRequester(),
    val contentFocus: FocusRequester = FocusRequester(),
)

internal val LocalTvFocusBridge = staticCompositionLocalOf<TvFocusBridge?> { null }

/**
 * Safely requests focus without crashing if the target composable has not mounted yet (for example
 * while a rail is still loading or transitioning). Returns false when the target is not composed.
 */
internal fun FocusRequester.safeRequestFocus(): Boolean =
    runCatching {
        requestFocus()
        true
    }.getOrDefault(false)

/**
 * Asks for focus on a TV screen's entry control in a way that survives the window's own first
 * focus pass.
 *
 * When a window opens or regains focus, the View system hands Compose focus and Compose answers
 * with a search from the top-left corner; that pass lands some time after the window reports
 * focus and overrides anything requested too early. This asks for [target] at once (so no key
 * ever lands on an unfocused tree), then asks again over the following two thirds of a second on
 * the main thread's own clock. It stops the moment the viewer presses a key: their own move wins.
 * [fallback] is used while [target] is not composed yet (the first row of a lazy list).
 */
@Composable
internal fun rememberTvFocusRequester(): (target: FocusRequester, fallback: FocusRequester?) -> Unit {
    val view = LocalView.current
    val input = LocalTvInputTick.current
    val handler = remember { Handler(Looper.getMainLooper()) }
    return remember(view, input, handler) {
        { target, fallback ->
            val startTick = input.intValue
            fun request() {
                if (input.intValue != startTick) return
                if (!target.safeRequestFocus()) fallback?.safeRequestFocus()
            }
            request()
            var waitedMs = 0
            fun onceWindowHasFocus() {
                // The window's own pass can still land a few frames after it reports focus.
                for (wait in longArrayOf(40, 120, 180, 310)) handler.postDelayed({ request() }, wait)
            }
            fun pollWindowFocus() {
                if (view.hasWindowFocus() || waitedMs >= 600) {
                    onceWindowHasFocus()
                } else {
                    waitedMs += 16
                    handler.postDelayed({ pollWindowFocus() }, 16)
                }
            }
            pollWindowFocus()
        }
    }
}

internal const val TV_FOCUS_LOG = true
internal const val TV_FOCUS_TAG = "TandemTvFocus"

/** Counts every key press on this TV surface, so a late focus request never undoes the user's own move. */
internal val LocalTvInputTick = staticCompositionLocalOf { mutableIntStateOf(0) }

/** Lets the screen on top say where focus must go if it is ever lost; the player registers its key surface. */
internal val LocalTvFocusFallback = staticCompositionLocalOf<MutableState<(() -> Boolean)?>?> { null }

/**
 * Consistent ten-foot focus treatment for TV mode: an animated scale and a high-contrast accent
 * ring with a dark outer halo. Completely inert on phones and tablets so touch layouts never shift.
 *
 * Place before `clip(...)`, `background(...)` and `clickable(...)`/`selectable(...)` in the
 * modifier chain so the ring is never clipped and `onFocusChanged` observes the focus target.
 */
fun Modifier.tvFocus(
    enabled: Boolean = true,
    shape: Shape = WpButtonShape,
    scale: Float = 1.0f,
    ringWidth: Dp = TvFocusRingWidth,
    insetRing: Boolean = false,
    focusedBackground: Color? = null,
    includeChildren: Boolean = false,
    onFocusChange: ((Boolean) -> Unit)? = null,
): Modifier = composed {
    if (!enabled || !LocalTandemLayout.current.tv) return@composed this
    var focused by remember { mutableStateOf(false) }
    val animScale by animateFloatAsState(
        targetValue = if (focused) scale else 1f,
        animationSpec = tween(durationMillis = 100),
        label = "tv-focus-scale",
    )
    this
        .zIndex(if (focused) 1f else 0f)
        .graphicsLayer {
            scaleX = animScale
            scaleY = animScale
        }
        .then(if (focused && focusedBackground != null) Modifier.background(focusedBackground, shape) else Modifier)
        .drawWithContent {
            drawContent()
            if (focused) {
                drawTvFocusRing(shape = shape, ringWidth = ringWidth, insetRing = insetRing)
            }
        }
        .onFocusChanged { state ->
            val active = if (includeChildren) state.hasFocus else state.isFocused
            if (focused != active) {
                focused = active
                onFocusChange?.invoke(active)
            }
        }
}

internal fun DrawScope.drawTvFocusRing(
    shape: Shape,
    ringWidth: Dp = TvFocusRingWidth,
    insetRing: Boolean = false,
) {
    val strokePx = ringWidth.toPx()
    val haloPx = (ringWidth + 2.dp).toPx()
    val insetAmount = if (insetRing) strokePx / 2f + 1.dp.toPx() else -1.dp.toPx()
    inset(insetAmount) {
        val outline = shape.createOutline(size, layoutDirection, this)
        drawOutline(
            outline = outline,
            color = TvFocusHaloColor,
            style = Stroke(width = haloPx),
        )
        drawOutline(
            outline = outline,
            color = Wp.Accent,
            style = Stroke(width = strokePx),
        )
    }
}

/** Moves D-pad Left from the leftmost item of a TV screen cleanly back to the active rail tab. */
internal fun Modifier.tvLeftToRail(enabled: Boolean = true): Modifier = composed {
    val bridge = LocalTvFocusBridge.current
    if (!enabled || !LocalTandemLayout.current.tv || bridge == null) return@composed this
    this.onPreviewKeyEvent { event ->
        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionLeft) {
            bridge.railFocus.safeRequestFocus()
        } else {
            false
        }
    }
}

/** Moves D-pad Right from the TV navigation rail cleanly into the active content pane. */
internal fun Modifier.tvRightToContent(enabled: Boolean = true): Modifier = composed {
    val bridge = LocalTvFocusBridge.current
    if (!enabled || !LocalTandemLayout.current.tv || bridge == null) return@composed this
    this.onPreviewKeyEvent { event ->
        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionRight) {
            bridge.contentFocus.safeRequestFocus()
        } else {
            false
        }
    }
}

/** Focusable scroll target fallback for TV reading sheets that only contain non-clickable copy. */
@Composable
internal fun TvFocusableCard(
    modifier: Modifier = Modifier,
    shape: Shape = WpGroupShape,
    content: @Composable () -> Unit,
) {
    val tv = LocalTandemLayout.current.tv
    Box(
        modifier = if (tv) {
            modifier.tvFocus(shape = shape, insetRing = true).focusable()
        } else {
            modifier
        },
    ) {
        content()
    }
}

/**
 * A single-line field on a TV keeps the D-pad moving: while the system keyboard is open it owns the
 * arrows, and once it is closed Down leaves the field for the control below instead of being
 * swallowed by the text editor.
 */
internal fun Modifier.tvLeaveFieldOnDown(): Modifier = composed {
    if (!LocalTandemLayout.current.tv) return@composed this
    val focusManager = LocalFocusManager.current
    this.onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        if (TV_FOCUS_LOG) android.util.Log.d(TV_FOCUS_TAG, "leave field on ${event.key}")
        when (event.key) {
            Key.DirectionDown -> {
                focusManager.moveFocus(FocusDirection.Down)
                true
            }
            Key.DirectionUp -> {
                focusManager.moveFocus(FocusDirection.Up)
                true
            }
            else -> false
        }
    }
}
