package com.axolet.tandem.ui

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

internal class DiscoverPosterMenuState(val layer: GraphicsLayer) {
    var active by mutableStateOf<DiscoverPosterSelection?>(null)
}

internal class DiscoverPosterAnchor {
    var coordinates: LayoutCoordinates? = null
}

internal data class DiscoverPosterSelection(
    val title: String,
    val anchor: DiscoverPosterAnchor,
    val origin: Offset,
    val visibleBounds: Rect,
    val actions: List<DiscoverMenuAction>,
)

internal data class DiscoverMenuAction(
    val label: String,
    val icon: ImageVector,
    val destructive: Boolean = false,
    val run: () -> Unit,
)

private data class MenuDismissal(val action: (() -> Unit)?, val blockTapsUntil: Long)
private val MenuRowType = WpType.Sub.copy(fontSize = 14.sp, lineHeight = 18.sp)
private val MenuShape = ContinuousCornerShape(14.dp)

@Composable
internal fun DiscoverPosterMenu(selection: DiscoverPosterSelection, layer: GraphicsLayer, onDismiss: () -> Unit) {
    val insets = WindowInsets.safeDrawing
    val doubleTapTimeout = LocalViewConfiguration.current.doubleTapTimeoutMillis
    val reveal = remember(selection) { Animatable(0f) }
    val backPreview = remember(selection) { Animatable(0f) }
    val visibleFraction = { reveal.value * (1f - 0.8f * backPreview.value) }
    var dismissal by remember(selection) { mutableStateOf<MenuDismissal?>(null) }
    fun close(action: (() -> Unit)? = null, outsideTap: Boolean = false) {
        if (dismissal != null) return
        val blockUntil = if (outsideTap) SystemClock.uptimeMillis() + doubleTapTimeout else 0L
        dismissal = MenuDismissal(action, blockUntil)
    }

    LaunchedEffect(selection, dismissal) {
        val closing = dismissal
        reveal.animateTo(
            if (closing == null) 1f else 0f,
            tween(durationMillis = if (closing == null) 175 else 135, easing = FastOutSlowInEasing),
        )
        if (closing != null) {
            // Swallow a quick second tap on the backdrop even after the fade finishes.
            delay((closing.blockTapsUntil - SystemClock.uptimeMillis()).coerceAtLeast(0L))
            onDismiss()
            closing.action?.invoke()
        }
    }
    GestureBack(
        enabled = true,
        onProgress = { if (dismissal == null) backPreview.snapTo(it) },
        onCancel = { backPreview.animateTo(0f, tween(180, easing = FastOutSlowInEasing)) },
        onCommit = { close() },
    )

    Box(Modifier.fillMaxSize().zIndex(3f).semantics {
        paneTitle = "Actions for ${selection.title}"
        dismiss {
            close()
            true
        }
    }) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = visibleFraction() }
                .background(Wp.Canvas.copy(alpha = 0.69f))
                .pointerInput(selection) { detectTapGestures { close(outsideTap = true) } },
        )
        Canvas(Modifier.fillMaxSize()) {
            val progress = visibleFraction()
            val bounds = selection.visibleBounds
            val origin = selection.origin
            val layerSize = layer.size
            val right = origin.x + layerSize.width
            val bottom = origin.y + layerSize.height
            val scale = 1f + 0.035f * progress
            val pivotX = when {
                origin.x < bounds.left - 1f -> 0f
                right > bounds.right + 1f -> layerSize.width.toFloat()
                else -> layerSize.width / 2f
            }
            // Reuse the rail's clipping at rest and reveal only a little more of an edge card.
            val edgeReveal = 4.dp.toPx() * progress
            clipRect(
                left = if (bounds.left > origin.x + 1f) bounds.left - edgeReveal else 0f,
                top = if (bounds.top > origin.y + 1f) bounds.top - edgeReveal else 0f,
                right = if (bounds.right < right - 1f) bounds.right + edgeReveal else size.width,
                bottom = if (bounds.bottom < bottom - 1f) bounds.bottom + edgeReveal else size.height,
            ) {
                translate(origin.x, origin.y - 3.dp.toPx() * progress) {
                    scale(scale, scale, pivot = Offset(pivotX, 0f)) {
                        drawLayer(layer)
                    }
                }
            }
        }

        Layout(
            content = {
                Column(
                    Modifier
                        .width(224.dp)
                        .graphicsLayer { alpha = visibleFraction() }
                        .clip(MenuShape)
                        .background(Wp.Raised)
                        .verticalScroll(rememberScrollState()),
                ) {
                    selection.actions.forEachIndexed { index, action ->
                        if (index > 0) GroupDivider(indent = 13.dp)
                        MenuRow(action, enabled = dismissal == null) { close(action.run) }
                    }
                }
            },
            modifier = Modifier.fillMaxSize(),
        ) { children, constraints ->
            val margin = 12.dp.roundToPx()
            val gap = 9.dp.roundToPx()
            val left = insets.getLeft(this, layoutDirection) + margin
            val top = insets.getTop(this) + margin
            val right = (constraints.maxWidth - insets.getRight(this, layoutDirection) - margin).coerceAtLeast(left + 1)
            val bottom = (constraints.maxHeight - insets.getBottom(this) - margin).coerceAtLeast(top + 1)
            val menu = children.single().measure(Constraints(maxWidth = right - left, maxHeight = bottom - top))
            val bounds = selection.visibleBounds
            val start = bounds.left.roundToInt()
            val end = bounds.right.roundToInt()
            val below = bounds.bottom.roundToInt() + gap
            val above = bounds.top.roundToInt() - gap - menu.height
            val aligned = (if (start + menu.width <= right) start else end - menu.width).coerceIn(left, right - menu.width)
            val (x, y) = when {
                below + menu.height <= bottom -> aligned to below
                above >= top -> aligned to above
                end + gap + menu.width <= right -> end + gap to bounds.top.roundToInt()
                start - gap - menu.width >= left -> start - gap - menu.width to bounds.top.roundToInt()
                else -> aligned to (bottom - menu.height)
            }
            layout(constraints.maxWidth, constraints.maxHeight) {
                menu.place(x, y.coerceIn(top, bottom - menu.height))
            }
        }
    }
}

@Composable
private fun MenuRow(action: DiscoverMenuAction, enabled: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val haptics = rememberHaptics()
    val tint = if (action.destructive) Wp.Red else Wp.Label
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .background(if (pressed || focused) Wp.PressedRaised else Color.Transparent)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button) {
                haptics.tap()
                onClick()
            }
            .padding(horizontal = 13.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WpText(action.label, MenuRowType, tint, Modifier.weight(1f))
        Spacer(Modifier.width(10.dp))
        Icon(action.icon, contentDescription = null, modifier = Modifier.size(16.dp), tint = tint)
    }
}
