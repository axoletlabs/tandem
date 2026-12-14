package com.axolet.tandem.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay

/** Closes the panel before changing its owner or starting a follow-up action. */
internal class SheetDismiss(
    private val onDismiss: () -> Unit,
    val isSidePanel: Boolean,
    private val animateOut: (() -> Unit) -> Unit,
) {
    fun close() = animateOut(onDismiss)
    fun close(onHidden: () -> Unit) = animateOut(onHidden)
    fun closeThen(afterDismiss: () -> Unit) = close {
        onDismiss()
        afterDismiss()
    }
}

internal val TrailingSheetMargin = 12.dp

internal fun trailingSheetWidth(safeWidth: Dp, modal: Boolean): Dp =
    if (modal) minOf(safeWidth * 0.58f, 520.dp) else minOf(safeWidth * 0.55f, 388.dp)

/** A single host keeps the open panel, focus, and content in composition as its placement changes. */
@Composable
internal fun WpSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    dismissible: Boolean = true,
    modal: Boolean = true,
    onBackToParent: (() -> Unit)? = null,
    content: @Composable ColumnScope.(SheetDismiss) -> Unit,
) {
    val layout = LocalTandemLayout.current
    val placement = layout.sheetPlacement(modal)
    val panel: @Composable () -> Unit = {
        SheetPanel(placement, modal, dismissible, modifier, onDismiss, onBackToParent, content)
    }
    if (modal || layout.tv) {
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(
                dismissOnBackPress = false,
                dismissOnClickOutside = false,
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
        ) {
            val window = (LocalView.current.parent as? DialogWindowProvider)?.window
            SideEffect { window?.setDimAmount(0f) }
            DialogBackDispatcher { panel() }
        }
    } else {
        panel()
    }
}

/** Use the space the shell measures after screen and keyboard insets have been removed. */
@Composable
internal fun ColumnScope.SheetScrollBody(
    modifier: Modifier = Modifier,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).then(modifier),
        horizontalAlignment = horizontalAlignment,
        content = content,
    )
}

@Composable
private fun SheetPanel(
    placement: SheetPlacement,
    modal: Boolean,
    dismissible: Boolean,
    modifier: Modifier,
    onDismiss: () -> Unit,
    onBackToParent: (() -> Unit)?,
    content: @Composable ColumnScope.(SheetDismiss) -> Unit,
) {
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    var pendingClose by remember { mutableStateOf<(() -> Unit)?>(null) }
    val trailing = placement == SheetPlacement.Trailing
    val sheet = SheetDismiss(onDismiss = { latestOnDismiss() }, isSidePanel = trailing) { action ->
        if (pendingClose == null) pendingClose = action
    }
    val hidden = remember { Animatable(1f) }
    val back = remember { Animatable(0f) }
    LaunchedEffect(pendingClose) {
        val action = pendingClose
        hidden.animateTo(if (action == null) 0f else 1f, tween(240, easing = FastOutSlowInEasing))
        action?.invoke()
    }
    GestureBack(
        enabled = dismissible,
        onProgress = { if (pendingClose == null) back.snapTo(it) },
        onCancel = { back.animateTo(0f, tween(160)) },
        onCommit = {
            if (pendingClose == null) {
                if (onBackToParent == null) sheet.close() else {
                    onBackToParent()
                    back.animateTo(0f, tween(160))
                }
            }
        },
    )

    val tv = LocalTandemLayout.current.tv
    var sheetHasFocus by remember { mutableStateOf(false) }
    val sheetFocusManager = LocalFocusManager.current
    if (tv) {
        LaunchedEffect(Unit) {
            delay(80)
            if (!sheetHasFocus) {
                runCatching { sheetFocusManager.moveFocus(FocusDirection.Next) }
            }
        }
    }

    val bottom = placement == SheetPlacement.Bottom
    val scrimAlpha = when {
        tv -> 0.72f
        trailing && !modal -> 0.24f
        trailing -> 0.42f
        else -> 0.58f
    }
    val dragThreshold = with(LocalDensity.current) { 64.dp.toPx() }
    var drag by remember(placement) { mutableFloatStateOf(0f) }
    val dragState = rememberDraggableState { drag = (drag + it).coerceAtLeast(0f) }
    val handleDrag = Modifier.draggable(
        state = dragState,
        orientation = Orientation.Vertical,
        enabled = !tv && dismissible && pendingClose == null,
        onDragStopped = { velocity ->
            if (drag >= dragThreshold || (drag > 0f && velocity > dragThreshold * 12f)) {
                sheet.close()
            } else {
                drag = 0f
            }
        },
    )
    val inputTick = LocalTvInputTick.current
    Box(
        Modifier
            .fillMaxSize()
            .zIndex(2f)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) inputTick.intValue++
                false
            },
    ) {
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer { alpha = (1f - hidden.value) * (1f - 0.35f * back.value) }
                .background(Color.Black.copy(alpha = scrimAlpha))
                .pointerInput(dismissible) { detectTapGestures { if (dismissible) sheet.close() } },
        )
        val safeInsets = WindowInsets.safeDrawing
        val outerInsets = if (bottom) {
            safeInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)
        } else {
            safeInsets
        }
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(outerInsets)
                .then(if (tv) Modifier.padding(horizontal = 48.dp, vertical = 27.dp) else Modifier)
                .imePadding(),
        ) {
            // A trailing panel is a real side panel: it fills the window height and runs to the
            // safe edge instead of hugging short content and floating in the middle. Only its
            // leading corners are rounded, so it reads as a panel rather than a centered card.
            val maxPanelWidth = when (placement) {
                SheetPlacement.Trailing -> trailingSheetWidth(maxWidth, modal)
                SheetPlacement.Center -> if (tv) minOf(maxWidth, 680.dp) else 590.dp
                SheetPlacement.Bottom -> 640.dp
            }
            val alignment = when (placement) {
                SheetPlacement.Bottom -> Alignment.BottomCenter
                SheetPlacement.Center -> Alignment.Center
                SheetPlacement.Trailing -> Alignment.CenterEnd
            }
            Column(
                modifier.align(alignment)
                    .widthIn(max = maxPanelWidth)
                    .fillMaxWidth()
                    .onFocusChanged { sheetHasFocus = it.hasFocus }
                    .then(
                        if (trailing) {
                            Modifier.fillMaxHeight()
                        } else {
                            // Centred dialogs keep breathing room on every edge; bottom sheets
                            // only need to clear the gesture bar.
                            Modifier.heightIn(max = (maxHeight - if (bottom) 8.dp else if (tv) 0.dp else 24.dp).coerceAtLeast(0.dp))
                        },
                    )
                    .graphicsLayer {
                        val fraction = hidden.value + (1f - hidden.value) * back.value * 0.24f
                        when (placement) {
                            SheetPlacement.Trailing -> translationX = size.width * fraction
                            SheetPlacement.Bottom -> translationY = size.height * fraction + drag * (1f - hidden.value)
                            SheetPlacement.Center -> {
                                alpha = 1f - 0.6f * fraction
                                scaleX = 1f - 0.08f * fraction
                                scaleY = scaleX
                            }
                        }
                    }
                    .clip(
                        when (placement) {
                            SheetPlacement.Trailing -> WpSideSheetShape
                            SheetPlacement.Bottom -> WpSheetShape
                            SheetPlacement.Center -> WpGroupShape
                        },
                    )
                    .background(Wp.Raised)
                    .semantics {
                        if (dismissible) dismiss {
                            sheet.close()
                            true
                        }
                    }
                    .pointerInput(Unit) { detectTapGestures {} }
                    .then(if (pendingClose != null) Modifier.pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                            }
                        }
                    } else Modifier)
                    .padding(top = if (bottom) 0.dp else 4.dp, bottom = 6.dp)
                    .then(if (bottom) Modifier.windowInsetsPadding(safeInsets.only(WindowInsetsSides.Bottom)) else Modifier),
            ) {
                if (bottom) {
                    Box(Modifier.fillMaxWidth().heightIn(min = 20.dp).then(handleDrag), contentAlignment = Alignment.Center) {
                        SheetHandle()
                    }
                }
                CompositionLocalProvider(LocalRaisedSurface provides true) { content(sheet) }
            }
        }
    }
}
