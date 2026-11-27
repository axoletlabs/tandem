@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.axolet.tandem.ui

import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.text.Cue
import kotlin.math.roundToInt

private enum class PreviewScene(val label: String, val dot: Color) {
    MIXED("Mixed scene", Color(0xFF7D8C9F)),
    BRIGHT("Bright scene", Color(0xFFC9D1DB)),
    DARK("Dark scene", Color(0xFF24272E));

    fun next(): PreviewScene = entries[(ordinal + 1) % entries.size]
}

private enum class SubtitleSection(val label: String) {
    TEXT("Text"),
    BACKGROUND("Background"),
    POSITION("Position"),
}

private class StyleRef(var value: SubtitleStyle)

/** Section rhythm: cards are separated by this much air, everywhere in the sheet. */
private val SectionGap = 14.dp

/**
 * Subtitle customization as a popup sheet, opened from Settings with the same chrome as the
 * account, add-on and library sheets.
 *
 * The sheet is capped below the status bar and above a full page, keeps the preview fixed at the
 * top, and gives the controls the only scroll. The gesture bar always has clearance underneath.
 */
@Composable
fun SubtitleAppearanceSheet(
    style: SubtitleStyle,
    onChange: (SubtitleStyle, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    // A bottom-sheet dialog reports a configuration taller than the display, so the physical
    // display is the only honest yardstick here. 0.78 of it keeps the sheet clearly a sheet.
    val metrics = LocalContext.current.resources.displayMetrics
    val displayDp = (metrics.heightPixels / metrics.density).dp
    val cap = (displayDp * 0.78f).coerceAtMost(760.dp)
    WpSheet(onDismiss = onDismiss) {
        // The gesture bar keeps its own strip: content and the scroll fade stop above it.
        Column(Modifier.fillMaxWidth().height(cap).navigationBarsPadding()) {
            SubtitleCustomizerBody(
                style = style,
                onChange = onChange,
                onDismiss = onDismiss,
            )
        }
    }
}

/**
 * In-player customizer body inside [TrackSheet] (`modal = false`), replacing the track list in
 * place with a Back chevron so system bars stay hidden while watching.
 */
@Composable
fun SubtitleCustomizerBody(
    style: SubtitleStyle,
    onChange: (SubtitleStyle, Boolean) -> Unit,
    onDismiss: () -> Unit,
    onBack: (() -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth()) {
        SheetTitleRow("Subtitle appearance", onDismiss = onDismiss, onBack = onBack)
        SubtitleCustomizerContent(
            style = style,
            onChange = onChange,
            includeResetRow = true,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SubtitleCustomizerContent(
    style: SubtitleStyle,
    onChange: (SubtitleStyle, Boolean) -> Unit,
    includeResetRow: Boolean,
    modifier: Modifier = Modifier,
) {
    val latestOnChange = rememberUpdatedState(onChange)
    val liveStyle = remember { StyleRef(style) }
    var dirty by remember { mutableStateOf(false) }
    if (!dirty) liveStyle.value = style
    val handleChange: (SubtitleStyle, Boolean) -> Unit = { next, persist ->
        liveStyle.value = next
        dirty = !persist
        latestOnChange.value(next, persist)
    }
    val commitLive: () -> Unit = {
        if (dirty) {
            dirty = false
            latestOnChange.value(liveStyle.value, true)
        }
    }
    DisposableEffect(Unit) {
        onDispose { commitLive() }
    }

    var scene by rememberSaveable { mutableStateOf(PreviewScene.MIXED) }
    var section by rememberSaveable { mutableStateOf(SubtitleSection.TEXT) }
    val scrollState = rememberScrollState()
    LaunchedEffect(section) { scrollState.scrollTo(0) }

    val density = LocalDensity.current
    val containerSize = LocalWindowInfo.current.containerSize
    val config = LocalConfiguration.current
    val widthDp = if (containerSize.width > 0) with(density) { containerSize.width.toDp() } else config.screenWidthDp.dp
    val heightDp = if (containerSize.height > 0) with(density) { containerSize.height.toDp() } else config.screenHeightDp.dp
    val isLandscape = widthDp > heightDp && heightDp < 540.dp
    val maxPreviewHeight = (heightDp * 0.22f).coerceIn(118.dp, 196.dp)
    val landscapePreviewHeight = (heightDp * 0.44f).coerceIn(112.dp, 196.dp)
    // The tab track sits on the sheet background, which is the same color as Wp.Pressed, so it
    // needs one step up to read as a track at all. Inside the player sheet the backdrop is darker
    // and Wp.Group is the step.
    val sectionTrack = if (LocalRaisedSurface.current) Wp.PressedRaised else Wp.Group

    if (isLandscape) {
        Row(modifier.fillMaxWidth()) {
            Column(
                Modifier
                    .weight(0.44f)
                    .padding(start = WpMetrics.ScreenMargin, top = 2.dp, bottom = 12.dp),
            ) {
                SubtitlePreview(
                    style = style,
                    scene = scene,
                    section = section,
                    maxPreviewHeight = landscapePreviewHeight,
                    onCycleScene = { scene = scene.next() },
                )
                Spacer(Modifier.height(10.dp))
                PresetStrip(
                    style = style,
                    horizontalPadding = 0.dp,
                    onSelect = { preset -> handleChange(preset.applyTo(style), true) },
                )
            }
            Column(Modifier.weight(0.56f)) {
                Segmented(
                    options = SubtitleSection.entries.map { it.label },
                    selected = section.ordinal,
                    onSelect = { section = SubtitleSection.entries[it] },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = WpMetrics.ScreenMargin),
                    trackColor = sectionTrack,
                    accent = true,
                )
                Spacer(Modifier.height(10.dp))
                ScrollableControls(
                    section = section,
                    style = style,
                    liveStyle = liveStyle,
                    scrollState = scrollState,
                    onChange = handleChange,
                    onCommit = commitLive,
                    includeResetRow = includeResetRow,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    } else {
        Column(modifier.fillMaxWidth()) {
            SubtitlePreview(
                style = style,
                scene = scene,
                section = section,
                maxPreviewHeight = maxPreviewHeight,
                onCycleScene = { scene = scene.next() },
                modifier = Modifier.padding(horizontal = WpMetrics.ScreenMargin),
            )
            Spacer(Modifier.height(10.dp))
            PresetStrip(
                style = style,
                horizontalPadding = WpMetrics.ScreenMargin,
                onSelect = { preset -> handleChange(preset.applyTo(style), true) },
            )
            Spacer(Modifier.height(12.dp))
            Segmented(
                options = SubtitleSection.entries.map { it.label },
                selected = section.ordinal,
                onSelect = { section = SubtitleSection.entries[it] },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = WpMetrics.ScreenMargin),
                trackColor = sectionTrack,
                accent = true,
            )
            Spacer(Modifier.height(10.dp))
            ScrollableControls(
                section = section,
                style = style,
                liveStyle = liveStyle,
                scrollState = scrollState,
                onChange = handleChange,
                onCommit = commitLive,
                includeResetRow = includeResetRow,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * The only scrolling region: the controls. Preview, presets and the section switch stay put, and
 * a fade at the bottom edge shows that more rows sit below instead of looking clipped.
 */
@Composable
private fun ScrollableControls(
    section: SubtitleSection,
    style: SubtitleStyle,
    liveStyle: StyleRef,
    scrollState: androidx.compose.foundation.ScrollState,
    onChange: (SubtitleStyle, Boolean) -> Unit,
    onCommit: () -> Unit,
    includeResetRow: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxWidth()) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scrollState),
        ) {
            ActiveSectionGroup(
                section = section,
                style = style,
                liveStyle = liveStyle,
                onChange = onChange,
                onCommit = onCommit,
                includeResetRow = includeResetRow,
            )
            // Clear of the gesture bar so the last row never sits on the system bar.
            Spacer(Modifier.navigationBarsPadding().height(26.dp))
        }
        // A fade on whichever edge still has content behind it: the list never looks chopped,
        // and the sheet says "there is more" without a scrollbar.
        if (scrollState.canScrollBackward) {
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(22.dp)
                    .background(
                        Brush.verticalGradient(
                            0f to Wp.Raised,
                            1f to Color.Transparent,
                        ),
                    ),
            )
        }
        if (scrollState.canScrollForward) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(40.dp)
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.45f to Wp.Raised.copy(alpha = 0.88f),
                            1f to Wp.Raised,
                        ),
                    ),
            )
        }
    }
}

@Composable
private fun SubtitlePreview(
    style: SubtitleStyle,
    scene: PreviewScene,
    section: SubtitleSection,
    maxPreviewHeight: Dp,
    onCycleScene: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sampleText = remember {
        SpannableString("Wait for me — it's almost time.\nWe'll never make it before dawn.").apply {
            setSpan(StyleSpan(Typeface.ITALIC), 0, 11, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
    val sampleCues = remember(sampleText) {
        listOf(Cue.Builder().setText(sampleText).build())
    }
    val haptics = rememberHaptics()
    val badgeAlign = if (style.placement == SubtitlePlacement.TOP) Alignment.BottomEnd else Alignment.TopEnd

    Box(
        modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .heightIn(max = maxPreviewHeight)
                .aspectRatio(16f / 9f, matchHeightConstraintsFirst = false)
                .clip(WpGroupShape)
                .border(0.5.dp, Color.White.copy(alpha = 0.12f), WpGroupShape)
                .clickableNoRipple {
                    haptics.tap()
                    onCycleScene()
                },
        ) {
            PreviewBackdrop(scene = scene, modifier = Modifier.fillMaxSize())
            // The preview answers the tab you are on: placement guides, or the box you would get.
            PreviewGuides(section = section, style = style, modifier = Modifier.fillMaxSize())
            SubtitleOverlay(
                cues = sampleCues,
                style = style,
                modifier = Modifier.fillMaxSize(),
            )
            Row(
                Modifier
                    .align(badgeAlign)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0x88000000))
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(scene.dot),
                )
                Spacer(Modifier.width(5.dp))
                WpText(scene.label, WpType.Caption, Wp.Label)
            }
        }
    }
}

/** Dashed guides behind the sample line: where the subtitle sits, or the box it would fill. */
@Composable
private fun PreviewGuides(
    section: SubtitleSection,
    style: SubtitleStyle,
    modifier: Modifier = Modifier,
) {
    if (section == SubtitleSection.TEXT) return
    Canvas(modifier) {
        val dash = PathEffect.dashPathEffect(floatArrayOf(6f * density, 6f * density), 0f)
        val stroke = 1.2.dp.toPx()
        val accent = Wp.Accent.copy(alpha = 0.55f)
        val margin = size.height * style.marginFraction
        val y = when (style.placement) {
            SubtitlePlacement.BOTTOM -> size.height - margin
            SubtitlePlacement.TOP -> margin
            SubtitlePlacement.MIDDLE -> size.height / 2f
        }
        when (section) {
            SubtitleSection.POSITION -> {
                drawLine(
                    color = accent,
                    start = Offset(size.width * 0.06f, y),
                    end = Offset(size.width * 0.94f, y),
                    strokeWidth = stroke,
                    pathEffect = dash,
                )
                val tick = 5.dp.toPx()
                listOf(size.width * 0.06f, size.width * 0.94f).forEach { x ->
                    drawLine(accent, Offset(x, y - tick), Offset(x, y + tick), stroke)
                }
            }
            SubtitleSection.BACKGROUND -> if (style.background == SubtitleBackground.NONE) {
                val boxHeight = size.height * 0.20f
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(size.width * 0.12f, y - boxHeight),
                    size = Size(size.width * 0.76f, boxHeight),
                    cornerRadius = CornerRadius(boxHeight / 2f),
                    style = Stroke(width = stroke, pathEffect = dash),
                )
            }
            SubtitleSection.TEXT -> Unit
        }
    }
}

@Composable
private fun PreviewBackdrop(scene: PreviewScene, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        when (scene) {
            PreviewScene.MIXED -> {
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color(0xFF6E8098),
                        0.42f to Color(0xFF46536A),
                        0.70f to Color(0xFF2B3444),
                        1f to Color(0xFF161B25),
                    ),
                )
                // Moon: a soft halo first, then a body that fades instead of a flat disc.
                val moon = Offset(size.width * 0.27f, size.height * 0.30f)
                val moonR = size.minDimension * 0.105f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0x40E8EFF8), Color(0x00E8EFF8)),
                        center = moon,
                        radius = moonR * 2.4f,
                    ),
                    radius = moonR * 2.4f,
                    center = moon,
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFFF2F6FB), Color(0xFFCBD5E2)),
                        center = Offset(moon.x - moonR * 0.3f, moon.y - moonR * 0.3f),
                        radius = moonR * 1.5f,
                    ),
                    radius = moonR,
                    center = moon,
                )
                // Far ridge, lit along the crest, then the darker ridge in front of it.
                val far = Path().apply {
                    moveTo(0f, size.height * 0.66f)
                    cubicTo(
                        size.width * 0.22f, size.height * 0.60f,
                        size.width * 0.40f, size.height * 0.52f,
                        size.width * 0.58f, size.height * 0.58f,
                    )
                    cubicTo(
                        size.width * 0.76f, size.height * 0.64f,
                        size.width * 0.88f, size.height * 0.55f,
                        size.width, size.height * 0.61f,
                    )
                    lineTo(size.width, size.height)
                    lineTo(0f, size.height)
                    close()
                }
                drawPath(far, color = Color(0xFF39434F))
                val near = Path().apply {
                    moveTo(0f, size.height * 0.80f)
                    cubicTo(
                        size.width * 0.26f, size.height * 0.72f,
                        size.width * 0.48f, size.height * 0.86f,
                        size.width * 0.66f, size.height * 0.78f,
                    )
                    cubicTo(
                        size.width * 0.82f, size.height * 0.71f,
                        size.width * 0.92f, size.height * 0.80f,
                        size.width, size.height * 0.76f,
                    )
                    lineTo(size.width, size.height)
                    lineTo(0f, size.height)
                    close()
                }
                drawPath(near, color = Color(0xFF1D2430))
            }
            PreviewScene.BRIGHT -> {
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color(0xFFEDF1F6),
                        0.55f to Color(0xFFCFD8E2),
                        1f to Color(0xFF9EAAB8),
                    ),
                )
                val haze = Path().apply {
                    moveTo(0f, size.height * 0.70f)
                    cubicTo(
                        size.width * 0.30f, size.height * 0.62f,
                        size.width * 0.60f, size.height * 0.74f,
                        size.width, size.height * 0.66f,
                    )
                    lineTo(size.width, size.height)
                    lineTo(0f, size.height)
                    close()
                }
                drawPath(haze, color = Color(0xFF8996A6))
                val front = Path().apply {
                    moveTo(0f, size.height * 0.86f)
                    cubicTo(
                        size.width * 0.34f, size.height * 0.79f,
                        size.width * 0.66f, size.height * 0.90f,
                        size.width, size.height * 0.82f,
                    )
                    lineTo(size.width, size.height)
                    lineTo(0f, size.height)
                    close()
                }
                drawPath(front, color = Color(0xFF6F7C8B))
            }
            PreviewScene.DARK -> {
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color(0xFF171A20),
                        0.5f to Color(0xFF0E1014),
                        1f to Color(0xFF050609),
                    ),
                )
                val ridge = Path().apply {
                    moveTo(0f, size.height * 0.78f)
                    cubicTo(
                        size.width * 0.28f, size.height * 0.70f,
                        size.width * 0.58f, size.height * 0.84f,
                        size.width, size.height * 0.74f,
                    )
                    lineTo(size.width, size.height)
                    lineTo(0f, size.height)
                    close()
                }
                drawPath(ridge, color = Color(0xFF161A20))
            }
        }
    }
}

@Composable
private fun PresetStrip(
    style: SubtitleStyle,
    horizontalPadding: Dp,
    onSelect: (SubtitlePreset) -> Unit,
) {
    val active = style.matchingPreset()
    val haptics = rememberHaptics()
    val unselectedSurface = if (LocalRaisedSurface.current) Wp.Pressed else Wp.Group
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = horizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SubtitlePreset.All.forEach { preset ->
            val selected = active?.id == preset.id
            val interaction = remember { MutableInteractionSource() }
            val pressed by interaction.collectIsPressedAsState()
            Box(
                Modifier
                    .pressScale(pressed, minScale = 0.96f)
                    .heightIn(min = 36.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(
                        when {
                            selected -> Wp.Accent
                            pressed -> Wp.PressedRaised
                            else -> unselectedSurface
                        },
                    )
                    .clickable(interactionSource = interaction, indication = null) {
                        haptics.tap()
                        onSelect(preset)
                    }
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                WpText(
                    preset.label,
                    WpType.SubMedium,
                    if (selected) Wp.Label else Wp.SecondaryLabel,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun ActiveSectionGroup(
    section: SubtitleSection,
    style: SubtitleStyle,
    liveStyle: StyleRef,
    onChange: (SubtitleStyle, Boolean) -> Unit,
    onCommit: () -> Unit,
    includeResetRow: Boolean,
) {
    when (section) {
        SubtitleSection.TEXT -> {
            InsetGroup(header = "Type") {
                SliderSettingRow(
                    label = "Size",
                    valueLabel = "${(style.scale * 100).roundToInt()}%",
                    value = style.scale,
                    range = SubtitleStyle.MIN_SCALE..SubtitleStyle.MAX_SCALE,
                    step = 0.05f,
                    onValueChange = { onChange(liveStyle.value.copy(scale = it), false) },
                    onValueChangeFinished = onCommit,
                )
                GroupDivider()
                SegmentedSettingRow(
                    label = "Font",
                    options = SubtitleFont.entries.map { it.label },
                    selected = style.font.ordinal,
                    onSelect = { idx -> onChange(style.copy(font = SubtitleFont.entries[idx]), true) },
                )
                GroupDivider()
                SegmentedSettingRow(
                    label = "Weight",
                    options = SubtitleWeight.entries.map { it.label },
                    selected = style.weight.ordinal,
                    onSelect = { idx -> onChange(style.copy(weight = SubtitleWeight.entries[idx]), true) },
                )
            }
            Spacer(Modifier.height(SectionGap))
            InsetGroup(header = "Readability") {
                ColorSwatchRow(
                    label = "Color",
                    options = SubtitleColors.Text,
                    selectedArgb = style.textColor,
                    onSelect = { argb -> onChange(style.copy(textColor = argb), true) },
                )
                GroupDivider()
                SliderSettingRow(
                    label = "Opacity",
                    valueLabel = "${(style.textOpacity * 100).roundToInt()}%",
                    value = style.textOpacity,
                    range = SubtitleStyle.MIN_TEXT_OPACITY..1f,
                    step = 0.05f,
                    onValueChange = { onChange(liveStyle.value.copy(textOpacity = it), false) },
                    onValueChangeFinished = onCommit,
                )
                GroupDivider()
                SegmentedSettingRow(
                    label = "Edge",
                    options = SubtitleEdge.entries.map { it.label },
                    selected = style.edge.ordinal,
                    onSelect = { idx -> onChange(style.copy(edge = SubtitleEdge.entries[idx]), true) },
                )
            }
        }

        SubtitleSection.BACKGROUND -> {
            InsetGroup(
                header = "Box",
                footer = if (style.background == SubtitleBackground.NONE) {
                    "Choose Rounded for a pill behind dialogue, or Bar for a full-width strip."
                } else {
                    null
                },
            ) {
                SegmentedSettingRow(
                    label = "Style",
                    options = SubtitleBackground.entries.map { it.label },
                    selected = style.background.ordinal,
                    onSelect = { idx -> onChange(style.copy(background = SubtitleBackground.entries[idx]), true) },
                )
                AnimatedVisibility(visible = style.background != SubtitleBackground.NONE) {
                    Column {
                        GroupDivider()
                        ColorSwatchRow(
                            label = "Color",
                            options = SubtitleColors.Background,
                            selectedArgb = style.backgroundColor,
                            onSelect = { argb -> onChange(style.copy(backgroundColor = argb), true) },
                        )
                        GroupDivider()
                        SliderSettingRow(
                            label = "Opacity",
                            valueLabel = "${(style.backgroundOpacity * 100).roundToInt()}%",
                            value = style.backgroundOpacity,
                            range = SubtitleStyle.MIN_BG_OPACITY..1f,
                            step = 0.05f,
                            onValueChange = { onChange(liveStyle.value.copy(backgroundOpacity = it), false) },
                            onValueChangeFinished = onCommit,
                        )
                    }
                }
            }
        }

        SubtitleSection.POSITION -> {
            InsetGroup(header = "Placement") {
                SegmentedSettingRow(
                    label = "Anchor",
                    options = SubtitlePlacement.entries.map { it.label },
                    selected = style.placement.ordinal,
                    onSelect = { idx -> onChange(style.copy(placement = SubtitlePlacement.entries[idx]), true) },
                )
                AnimatedVisibility(visible = style.placement != SubtitlePlacement.MIDDLE) {
                    Column {
                        GroupDivider()
                        SliderSettingRow(
                            label = if (style.placement == SubtitlePlacement.TOP) "Top margin" else "Bottom margin",
                            valueLabel = "${(style.marginFraction * 100).roundToInt()}%",
                            value = style.marginFraction,
                            range = 0f..SubtitleStyle.MAX_MARGIN_FRACTION,
                            step = 0.01f,
                            onValueChange = { onChange(liveStyle.value.copy(marginFraction = it), false) },
                            onValueChangeFinished = onCommit,
                        )
                    }
                }
                GroupDivider()
                SegmentedSettingRow(
                    label = "Alignment",
                    options = SubtitleAlign.entries.map { it.label },
                    selected = style.align.ordinal,
                    onSelect = { idx -> onChange(style.copy(align = SubtitleAlign.entries[idx]), true) },
                )
            }
            Spacer(Modifier.height(SectionGap))
            InsetGroup(
                header = "Override",
                footer = "Applies your look even when a subtitle file sets its own font, color, or position.",
            ) {
                SwitchRow(
                    title = "Video styling",
                    checked = style.overrideEmbedded,
                    onChange = { onChange(style.copy(overrideEmbedded = it), true) },
                )
            }
        }
    }

    if (includeResetRow) {
        Spacer(Modifier.height(SectionGap))
        val isDefault = style.normalized() == SubtitleStyle()
        InsetGroup {
            GroupRow(
                onClick = if (isDefault) null else {
                    { onChange(SubtitleStyle(), true) }
                },
            ) {
                WpText(
                    "Reset to default",
                    WpType.Body,
                    if (isDefault) Wp.SecondaryLabel else Wp.Accent,
                    Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun SliderSettingRow(
    label: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            WpText(label, WpType.Body, Wp.Label, Modifier.weight(1f))
            WpText(
                valueLabel,
                WpType.Sub.copy(fontFeatureSettings = "tnum"),
                Wp.SecondaryLabel,
            )
        }
        Spacer(Modifier.height(4.dp))
        CupertinoSlider(
            value = value,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = range,
            step = step,
        )
    }
}

@Composable
private fun SegmentedSettingRow(
    label: String,
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        WpText(label, WpType.Body, Wp.Label)
        Spacer(Modifier.height(8.dp))
        Segmented(
            options = options,
            selected = selected,
            onSelect = onSelect,
            modifier = Modifier.fillMaxWidth(),
            trackColor = Wp.Pressed,
            accent = true,
        )
    }
}

/**
 * One row of colors: every swatch is the same size in the same slot, and selection is a ring that
 * sits outside the dot, so the chosen color never changes the row's geometry (yellow included).
 */
@Composable
private fun ColorSwatchRow(
    label: String,
    options: List<SubtitleColorOption>,
    selectedArgb: Long,
    onSelect: (Long) -> Unit,
) {
    val haptics = rememberHaptics()
    val cleanSelected = (selectedArgb and 0x00FFFFFFL) or 0xFF000000L
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            WpText(label, WpType.Body, Wp.Label, Modifier.weight(1f))
            WpText(
                SubtitleColors.labelFor(cleanSelected, options),
                WpType.Sub,
                Wp.SecondaryLabel,
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            options.forEach { option ->
                val isSelected = option.argb == cleanSelected
                Box(
                    Modifier
                        .weight(1f)
                        .heightIn(min = WpMetrics.MinTouch)
                        .semantics {
                            contentDescription = option.label
                            selected = isSelected
                        }
                        .clickableNoRipple {
                            haptics.tap()
                            onSelect(option.argb)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                        if (isSelected) {
                            Box(
                                Modifier
                                    .size(36.dp)
                                    .border(2.dp, Wp.Accent, CircleShape),
                            )
                        }
                        Box(
                            Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color(option.argb))
                                .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape),
                        )
                    }
                }
            }
        }
    }
}
