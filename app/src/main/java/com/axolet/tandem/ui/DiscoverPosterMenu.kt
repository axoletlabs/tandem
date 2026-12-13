package com.axolet.tandem.ui

import android.graphics.BlurMaskFilter
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint as AndroidPaint
import android.os.SystemClock
import androidx.core.graphics.createBitmap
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
    val size: IntSize,
    val initialScale: Float,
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

private class ArtworkShadow(
    val image: ImageBitmap,
    val padPx: Int,
    val widthPx: Int,
    val heightPx: Int,
)

private fun bakeArtworkShadow(
    artWidth: Float,
    artHeight: Float,
    corner: Float,
    pad: Float,
    wideBlur: Float,
    wideOffset: Float,
    tightBlur: Float,
    tightOffset: Float,
): ArtworkShadow {
    val scale = 0.25f
    val padPx = ceil(pad).toInt()
    val widthPx = ceil(artWidth).toInt() + padPx * 2
    val heightPx = ceil(artHeight).toInt() + padPx * 2
    val bmpWidth = ceil(widthPx * scale).toInt().coerceAtLeast(1)
    val bmpHeight = ceil(heightPx * scale).toInt().coerceAtLeast(1)
    val bitmap = createBitmap(bmpWidth, bmpHeight)
    val canvas = AndroidCanvas(bitmap)
    val left = padPx * scale
    val right = (padPx + artWidth) * scale
    val radius = corner * scale
    val widePaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        style = AndroidPaint.Style.FILL
        color = Color.Black.copy(alpha = 0.72f).toArgb()
        maskFilter = BlurMaskFilter((wideBlur * scale).coerceAtLeast(0.5f), BlurMaskFilter.Blur.NORMAL)
    }
    val wideTop = (padPx + wideOffset) * scale
    canvas.drawRoundRect(left, wideTop, right, wideTop + artHeight * scale, radius, radius, widePaint)
    val tightPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        style = AndroidPaint.Style.FILL
        color = Color.Black.copy(alpha = 0.45f).toArgb()
        maskFilter = BlurMaskFilter((tightBlur * scale).coerceAtLeast(0.5f), BlurMaskFilter.Blur.NORMAL)
    }
    val tightTop = (padPx + tightOffset) * scale
    canvas.drawRoundRect(left, tightTop, right, tightTop + artHeight * scale, radius, radius, tightPaint)
    return ArtworkShadow(bitmap.asImageBitmap(), padPx, widthPx, heightPx)
}

@Composable
internal fun DiscoverPosterMenu(selection: DiscoverPosterSelection, layer: GraphicsLayer, onDismiss: () -> Unit) {
    val insets = WindowInsets.safeDrawing
    val doubleTapTimeout = LocalViewConfiguration.current.doubleTapTimeoutMillis
    val reveal = remember(selection) { Animatable(0f) }
    val lift = remember(selection) { Animatable(selection.initialScale) }
    val menuReveal = remember(selection) { Animatable(0f) }
    val backPreview = remember(selection) { Animatable(0f) }
    val visibleFraction = { reveal.value * (1f - 0.8f * backPreview.value) }
    val menuFraction = { menuReveal.value * (1f - 0.8f * backPreview.value) }
    var dismissal by remember(selection) { mutableStateOf<MenuDismissal?>(null) }
    fun close(action: (() -> Unit)? = null, outsideTap: Boolean = false) {
        if (dismissal != null) return
        val blockUntil = if (outsideTap) SystemClock.uptimeMillis() + doubleTapTimeout else 0L
        dismissal = MenuDismissal(action, blockUntil)
    }

    LaunchedEffect(selection, dismissal) {
        val closing = dismissal
        val liftMotion = tween<Float>(durationMillis = if (closing == null) 190 else 180, easing = FastOutSlowInEasing)
        val menuMotion = if (closing == null) {
            tween<Float>(durationMillis = 140, delayMillis = 50, easing = FastOutSlowInEasing)
        } else {
            liftMotion
        }
        val target = if (closing == null) 1f else 0f
        val resize = launch { lift.animateTo(if (closing == null) 1.06f else 1f, liftMotion) }
        val menu = launch { menuReveal.animateTo(target, menuMotion) }
        reveal.animateTo(target, liftMotion)
        resize.join()
        menu.join()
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
        val card = selection.size
        val bounds = selection.visibleBounds
        val origin = selection.origin
        val density = LocalDensity.current
        val artworkShadow = remember(card, density) {
            val artWidth = card.width.toFloat()
            val artHeight = minOf(card.height.toFloat(), artWidth * 1.5f)
            with(density) {
                bakeArtworkShadow(
                    artWidth = artWidth,
                    artHeight = artHeight,
                    corner = WpMetrics.PosterCorner.toPx(),
                    pad = 48.dp.toPx(),
                    wideBlur = 20.dp.toPx(),
                    wideOffset = 10.dp.toPx(),
                    tightBlur = 6.dp.toPx(),
                    tightOffset = 3.dp.toPx(),
                )
            }
        }
        // Transform artwork, caption and episode metadata together. Only the artwork
        // casts a soft shadow. Preserve the rail clip for partially visible posters.
        Canvas(Modifier.fillMaxSize()) {
            val progress = visibleFraction()
            val factor = 1f + (lift.value - 1f) * (1f - 0.8f * backPreview.value)
            val edgeReveal = 4.dp.toPx() * progress
            clipRect(
                left = if (bounds.left > origin.x + 1f) bounds.left - edgeReveal else 0f,
                top = if (bounds.top > origin.y + 1f) bounds.top - edgeReveal else 0f,
                right = if (bounds.right < origin.x + card.width - 1f) bounds.right + edgeReveal else size.width,
                bottom = if (bounds.bottom < origin.y + card.height - 1f) bounds.bottom + edgeReveal else size.height,
            ) {
                translate(origin.x, origin.y - 5.dp.toPx() * progress) {
                    scale(factor, factor, pivot = Offset(card.width / 2f, card.height / 2f)) {
                        if (progress > 0.005f) {
                            drawImage(
                                image = artworkShadow.image,
                                dstOffset = IntOffset(-artworkShadow.padPx, -artworkShadow.padPx),
                                dstSize = IntSize(artworkShadow.widthPx, artworkShadow.heightPx),
                                alpha = progress,
                            )
                        }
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
            val start = bounds.left.roundToInt()
            val end = bounds.right.roundToInt()
            val below = bounds.bottom.roundToInt() + gap
            val above = bounds.top.roundToInt() - gap - 5.dp.roundToPx() - (card.height * 0.03f).roundToInt() - menu.height
            val aligned = (if (start + menu.width <= right) start else end - menu.width).coerceIn(left, right - menu.width)
            val (x, y) = when {
                below + menu.height <= bottom -> aligned to below
                above >= top -> aligned to above
                end + gap + menu.width <= right -> end + gap to bounds.top.roundToInt()
                start - gap - menu.width >= left -> start - gap - menu.width to bounds.top.roundToInt()
                else -> aligned to (bottom - menu.height)
            }
            val placedY = y.coerceIn(top, bottom - menu.height)
            val posterCenterX = (bounds.left + bounds.right) / 2f
            val pivotX = ((posterCenterX - x) / menu.width.coerceAtLeast(1)).coerceIn(0.15f, 0.85f)
            val pivotY = when {
                placedY >= bounds.bottom -> 0f
                placedY + menu.height <= bounds.top -> 1f
                else -> 0.2f
            }
            layout(constraints.maxWidth, constraints.maxHeight) {
                menu.placeWithLayer(x, placedY) {
                    val p = menuFraction()
                    val s = 0.94f + 0.06f * p
                    alpha = p
                    scaleX = s
                    scaleY = s
                    transformOrigin = TransformOrigin(pivotX, pivotY)
                }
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
