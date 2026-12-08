@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.axolet.tandem.ui

import android.graphics.Typeface
import android.text.Layout
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.text.Cue
import androidx.media3.ui.SubtitleView
import kotlin.math.min

/**
 * Returns the inclusive bounds of [text] after trimming leading and trailing CR/LF newlines.
 * Trailing blank lines in `.srt` cues would otherwise inflate rounded subtitle boxes.
 */
internal fun trimBlankLineBounds(text: CharSequence): IntRange {
    var start = 0
    var end = text.length
    while (start < end && (text[start] == '\n' || text[start] == '\r')) start++
    while (end > start && (text[end - 1] == '\n' || text[end - 1] == '\r')) end--
    return start until end
}

internal fun cueToAnnotatedString(
    text: CharSequence,
    overrideEmbedded: Boolean,
    baseFontSize: TextUnit,
    includeColorSpans: Boolean,
): AnnotatedString {
    val bounds = trimBlankLineBounds(text)
    if (bounds.isEmpty()) return AnnotatedString("")
    val sliceLength = bounds.last - bounds.first + 1
    return buildAnnotatedString {
        append(text.subSequence(bounds.first, bounds.last + 1).toString())
        if (text is Spanned) {
            val spans = text.getSpans(bounds.first, bounds.last + 1, Any::class.java)
            for (span in spans) {
                val start = (text.getSpanStart(span) - bounds.first).coerceIn(0, sliceLength)
                val end = (text.getSpanEnd(span) - bounds.first).coerceIn(0, sliceLength)
                if (start >= end) continue
                when (span) {
                    is StyleSpan -> when (span.style) {
                        Typeface.ITALIC -> addStyle(SpanStyle(fontStyle = FontStyle.Italic), start, end)
                        Typeface.BOLD -> if (!overrideEmbedded) {
                            addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, end)
                        }
                        Typeface.BOLD_ITALIC -> {
                            val weight = if (overrideEmbedded) null else FontWeight.Bold
                            addStyle(SpanStyle(fontWeight = weight, fontStyle = FontStyle.Italic), start, end)
                        }
                    }
                    is UnderlineSpan -> addStyle(SpanStyle(textDecoration = TextDecoration.Underline), start, end)
                    is StrikethroughSpan -> addStyle(SpanStyle(textDecoration = TextDecoration.LineThrough), start, end)
                    is ForegroundColorSpan -> if (!overrideEmbedded && includeColorSpans) {
                        addStyle(SpanStyle(color = Color(span.foregroundColor)), start, end)
                    }
                    is BackgroundColorSpan -> if (!overrideEmbedded && includeColorSpans) {
                        addStyle(SpanStyle(background = Color(span.backgroundColor)), start, end)
                    }
                    is RelativeSizeSpan -> if (!overrideEmbedded) {
                        addStyle(SpanStyle(fontSize = baseFontSize * span.sizeChange), start, end)
                    }
                }
            }
        }
    }
}

private fun SubtitleFont.toFontFamily(): FontFamily = when (this) {
    SubtitleFont.SANS -> Inter
    SubtitleFont.SERIF -> FontFamily.Serif
    SubtitleFont.MONO -> FontFamily.Monospace
}

private fun SubtitleWeight.toFontWeight(): FontWeight = when (this) {
    SubtitleWeight.REGULAR -> FontWeight.Normal
    SubtitleWeight.MEDIUM -> FontWeight.Medium
    SubtitleWeight.BOLD -> FontWeight.Bold
}

private fun alignmentFor(cue: Cue, style: SubtitleStyle): Pair<Alignment.Horizontal, TextAlign> {
    if (!style.overrideEmbedded && cue.textAlignment != null) {
        return when (cue.textAlignment) {
            Layout.Alignment.ALIGN_NORMAL -> Alignment.Start to TextAlign.Start
            Layout.Alignment.ALIGN_OPPOSITE -> Alignment.End to TextAlign.End
            Layout.Alignment.ALIGN_CENTER -> Alignment.CenterHorizontally to TextAlign.Center
            else -> alignmentFor(cue, style.copy(overrideEmbedded = true))
        }
    }
    return when (style.align) {
        SubtitleAlign.LEFT -> Alignment.Start to TextAlign.Left
        SubtitleAlign.CENTER -> Alignment.CenterHorizontally to TextAlign.Center
        SubtitleAlign.RIGHT -> Alignment.End to TextAlign.Right
    }
}

/**
 * Shared subtitle renderer used identically by both the fullscreen player and the customization
 * preview. Text size, stroke, shadow, padding, and corners scale with the stage dimensions so
 * the preview mirrors real playback proportions.
 */
@Composable
fun SubtitleOverlay(
    cues: List<Cue>,
    style: SubtitleStyle,
    modifier: Modifier = Modifier,
    bottomControlsInset: Dp = 0.dp,
    endControlsInset: Dp = 0.dp,
    /**
     * The real player's stage height, when this overlay is a scaled-down preview: sizing then
     * uses playback's own reference so the preview shows the exact on-screen text size.
     */
    stageHeight: Dp? = null,
) {
    if (cues.isEmpty()) return
    val clean = remember(style) { style.normalized() }
    val bitmapCues = remember(cues) { cues.filter { it.bitmap != null } }
    val textCues = remember(cues) { cues.filter { it.bitmap == null && !it.text.isNullOrBlank() } }
    val animatedBottomInset by animateDpAsState(bottomControlsInset, label = "sub-bottom-inset")
    val animatedEndInset by animateDpAsState(
        endControlsInset,
        animationSpec = tween(300, easing = FastOutSlowInEasing),
        label = "sub-end-inset",
    )

    BoxWithConstraints(modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val maxWidthPx = with(density) { maxWidth.toPx() }
        val maxHeightPx = with(density) { maxHeight.toPx() }
        val baseHeightPx = stageHeight
            ?.let { with(density) { it.toPx() } }
            ?: min(maxHeightPx, maxWidthPx * 0.60f)
        val fontSizePx = baseHeightPx.coerceAtLeast(1f) * 0.058f * clean.scale
        val fontSizeSp = with(density) { fontSizePx.toSp() }
        val lineHeightSp = with(density) { (fontSizePx * 1.26f).toSp() }
        val strokeWidthPx = (fontSizePx * 0.14f).coerceAtLeast(1.5f)
        val outlinePadH = with(density) { (strokeWidthPx * 0.55f).toDp() }
        val outlinePadV = with(density) { (strokeWidthPx * 0.35f).toDp() }
        val bgPadH = with(density) { (fontSizePx * 0.72f).toDp() }
        val bgPadV = with(density) { (fontSizePx * 0.30f).toDp() }
        val bgCorner = with(density) { (fontSizePx * 0.78f).toDp() }
        val cueSpacing = with(density) { (fontSizePx * 0.22f).toDp() }
        val sideMargin = (maxWidth - animatedEndInset).coerceAtLeast(0.dp) * 0.05f
        val edgeMargin = maxHeight * clean.marginFraction
        val positionedCueMargin = maxHeight * 0.04f

        Box(Modifier.fillMaxSize().padding(end = animatedEndInset)) {
            if (bitmapCues.isNotEmpty()) {
                AndroidView(
                    factory = { context ->
                        SubtitleView(context).apply {
                            isClickable = false
                            isFocusable = false
                        }
                    },
                    update = { view -> view.setCues(bitmapCues) },
                    modifier = Modifier.fillMaxSize(),
                )
            }

            if (textCues.isNotEmpty()) {
                val unpositioned = if (clean.overrideEmbedded) {
                    textCues
                } else {
                    textCues.filter { it.line == Cue.DIMEN_UNSET }
                }
                val positioned = if (clean.overrideEmbedded) {
                    emptyList()
                } else {
                    textCues.filter { it.line != Cue.DIMEN_UNSET }
                }

                if (unpositioned.isNotEmpty()) {
                    val boxAlign = when (clean.placement) {
                        SubtitlePlacement.BOTTOM -> Alignment.BottomCenter
                        SubtitlePlacement.MIDDLE -> Alignment.Center
                        SubtitlePlacement.TOP -> Alignment.TopCenter
                    }
                    val topPad = if (clean.placement == SubtitlePlacement.TOP) edgeMargin else 0.dp
                    val bottomPad = if (clean.placement == SubtitlePlacement.BOTTOM) {
                        maxOf(edgeMargin, animatedBottomInset)
                    } else {
                        0.dp
                    }
                    Column(
                        modifier = Modifier
                            .align(boxAlign)
                            .fillMaxWidth()
                            .padding(top = topPad, bottom = bottomPad),
                        verticalArrangement = Arrangement.spacedBy(cueSpacing),
                    ) {
                        unpositioned.forEach { cue ->
                            SubtitleCueBlock(
                                cue = cue,
                                style = clean,
                                fontSizePx = fontSizePx,
                                fontSizeSp = fontSizeSp,
                                lineHeightSp = lineHeightSp,
                                strokeWidthPx = strokeWidthPx,
                                outlinePadH = outlinePadH,
                                outlinePadV = outlinePadV,
                                bgPadH = bgPadH,
                                bgPadV = bgPadV,
                                bgCorner = bgCorner,
                                sideMargin = sideMargin,
                                modifier = Modifier.align(alignmentFor(cue, clean).first),
                            )
                        }
                    }
                }

                positioned.forEach { cue ->
                    val vBias = when (cue.lineType) {
                        Cue.LINE_TYPE_FRACTION -> (cue.line * 2f - 1f).coerceIn(-0.90f, 0.90f)
                        Cue.LINE_TYPE_NUMBER -> when {
                            cue.line < 0f -> 0.84f
                            cue.line <= 3f -> -0.84f
                            else -> 0.72f
                        }
                        else -> 0.84f
                    }
                    val hBias = if (cue.position != Cue.DIMEN_UNSET) {
                        (cue.position * 2f - 1f).coerceIn(-0.85f, 0.85f)
                    } else {
                        when (alignmentFor(cue, clean).first) {
                            Alignment.Start -> -1f
                            Alignment.End -> 1f
                            else -> 0f
                        }
                    }
                    Box(
                        Modifier
                            .align(BiasAlignment(hBias, vBias))
                            .padding(vertical = positionedCueMargin),
                    ) {
                        SubtitleCueBlock(
                            cue = cue,
                            style = clean,
                            fontSizePx = fontSizePx,
                            fontSizeSp = fontSizeSp,
                            lineHeightSp = lineHeightSp,
                            strokeWidthPx = strokeWidthPx,
                            outlinePadH = outlinePadH,
                            outlinePadV = outlinePadV,
                            bgPadH = bgPadH,
                            bgPadV = bgPadV,
                            bgCorner = bgCorner,
                            sideMargin = sideMargin,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SubtitleCueBlock(
    cue: Cue,
    style: SubtitleStyle,
    fontSizePx: Float,
    fontSizeSp: TextUnit,
    lineHeightSp: TextUnit,
    strokeWidthPx: Float,
    outlinePadH: Dp,
    outlinePadV: Dp,
    bgPadH: Dp,
    bgPadV: Dp,
    bgCorner: Dp,
    sideMargin: Dp,
    modifier: Modifier = Modifier,
) {
    val rawText = cue.text ?: return
    val (boxAlign, textAlign) = alignmentFor(cue, style)
    val bgColor = Color(style.backgroundColor).copy(alpha = style.backgroundOpacity)
    val contentAlignment = when (boxAlign) {
        Alignment.Start -> Alignment.CenterStart
        Alignment.End -> Alignment.CenterEnd
        else -> Alignment.Center
    }
    val renderText: @Composable () -> Unit = {
        SubtitleStyledText(
            rawText = rawText,
            style = style,
            fontSizePx = fontSizePx,
            fontSizeSp = fontSizeSp,
            lineHeightSp = lineHeightSp,
            strokeWidthPx = strokeWidthPx,
            outlinePadH = outlinePadH,
            outlinePadV = outlinePadV,
            textAlign = textAlign,
        )
    }

    when (style.background) {
        SubtitleBackground.BAR -> {
            Box(
                modifier
                    .fillMaxWidth()
                    .background(bgColor)
                    .padding(horizontal = sideMargin, vertical = bgPadV),
                contentAlignment = contentAlignment,
            ) {
                renderText()
            }
        }
        SubtitleBackground.ROUNDED -> {
            Box(
                modifier.padding(horizontal = sideMargin),
                contentAlignment = contentAlignment,
            ) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(bgCorner))
                        .background(bgColor)
                        .padding(horizontal = bgPadH, vertical = bgPadV),
                ) {
                    renderText()
                }
            }
        }
        SubtitleBackground.NONE -> {
            Box(
                modifier.padding(horizontal = sideMargin),
                contentAlignment = contentAlignment,
            ) {
                renderText()
            }
        }
    }
}

@Composable
private fun SubtitleStyledText(
    rawText: CharSequence,
    style: SubtitleStyle,
    fontSizePx: Float,
    fontSizeSp: TextUnit,
    lineHeightSp: TextUnit,
    strokeWidthPx: Float,
    outlinePadH: Dp,
    outlinePadV: Dp,
    textAlign: TextAlign,
) {
    val fillAnnotated = remember(rawText, style.overrideEmbedded, fontSizeSp) {
        cueToAnnotatedString(rawText, style.overrideEmbedded, fontSizeSp, includeColorSpans = true)
    }
    if (fillAnnotated.text.isEmpty()) return
    val strokeAnnotated = remember(rawText, style.overrideEmbedded, style.edge, fontSizeSp) {
        if (style.edge == SubtitleEdge.OUTLINE) {
            cueToAnnotatedString(rawText, style.overrideEmbedded, fontSizeSp, includeColorSpans = false)
        } else {
            null
        }
    }

    val baseStyle = TextStyle(
        fontFamily = style.font.toFontFamily(),
        fontWeight = style.weight.toFontWeight(),
        fontSize = fontSizeSp,
        lineHeight = lineHeightSp,
        textAlign = textAlign,
    )
    val fillColor = Color(style.textColor)

    Box(
        Modifier
            .graphicsLayer {
                alpha = style.textOpacity
                if (style.textOpacity < 1f) compositingStrategy = CompositingStrategy.Offscreen
            }
            .padding(
                horizontal = if (style.edge == SubtitleEdge.OUTLINE) outlinePadH else 0.dp,
                vertical = if (style.edge == SubtitleEdge.OUTLINE) outlinePadV else 0.dp,
            ),
    ) {
        when (style.edge) {
            SubtitleEdge.OUTLINE -> {
                if (strokeAnnotated != null) {
                    Text(
                        text = strokeAnnotated,
                        style = baseStyle.copy(
                            color = Color.Black,
                            drawStyle = Stroke(
                                width = strokeWidthPx,
                                join = StrokeJoin.Round,
                                cap = StrokeCap.Round,
                            ),
                            shadow = Shadow(
                                color = Color(0x8C000000),
                                offset = Offset(0f, fontSizePx * 0.04f),
                                blurRadius = fontSizePx * 0.10f,
                            ),
                        ),
                    )
                }
                Text(
                    text = fillAnnotated,
                    style = baseStyle.copy(color = fillColor),
                )
            }
            SubtitleEdge.SHADOW -> {
                Text(
                    text = fillAnnotated,
                    style = baseStyle.copy(
                        color = fillColor,
                        shadow = Shadow(
                            color = Color(0xF0000000),
                            offset = Offset(0f, fontSizePx * 0.055f),
                            blurRadius = fontSizePx * 0.14f,
                        ),
                    ),
                )
            }
            SubtitleEdge.NONE -> {
                Text(
                    text = fillAnnotated,
                    style = baseStyle.copy(color = fillColor),
                )
            }
        }
    }
}
