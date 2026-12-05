@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.axolet.tandem.ui

import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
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

/** Section rhythm: cards are separated by this much air, everywhere in the sheet. */
private val SectionGap = 14.dp

/**
 * Subtitle customization as a popup sheet, opened from Settings with the same chrome as the
 * account, add-on and library sheets.
 *
 * One list, one scroll: the preview sits still at the top and everything you can change scrolls
 * beneath it, in the order you would tune it. The gesture bar always has clearance underneath.
 */
@Composable
fun SubtitleAppearanceSheet(
    style: SubtitleStyle,
    onChange: (Boolean, (SubtitleStyle) -> SubtitleStyle) -> Unit,
    onDismiss: () -> Unit,
) {
    // A bottom-sheet dialog reports a configuration taller than the display, so the physical
    // display is the only honest yardstick here. 0.85 of it, plus the handle, lands the sheet at
    // about 89.5% of the screen: a little more of the list in view, still clearly a sheet.
    val metrics = LocalContext.current.resources.displayMetrics
    val displayDp = (metrics.heightPixels / metrics.density).dp
    val cap = (displayDp * 0.85f).coerceAtMost(872.dp)
    WpSheet(onDismiss = onDismiss) { sheet ->
        // The gesture bar keeps its own strip: content and the scroll fade stop above it.
        Column(Modifier.fillMaxWidth().height(cap).navigationBarsPadding()) {
            SubtitleCustomizerBody(
                style = style,
                onChange = onChange,
                onDismiss = sheet::close,
            )
        }
    }
}

/**
 * Shared customizer. In the player a Back chevron returns to the track list in the same window.
 */
@Composable
fun SubtitleCustomizerBody(
    style: SubtitleStyle,
    onChange: (Boolean, (SubtitleStyle) -> SubtitleStyle) -> Unit,
    onDismiss: () -> Unit,
    onBack: (() -> Unit)? = null,
    compactPreview: Boolean = false,
) {
    Column(Modifier.fillMaxWidth()) {
        SheetTitleRow("Subtitle appearance", onDismiss = onDismiss, onBack = onBack)
        SubtitleCustomizerContent(
            style = style,
            onChange = onChange,
            compactPreview = compactPreview,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SubtitleCustomizerContent(
    style: SubtitleStyle,
    onChange: (Boolean, (SubtitleStyle) -> SubtitleStyle) -> Unit,
    compactPreview: Boolean,
    modifier: Modifier = Modifier,
) {
    val latestOnChange = rememberUpdatedState(onChange)
    var pendingSliderEdit by remember { mutableStateOf(false) }
    val handleChange: (Boolean, (SubtitleStyle) -> SubtitleStyle) -> Unit = { persist, change ->
        pendingSliderEdit = !persist
        latestOnChange.value(persist, change)
    }
    val commitLive: () -> Unit = {
        if (pendingSliderEdit) {
            pendingSliderEdit = false
            latestOnChange.value(true) { it }
        }
    }
    DisposableEffect(Unit) {
        onDispose { commitLive() }
    }

    var scene by rememberSaveable { mutableStateOf(PreviewScene.MIXED) }
    val scrollState = rememberScrollState()

    val density = LocalDensity.current
    val containerSize = LocalWindowInfo.current.containerSize
    val config = LocalConfiguration.current
    val widthDp = if (containerSize.width > 0) with(density) { containerSize.width.toDp() } else config.screenWidthDp.dp
    val heightDp = if (containerSize.height > 0) with(density) { containerSize.height.toDp() } else config.screenHeightDp.dp
    val splitPreview = !compactPreview && widthDp > heightDp && heightDp < 540.dp
    val maxPreviewHeight = when {
        compactPreview -> (heightDp * 0.25f).coerceIn(64.dp, 116.dp)
        splitPreview -> (heightDp * 0.44f).coerceIn(112.dp, 210.dp)
        else -> (heightDp * 0.22f).coerceIn(118.dp, 196.dp)
    }

    if (splitPreview) {
        Row(modifier.fillMaxWidth()) {
            Column(
                Modifier
                    .weight(0.44f)
                    .padding(start = WpMetrics.ScreenMargin, top = 2.dp, bottom = 12.dp),
            ) {
                SubtitlePreview(
                    style = style,
                    scene = scene,
                    maxPreviewHeight = maxPreviewHeight,
                    onCycleScene = { scene = scene.next() },
                )
            }
            ControlsColumn(
                style = style,
                scrollState = scrollState,
                onChange = handleChange,
                onCommit = commitLive,
                modifier = Modifier.weight(0.56f),
            )
        }
    } else {
        Column(modifier.fillMaxWidth()) {
            SubtitlePreview(
                style = style,
                scene = scene,
                maxPreviewHeight = maxPreviewHeight,
                onCycleScene = { scene = scene.next() },
                modifier = Modifier.padding(horizontal = WpMetrics.ScreenMargin),
                fullWidth = compactPreview,
            )
            Spacer(Modifier.height(12.dp))
            ControlsColumn(
                style = style,
                scrollState = scrollState,
                onChange = handleChange,
                onCommit = commitLive,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * A single scroll for all the controls beneath or beside the preview.
 */
@Composable
private fun ControlsColumn(
    style: SubtitleStyle,
    scrollState: androidx.compose.foundation.ScrollState,
    onChange: (Boolean, (SubtitleStyle) -> SubtitleStyle) -> Unit,
    onCommit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().verticalScroll(scrollState)) {
        val active = style.matchingPreset()
        InsetGroup(header = if (active == null) "Template · Custom" else "Template") {
            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Segmented(
                    options = SubtitlePreset.All.map { preset ->
                        // "Contrast" fits four equal segments; the preset keeps its full name.
                        if (preset.id == "high_contrast") "Contrast" else preset.label
                    },
                    selected = SubtitlePreset.All.indexOfFirst { it.id == active?.id },
                    onSelect = { index ->
                        onChange(true, SubtitlePreset.All[index]::applyTo)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    trackColor = Wp.Pressed,
                    accent = true,
                )
            }
        }
        Spacer(Modifier.height(SectionGap))

        InsetGroup(header = "Type") {
            SliderSettingRow(
                label = "Size",
                valueLabel = "${(style.scale * 100).roundToInt()}%",
                value = style.scale,
                range = SubtitleStyle.MIN_SCALE..SubtitleStyle.MAX_SCALE,
                step = 0.05f,
                onValueChange = { onChange(false) { current -> current.copy(scale = it) } },
                onValueChangeFinished = onCommit,
            )
            GroupDivider()
            SegmentedSettingRow(
                label = "Font",
                options = SubtitleFont.entries.map { it.label },
                selected = style.font.ordinal,
                onSelect = { idx -> onChange(true) { it.copy(font = SubtitleFont.entries[idx]) } },
            )
            GroupDivider()
            SegmentedSettingRow(
                label = "Weight",
                options = SubtitleWeight.entries.map { it.label },
                selected = style.weight.ordinal,
                onSelect = { idx -> onChange(true) { it.copy(weight = SubtitleWeight.entries[idx]) } },
            )
        }
        Spacer(Modifier.height(SectionGap))

        InsetGroup(header = "Readability") {
            ColorSwatchRow(
                label = "Color",
                options = SubtitleColors.Text,
                selectedArgb = style.textColor,
                onSelect = { argb -> onChange(true) { it.copy(textColor = argb) } },
            )
            GroupDivider()
            SliderSettingRow(
                label = "Opacity",
                valueLabel = "${(style.textOpacity * 100).roundToInt()}%",
                value = style.textOpacity,
                range = SubtitleStyle.MIN_TEXT_OPACITY..1f,
                step = 0.05f,
                onValueChange = { onChange(false) { current -> current.copy(textOpacity = it) } },
                onValueChangeFinished = onCommit,
            )
            GroupDivider()
            SegmentedSettingRow(
                label = "Edge",
                options = SubtitleEdge.entries.map { it.label },
                selected = style.edge.ordinal,
                onSelect = { idx -> onChange(true) { it.copy(edge = SubtitleEdge.entries[idx]) } },
            )
        }
        Spacer(Modifier.height(SectionGap))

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
                onSelect = { idx -> onChange(true) { it.copy(background = SubtitleBackground.entries[idx]) } },
            )
            AnimatedVisibility(visible = style.background != SubtitleBackground.NONE) {
                Column {
                    GroupDivider()
                    ColorSwatchRow(
                        label = "Color",
                        options = SubtitleColors.Background,
                        selectedArgb = style.backgroundColor,
                        onSelect = { argb -> onChange(true) { it.copy(backgroundColor = argb) } },
                    )
                    GroupDivider()
                    SliderSettingRow(
                        label = "Opacity",
                        valueLabel = "${(style.backgroundOpacity * 100).roundToInt()}%",
                        value = style.backgroundOpacity,
                        range = SubtitleStyle.MIN_BG_OPACITY..1f,
                        step = 0.05f,
                        onValueChange = { onChange(false) { current -> current.copy(backgroundOpacity = it) } },
                        onValueChangeFinished = onCommit,
                    )
                }
            }
        }
        Spacer(Modifier.height(SectionGap))

        InsetGroup(header = "Placement") {
            SegmentedSettingRow(
                label = "Anchor",
                options = SubtitlePlacement.entries.map { it.label },
                selected = style.placement.ordinal,
                onSelect = { idx -> onChange(true) { it.copy(placement = SubtitlePlacement.entries[idx]) } },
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
                        onValueChange = { onChange(false) { current -> current.copy(marginFraction = it) } },
                        onValueChangeFinished = onCommit,
                    )
                }
            }
            GroupDivider()
            SegmentedSettingRow(
                label = "Alignment",
                options = SubtitleAlign.entries.map { it.label },
                selected = style.align.ordinal,
                onSelect = { idx -> onChange(true) { it.copy(align = SubtitleAlign.entries[idx]) } },
            )
        }
        Spacer(Modifier.height(SectionGap))

        InsetGroup(
            header = "Override",
            footer = "Use your appearance settings over the subtitle file’s own styling. These controls apply to text subtitles.",
        ) {
            SwitchRow(
                title = "Override embedded styles",
                checked = style.overrideEmbedded,
                onChange = { enabled -> onChange(true) { it.copy(overrideEmbedded = enabled) } },
            )
        }

        Spacer(Modifier.height(SectionGap))
        val isDefault = style.normalized() == SubtitleStyle()
        InsetGroup {
            GroupRow(
                onClick = if (isDefault) null else {
                    { onChange(true) { SubtitleStyle() } }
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
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun SubtitlePreview(
    style: SubtitleStyle,
    scene: PreviewScene,
    maxPreviewHeight: Dp,
    onCycleScene: () -> Unit,
    modifier: Modifier = Modifier,
    fullWidth: Boolean = false,
) {
    val sampleText = remember {
        SpannableString("Wait for me.\nThe sky is changing.").apply {
            setSpan(StyleSpan(Typeface.ITALIC), 0, 11, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(0xFFFFD60A.toInt()), length - 9, length - 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
    val sampleCues = remember(sampleText) {
        listOf(Cue.Builder().setText(sampleText).build())
    }
    val haptics = rememberHaptics()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val badgeAlign = if (style.placement == SubtitlePlacement.TOP) Alignment.BottomEnd else Alignment.TopEnd
    val frame = if (fullWidth) {
        Modifier.fillMaxWidth().height(maxPreviewHeight)
    } else {
        Modifier.heightIn(max = maxPreviewHeight).aspectRatio(16f / 9f)
    }

    Box(
        modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            frame
                .pressScale(pressed)
                .clip(WpGroupShape)
                .border(0.5.dp, Color.White.copy(alpha = 0.12f), WpGroupShape)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Button,
                    onClickLabel = "Change preview scene",
                ) {
                    haptics.tap()
                    onCycleScene()
                },
        ) {
            PreviewBackdrop(scene = scene, modifier = Modifier.fillMaxSize())
            // The sample line is the real style: font, weight, color, edge, box and placement.
            SubtitleOverlay(
                cues = sampleCues,
                style = style,
                minimumTextSize = if (fullWidth) 10.dp else 0.dp,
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

@Composable
private fun PreviewBackdrop(scene: PreviewScene, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        when (scene) {
            PreviewScene.MIXED -> {
                drawRect(Color(0xFF52637B))
                drawCircle(
                    color = Color(0xFFE7EEF7),
                    radius = size.minDimension * 0.105f,
                    center = Offset(size.width * 0.27f, size.height * 0.30f),
                )
                // Far ridge, then the darker ridge in front of it.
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
                drawRect(Color(0xFFE1E7EF))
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
                drawRect(Color(0xFF101319))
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
            modifier = Modifier.semantics {
                contentDescription = label
                stateDescription = valueLabel
            },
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
 * Color choices wrap when the panel is narrow so every swatch keeps a full-sized tap target.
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
        Spacer(Modifier.height(6.dp))
        BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
            val capacity = (maxWidth / WpMetrics.MinTouch).toInt().coerceAtLeast(1)
            val rows = (options.size + capacity - 1) / capacity
            val columns = (options.size + rows - 1) / rows
            Column(Modifier.fillMaxWidth()) {
                options.chunked(columns).forEach { colors ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        colors.forEach { option ->
                            val isSelected = option.argb == cleanSelected
                            val color = Color(option.argb)
                            val interaction = remember { MutableInteractionSource() }
                            val pressed by interaction.collectIsPressedAsState()
                            Box(
                                Modifier
                                    .size(WpMetrics.MinTouch)
                                    .semantics { contentDescription = "$label: ${option.label}" }
                                    .selectable(
                                        selected = isSelected,
                                        role = Role.RadioButton,
                                        interactionSource = interaction,
                                        indication = null,
                                    ) {
                                        haptics.tap()
                                        onSelect(option.argb)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                val ring = if (isSelected) Modifier.border(2.dp, Wp.Accent, CircleShape) else Modifier
                                Box(
                                    Modifier.size(36.dp).pressScale(pressed).then(ring),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(
                                        Modifier.size(28.dp).background(color, CircleShape)
                                            .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (isSelected) {
                                            Icon(
                                                WpIcons.Check,
                                                contentDescription = null,
                                                tint = if (color.luminance() > 0.45f) Color.Black else Color.White,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
