@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.axolet.cinepair.ui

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalConfiguration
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

/** Modal sheet opened from Settings. */
@Composable
fun SubtitleAppearanceSheet(
    style: SubtitleStyle,
    onChange: (SubtitleStyle, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    WpSheet(onDismiss = onDismiss) {
        SubtitleCustomizerBody(
            style = style,
            onChange = onChange,
            onDismiss = onDismiss,
        )
    }
}

/**
 * Reusable customizer body shared between the Settings modal sheet and the in-player track sheet
 * (where it replaces the track list in place with a Back chevron so system bars stay hidden).
 */
@Composable
fun SubtitleCustomizerBody(
    style: SubtitleStyle,
    onChange: (SubtitleStyle, Boolean) -> Unit,
    onDismiss: () -> Unit,
    onBack: (() -> Unit)? = null,
) {
    val latestStyle = rememberUpdatedState(style)
    val latestOnChange = rememberUpdatedState(onChange)
    var dirty by remember { mutableStateOf(false) }
    val handleChange: (SubtitleStyle, Boolean) -> Unit = { next, persist ->
        dirty = !persist
        onChange(next, persist)
    }
    DisposableEffect(Unit) {
        onDispose {
            if (dirty) latestOnChange.value(latestStyle.value, true)
        }
    }

    var scene by remember { mutableStateOf(PreviewScene.MIXED) }
    val config = LocalConfiguration.current
    val isLandscape = config.screenWidthDp > config.screenHeightDp && config.screenHeightDp < 540

    Column(Modifier.fillMaxWidth()) {
        SheetTitleRow("Subtitle appearance", onDismiss = onDismiss, onBack = onBack)
        if (isLandscape) {
            Row(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                PreviewAndPresets(
                    style = style,
                    scene = scene,
                    onCycleScene = { scene = scene.next() },
                    onSelectPreset = { preset -> handleChange(preset.applyTo(style), true) },
                    horizontalPadding = 0.dp,
                    modifier = Modifier
                        .weight(0.45f)
                        .padding(start = WpMetrics.ScreenMargin, top = 2.dp, bottom = 12.dp),
                )
                Column(
                    Modifier
                        .weight(0.55f)
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 12.dp),
                ) {
                    SubtitleControlGroups(style = style, onChange = handleChange)
                    Spacer(Modifier.navigationBarsPadding().height(8.dp))
                }
            }
        } else {
            PreviewAndPresets(
                style = style,
                scene = scene,
                onCycleScene = { scene = scene.next() },
                onSelectPreset = { preset -> handleChange(preset.applyTo(style), true) },
                horizontalPadding = WpMetrics.ScreenMargin,
            )
            Spacer(Modifier.height(12.dp))
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
            ) {
                SubtitleControlGroups(style = style, onChange = handleChange)
                Spacer(Modifier.navigationBarsPadding().height(14.dp))
            }
        }
    }
}

@Composable
private fun PreviewAndPresets(
    style: SubtitleStyle,
    scene: PreviewScene,
    onCycleScene: () -> Unit,
    onSelectPreset: (SubtitlePreset) -> Unit,
    horizontalPadding: Dp,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        SubtitlePreview(
            style = style,
            scene = scene,
            onCycleScene = onCycleScene,
            modifier = Modifier.padding(horizontal = horizontalPadding),
        )
        Spacer(Modifier.height(10.dp))
        PresetStrip(
            style = style,
            horizontalPadding = horizontalPadding,
            onSelect = onSelectPreset,
        )
    }
}

@Composable
private fun SubtitlePreview(
    style: SubtitleStyle,
    scene: PreviewScene,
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
        modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(WpGroupShape)
            .border(0.5.dp, Color.White.copy(alpha = 0.12f), WpGroupShape)
            .clickableNoRipple {
                haptics.tap()
                onCycleScene()
            },
    ) {
        PreviewBackdrop(scene = scene, modifier = Modifier.fillMaxSize())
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

@Composable
private fun PreviewBackdrop(scene: PreviewScene, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        when (scene) {
            PreviewScene.MIXED -> {
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color(0xFF9AA7B8),
                        0.48f to Color(0xFF5D6A7D),
                        0.72f to Color(0xFF343B47),
                        1f to Color(0xFF232831),
                    ),
                )
                val hill = Path().apply {
                    moveTo(0f, size.height * 0.68f)
                    cubicTo(
                        size.width * 0.28f, size.height * 0.56f,
                        size.width * 0.62f, size.height * 0.74f,
                        size.width, size.height * 0.60f,
                    )
                    lineTo(size.width, size.height)
                    lineTo(0f, size.height)
                    close()
                }
                drawPath(hill, color = Color(0xFF2A303B))
                drawCircle(
                    color = Color(0x33FFFFFF),
                    radius = size.minDimension * 0.16f,
                    center = Offset(size.width * 0.24f, size.height * 0.28f),
                )
            }
            PreviewScene.BRIGHT -> {
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color(0xFFD6DDE6),
                        0.6f to Color(0xFFB5C0CD),
                        1f to Color(0xFF8C97A6),
                    ),
                )
            }
            PreviewScene.DARK -> {
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color(0xFF1A1C22),
                        0.55f to Color(0xFF111216),
                        1f to Color(0xFF08090B),
                    ),
                )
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
                    .heightIn(min = 34.dp)
                    .clip(RoundedCornerShape(17.dp))
                    .background(
                        when {
                            selected -> Wp.Accent
                            pressed -> Wp.PressedRaised
                            else -> Wp.Group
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
private fun SubtitleControlGroups(
    style: SubtitleStyle,
    onChange: (SubtitleStyle, Boolean) -> Unit,
) {
    InsetGroup(header = "Text") {
        SliderSettingRow(
            label = "Size",
            valueLabel = "${(style.scale * 100).roundToInt()}%",
            value = style.scale,
            range = SubtitleStyle.MIN_SCALE..SubtitleStyle.MAX_SCALE,
            step = 0.05f,
            onValueChange = { onChange(style.copy(scale = it), false) },
            onValueChangeFinished = { onChange(style, true) },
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
        GroupDivider()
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
            onValueChange = { onChange(style.copy(textOpacity = it), false) },
            onValueChangeFinished = { onChange(style, true) },
        )
        GroupDivider()
        SegmentedSettingRow(
            label = "Edge",
            options = SubtitleEdge.entries.map { it.label },
            selected = style.edge.ordinal,
            onSelect = { idx -> onChange(style.copy(edge = SubtitleEdge.entries[idx]), true) },
        )
    }

    Spacer(Modifier.height(16.dp))

    InsetGroup(header = "Background") {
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
                    onValueChange = { onChange(style.copy(backgroundOpacity = it), false) },
                    onValueChangeFinished = { onChange(style, true) },
                )
            }
        }
    }

    Spacer(Modifier.height(16.dp))

    InsetGroup(header = "Placement") {
        SegmentedSettingRow(
            label = "Position",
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
                    onValueChange = { onChange(style.copy(marginFraction = it), false) },
                    onValueChangeFinished = { onChange(style, true) },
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

    Spacer(Modifier.height(16.dp))

    InsetGroup(
        footer = "Applies your look even when a subtitle file sets its own font, color, or position.",
    ) {
        SwitchRow(
            title = "Override video styling",
            checked = style.overrideEmbedded,
            onChange = { onChange(style.copy(overrideEmbedded = it), true) },
        )
    }

    Spacer(Modifier.height(16.dp))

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
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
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
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp)) {
        WpText(label, WpType.Body, Wp.Label)
        Spacer(Modifier.height(9.dp))
        Segmented(
            options = options,
            selected = selected,
            onSelect = onSelect,
            modifier = Modifier.fillMaxWidth(),
            trackColor = Wp.Pressed,
        )
    }
}

@Composable
private fun ColorSwatchRow(
    label: String,
    options: List<SubtitleColorOption>,
    selectedArgb: Long,
    onSelect: (Long) -> Unit,
) {
    val haptics = rememberHaptics()
    val cleanSelected = (selectedArgb and 0x00FFFFFFL) or 0xFF000000L
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp)) {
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
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            options.forEach { option ->
                val isSelected = option.argb == cleanSelected
                Box(
                    Modifier
                        .size(44.dp)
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
                    if (isSelected) {
                        Box(
                            Modifier
                                .size(36.dp)
                                .border(2.dp, Wp.Accent, CircleShape)
                                .padding(3.dp)
                                .clip(CircleShape)
                                .background(Color(option.argb)),
                        )
                    } else {
                        Box(
                            Modifier
                                .size(30.dp)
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
