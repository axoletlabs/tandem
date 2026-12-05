@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.axolet.tandem.ui

import android.content.res.Configuration
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.axolet.tandem.data.MediaItem
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Single text entry point so the Inter scale is applied consistently. */
@Composable
fun WpText(
    text: String,
    style: TextStyle,
    color: Color = Wp.Label,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    textAlign: TextAlign? = null,
    letterSpacing: TextUnit = style.letterSpacing,
    minLines: Int = 1,
) {
    Text(
        text = text,
        modifier = modifier,
        color = color,
        style = style,
        maxLines = maxLines,
        minLines = minLines,
        overflow = overflow,
        textAlign = textAlign,
        letterSpacing = letterSpacing,
    )
}

/** Hairline separator between group rows, starting at the label inset. */
@Composable
fun GroupDivider(indent: Dp = 16.dp) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(start = indent)
            .height(0.5.dp)
            .background(Wp.Separator),
    )
}

/**
 * One inset-grouped card for an actual list or form. Rows come from [content]; interleave
 * [GroupDivider] calls between them, iOS style.
 */
@Composable
fun InsetGroup(
    modifier: Modifier = Modifier,
    header: String? = null,
    footer: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth().padding(horizontal = WpMetrics.ScreenMargin)) {
        if (header != null) {
            WpText(header, WpType.Sub, Wp.SecondaryLabel, Modifier.padding(start = 16.dp, bottom = 7.dp))
        }
        Column(Modifier.fillMaxWidth().clip(WpGroupShape).background(Wp.Group), content = content)
        if (footer != null) {
            WpText(footer, WpType.Sub, Wp.SecondaryLabel, Modifier.padding(start = 16.dp, top = 7.dp))
        }
    }
}

/**
 * A group row with iOS press behavior: instant graphite highlight, no ripple. Pass a null
 * [onClick] for static rows. Minimum height 52dp.
 */
@Composable
fun GroupRow(
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    contentPadding: Dp = 16.dp,
    pressedColor: Color = if (LocalRaisedSurface.current) Wp.PressedRaised else Wp.Pressed,
    content: @Composable RowScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = rememberHaptics()
    val background = if (pressed && onClick != null) pressedColor else Color.Transparent
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = WpMetrics.MinRowHeight)
            .background(background)
            .then(
                if (onClick != null) {
                    Modifier.clickable(interactionSource = interaction, indication = null) {
                        haptics.tap()
                        onClick()
                    }
                } else {
                    Modifier
                },
            )
            .padding(horizontal = contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** Large left-aligned page title, 34sp bold, in the 20dp screen margin. */
@Composable
fun LargeTitle(text: String, modifier: Modifier = Modifier) {
    WpText(text, WpType.LargeTitle, Wp.Label, modifier.padding(horizontal = WpMetrics.ScreenMargin))
}

/** Rail heading, 22sp semibold. */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    WpText(text, WpType.RailTitle, Wp.Label, modifier.padding(horizontal = WpMetrics.ScreenMargin))
}

/** Filled blue action, white 17sp semibold, min 50dp tall. */
@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = rememberHaptics()
    val color = when {
        !enabled -> Wp.Tertiary
        pressed -> Wp.AccentPressed
        else -> Wp.Accent
    }
    Box(
        modifier = modifier
            .pressScale(pressed && enabled)
            .heightIn(min = 50.dp)
            .clip(WpButtonShape)
            .background(color)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled) {
                haptics.confirm()
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        WpText(text, WpType.Title, Wp.Label, Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
    }
}

/** Quiet bordered action used for secondary choices next to a primary button. */
@Composable
fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = rememberHaptics()
    Box(
        modifier = modifier
            .pressScale(pressed)
            .heightIn(min = 50.dp)
            .clip(WpButtonShape)
            .background(if (pressed) Wp.Pressed else Wp.Group)
            .clickable(interactionSource = interaction, indication = null) {
                haptics.tap()
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        WpText(text, WpType.Title, Wp.Accent, Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
    }
}

/** Translucent circle with an icon, floating over art or video. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CircleIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    tint: Color = Wp.Label,
    tooltip: String? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = rememberHaptics()
    var tipTick by remember { mutableIntStateOf(0) }
    Box(
        modifier = modifier
            .pressScale(pressed, minScale = 0.9f)
            .size(size)
            .clip(CircleShape)
            .background(if (pressed) Wp.Tertiary else Wp.Scrim)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = {
                    haptics.tap()
                    onClick()
                },
                onLongClick = if (tooltip != null) {
                    {
                        haptics.tap()
                        tipTick++
                    }
                } else {
                    null
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(size * 0.52f))
        if (tooltip != null) HoldTooltip(tipTick, tooltip)
    }
}

/** Plain icon hit area, no background. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun IconButtonPlain(icon: ImageVector, contentDescription: String, tint: Color, onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 44.dp, glyph: Dp = 22.dp, tooltip: String? = null) {
    val haptics = rememberHaptics()
    var tipTick by remember { mutableIntStateOf(0) }
    Box(
        modifier = modifier
            .size(size)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
                onLongClick = if (tooltip != null) {
                    {
                        haptics.tap()
                        tipTick++
                    }
                } else {
                    null
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(glyph))
        if (tooltip != null) HoldTooltip(tipTick, tooltip)
    }
}

/**
 * A small graphite pill above a control, raised by a long-press and gone 1.6s later.
 * Call it inside the control's own Box so the pill anchors to that control and a parent
 * clip cannot cut it off: the popup lives in its own window.
 */
@Composable
fun HoldTooltip(tick: Int, text: String) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(tick) {
        if (tick == 0) return@LaunchedEffect
        visible = true
        delay(1600)
        visible = false
    }
    val alpha by animateFloatAsState(if (visible) 1f else 0f, tween(160), label = "Hold tooltip")
    if (alpha <= 0f) return
    val density = LocalDensity.current
    val margin = with(density) { 8.dp.roundToPx() }
    val gap = with(density) { 6.dp.roundToPx() }
    val position = remember(density) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset {
                val x = (anchorBounds.center.x - popupContentSize.width / 2)
                    .coerceIn(margin, (windowSize.width - popupContentSize.width - margin).coerceAtLeast(margin))
                // Above the control when there is room, otherwise just under it.
                val above = anchorBounds.top - popupContentSize.height - gap
                val y = if (above >= margin) above else anchorBounds.bottom + gap
                return IntOffset(x, y)
            }
        }
    }
    Popup(
        popupPositionProvider = position,
        properties = PopupProperties(focusable = false, dismissOnBackPress = false, dismissOnClickOutside = false),
    ) {
        Box(
            Modifier
                .graphicsLayer {
                    this.alpha = alpha
                    scaleX = 0.94f + 0.06f * alpha
                    scaleY = 0.94f + 0.06f * alpha
                }
                .shadow(10.dp, RoundedCornerShape(9.dp))
                .clip(RoundedCornerShape(9.dp))
                .background(Wp.Raised)
                .border(0.5.dp, Wp.Separator, RoundedCornerShape(9.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            WpText(text, WpType.Caption, Wp.Label, maxLines = 1)
        }
    }
}

/** Quiet indeterminate spinner drawn by hand — no Material chrome. */
@Composable
fun Spinner(size: Dp = 20.dp, color: Color = Wp.SecondaryLabel, strokeWidth: Dp = 2.dp, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "spinner")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart),
        label = "spinner-angle",
    )
    Canvas(modifier = modifier.size(size)) {
        val stroke = strokeWidth.toPx()
        drawArc(
            color = color,
            startAngle = angle,
            sweepAngle = 76f,
            useCenter = false,
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
    }
}

/** iOS-style switch, drawn by hand. Tap target is a 48dp-wide strip. */
@Composable
fun CupertinoSwitch(checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val knob by animateDpAsState(if (checked) 22.dp else 2.dp, label = "knob")
    val trackColor = if (checked) Wp.Accent else Wp.Tertiary
    val haptics = rememberHaptics()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        modifier = modifier
            .width(WpMetrics.MinTouch)
            .height(WpMetrics.MinTouch)
            .toggleable(
                value = checked,
                role = Role.Switch,
                interactionSource = interaction,
                indication = null,
            ) {
                haptics.tap()
                onChange(it)
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .pressScale(pressed)
                .width(51.dp)
                .height(31.dp)
                .clip(RoundedCornerShape(15.5.dp))
                .background(trackColor),
        ) {
            Box(
                Modifier
                    .offset(x = knob)
                    .size(27.dp)
                    .background(Wp.Label, CircleShape),
            )
        }
    }
}

/** iOS segmented control: graphite track, raised gray thumb, no caps. */
@Composable
fun Segmented(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    trackColor: Color = Wp.Group,
    /**
     * The accent language: the selected segment is the app's blue with a white label, the same
     * selection the preset chips use. Slightly taller and a step up in type so a mixed screen
     * (chips, tabs, control rows) reads as one control family rather than three.
     */
    accent: Boolean = false,
) {
    val haptics = rememberHaptics()
    BoxWithConstraints(
        modifier = modifier
            .height(if (accent) 36.dp else 34.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(trackColor),
    ) {
        val itemWidth = maxWidth / options.size
        if (selected in options.indices) {
            val thumbX by animateDpAsState(itemWidth * selected, label = "thumb")
            Box(
                Modifier
                    .offset(x = thumbX)
                    .width(itemWidth)
                    .fillMaxHeight()
                    .padding(2.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (accent) Wp.Accent else Color(0xFF636366)),
            )
        }
        Row(Modifier.fillMaxSize().selectableGroup()) {
            options.forEachIndexed { index, option ->
                val interaction = remember { MutableInteractionSource() }
                val pressed by interaction.collectIsPressedAsState()
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .selectable(
                            selected = index == selected,
                            role = Role.RadioButton,
                            interactionSource = interaction,
                            indication = null,
                        ) {
                            haptics.tap()
                            onSelect(index)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    WpText(
                        option,
                        if (accent) WpType.SubMedium else WpType.Caption,
                        if (index == selected) Wp.Label else Wp.SecondaryLabel,
                        Modifier.pressScale(pressed),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Hand-drawn Cupertino slider: 4dp rounded track with Accent active fill and a white circular
 * thumb. Supports both tap-to-jump and smooth horizontal dragging without stealing vertical scroll.
 */
@Composable
fun CupertinoSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onValueChangeFinished: () -> Unit = {},
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    step: Float = 0f,
) {
    val density = LocalDensity.current
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(1e-6f)
    val currentFraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    var widthPx by remember { mutableFloatStateOf(1f) }
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val latestValueChange = rememberUpdatedState(onValueChange)
    val latestFinished = rememberUpdatedState(onValueChangeFinished)
    val latestSpan = rememberUpdatedState(span)
    val latestStart = rememberUpdatedState(valueRange.start)
    val latestEnd = rememberUpdatedState(valueRange.endInclusive)
    val latestStep = rememberUpdatedState(step)
    val latestFraction = rememberUpdatedState(currentFraction)
    val haptics = rememberHaptics()
    var lastEmitted by remember { mutableFloatStateOf(value) }
    if (!dragging) lastEmitted = value

    val padPx = with(density) { 12.dp.toPx() }

    fun emitValue(value: Float): Boolean {
        val raw = value.coerceIn(latestStart.value, latestEnd.value)
        val snapped = if (latestStep.value > 0f) {
            val s = latestStep.value
            val count = kotlin.math.round((raw - latestStart.value) / s)
            (latestStart.value + count * s).coerceIn(latestStart.value, latestEnd.value)
        } else {
            raw
        }
        if (kotlin.math.abs(snapped - lastEmitted) <= 1e-4f) return false
        if (latestStep.value > 0f) haptics.tap()
        lastEmitted = snapped
        latestValueChange.value(snapped)
        return true
    }

    fun emitAt(x: Float) {
        val usable = (widthPx - padPx * 2f).coerceAtLeast(1f)
        val fraction = ((x - padPx) / usable).coerceIn(0f, 1f)
        emitValue(latestStart.value + fraction * latestSpan.value)
    }

    val thumbRadius by animateDpAsState(if (dragging) 12.dp else 10.dp, label = "slider-thumb")
    val dragState = rememberDraggableState { delta ->
        dragX = (dragX + delta).coerceIn(0f, widthPx)
        emitAt(dragX)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(36.dp)
            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
            .semantics {
                val steps = if (step > 0f) ((span / step).roundToInt() - 1).coerceAtLeast(0) else 0
                progressBarRangeInfo = ProgressBarRangeInfo(value, valueRange, steps)
                setProgress { requested ->
                    emitValue(requested).also { changed -> if (changed) latestFinished.value() }
                }
            }
            .pointerInput(valueRange, step, padPx) {
                detectTapGestures { offset ->
                    emitAt(offset.x)
                    latestFinished.value()
                }
            }
            .draggable(
                state = dragState,
                orientation = Orientation.Horizontal,
                onDragStarted = { startOffset ->
                    dragging = true
                    dragX = startOffset.x.coerceIn(0f, widthPx)
                    emitAt(dragX)
                },
                onDragStopped = {
                    dragging = false
                    latestFinished.value()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxWidth().height(26.dp)) {
            val radiusPx = thumbRadius.toPx()
            val trackStart = padPx
            val trackEnd = (size.width - padPx).coerceAtLeast(trackStart + 1f)
            val centerY = size.height / 2f
            val stroke = 4.dp.toPx()
            val fillEnd = trackStart + (trackEnd - trackStart) * latestFraction.value
            drawLine(
                color = Wp.Tertiary,
                start = androidx.compose.ui.geometry.Offset(trackStart, centerY),
                end = androidx.compose.ui.geometry.Offset(trackEnd, centerY),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = Wp.Accent,
                start = androidx.compose.ui.geometry.Offset(trackStart, centerY),
                end = androidx.compose.ui.geometry.Offset(fillEnd, centerY),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
            drawCircle(
                color = Color(0x40000000),
                radius = radiusPx + 0.75.dp.toPx(),
                center = androidx.compose.ui.geometry.Offset(fillEnd, centerY + 1.dp.toPx()),
            )
            drawCircle(
                color = Wp.Label,
                radius = radiusPx,
                center = androidx.compose.ui.geometry.Offset(fillEnd, centerY),
            )
        }
    }
}

/**
 * Text field with no chrome; callers draw the container.
 *
 * [contentType] is what makes Android autofill and password managers see the field for what it
 * is. Compose exposes autofill through semantics, so a field without it is invisible to the
 * suggestions strip even though it is an email or password box.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun PlainTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    style: TextStyle = WpType.Body,
    textColor: Color = Wp.Label,
    placeholderColor: Color = Wp.SecondaryLabel,
    singleLine: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Done,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    alignment: TextAlign = TextAlign.Start,
    enabled: Boolean = true,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    contentType: ContentType? = null,
    autoCorrectEnabled: Boolean? = null,
) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = if (contentType == null) {
            modifier
        } else {
            modifier.semantics { this.contentType = contentType }
        },
        enabled = enabled,
        textStyle = style.copy(color = textColor, textAlign = alignment),
        cursorBrush = SolidColor(Wp.Accent),
        singleLine = singleLine,
        visualTransformation = visualTransformation,
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboardType,
            imeAction = imeAction,
            autoCorrectEnabled = autoCorrectEnabled,
        ),
        keyboardActions = keyboardActions,
        decorationBox = { inner ->
            if (placeholder != null && value.isEmpty()) {
                WpText(placeholder, style, placeholderColor, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = alignment)
            }
            inner()
        },
    )
}

/**
 * Field that keeps its edits local but can no longer lose them: it commits on IME Done, on
 * focus loss, when the composable leaves composition (tab switch), and after a short typing
 * pause. [ellipsize] renders a compact single-line value while unfocused so long URLs do not
 * look clipped and broken.
 */
@Composable
fun CommitTextField(
    value: String,
    onCommit: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    style: TextStyle = WpType.Body,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Done,
    alignment: TextAlign = TextAlign.Start,
    ellipsize: Boolean = false,
) {
    var draft by remember(value) { mutableStateOf(value) }
    var focused by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val latestDraft = rememberUpdatedState(draft)
    val latestValue = rememberUpdatedState(value)
    val latestCommit = rememberUpdatedState(onCommit)

    fun commit() {
        if (latestDraft.value != latestValue.value) {
            latestCommit.value(latestDraft.value)
            saved = true
        }
    }

    // Debounced save while typing: losing the screen or the process cannot discard the edit.
    LaunchedEffect(draft, focused) {
        if (!focused) return@LaunchedEffect
        delay(600)
        commit()
    }
    // A commit flashes a thin accent line, so an auto-saved field still shows it worked.
    LaunchedEffect(saved) {
        if (saved) {
            delay(1200)
            saved = false
        }
    }
    DisposableEffect(Unit) { onDispose { commit() } }

    Box(modifier) {
        PlainTextField(
            value = draft,
            onValueChange = { draft = it },
            modifier = Modifier
                .fillMaxWidth()
                .onFocusEvent { state: FocusState ->
                    if (state.isFocused) {
                        focused = true
                    } else if (!state.hasFocus) {
                        focused = false
                        commit()
                    }
                },
            placeholder = placeholder,
            style = style,
            // Keep the real field for hit testing and caret placement, but show the compact
            // ellipsized value while it is not being edited.
            textColor = if (ellipsize && !focused) Color.Transparent else Wp.Label,
            singleLine = true,
            keyboardType = keyboardType,
            imeAction = imeAction,
            keyboardActions = KeyboardActions(onDone = {
                commit()
                focusManager.clearFocus()
            }),
            alignment = alignment,
        )
        if (ellipsize && !focused && draft.isNotEmpty()) {
            WpText(
                draft,
                style,
                Wp.Label,
                Modifier.fillMaxWidth(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = alignment,
            )
        }
        if (saved) {
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(Wp.Accent),
            )
        }
    }
}

/** Search field: graphite rounded track, magnifier, iOS placeholder and clear affordance. */
@Composable
fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "Search",
    focusRequester: FocusRequester? = null,
    onSubmit: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(38.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(Wp.Group)
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(WpIcons.Search, contentDescription = null, tint = Wp.SecondaryLabel, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(7.dp))
        PlainTextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = placeholder,
            style = WpType.Body,
            imeAction = ImeAction.Search,
            autoCorrectEnabled = false,
            keyboardActions = onSubmit?.let { submit -> KeyboardActions(onSearch = { submit() }) }
                ?: KeyboardActions.Default,
            modifier = Modifier
                .weight(1f)
                .then(
                    if (focusRequester != null) {
                        Modifier.focusRequester(focusRequester)
                    } else {
                        Modifier
                    },
                ),
        )
        if (value.isNotEmpty()) {
            Box(
                Modifier
                    .size(width = 30.dp, height = 38.dp)
                    .clickableNoRipple { onValueChange("") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(WpIcons.Xmark, contentDescription = "Clear search", tint = Wp.SecondaryLabel, modifier = Modifier.size(15.dp))
            }
        }
    }
}

/** Poster or still image with graphite placeholder while it loads. */
@Composable
fun Poster(
    url: String?,
    modifier: Modifier = Modifier,
    shape: Shape = WpPosterShape,
    contentDescription: String? = null,
    fadeIn: Boolean = true,
    progress: Float? = null,
) {
    val frame = modifier.clip(shape).background(Wp.Group)
    val artwork = if (progress == null) frame else frame.drawWithContent {
        drawContent()
        val height = 3.dp.toPx()
        val y = size.height - height
        val width = size.width * progress.coerceIn(0.02f, 1f)
        val start = if (layoutDirection == LayoutDirection.Rtl) size.width - width else 0f
        drawRect(Wp.Tertiary, topLeft = Offset(0f, y), size = Size(size.width, height))
        drawRect(Wp.Accent, topLeft = Offset(start, y), size = Size(width, height))
    }
    var failed by remember(url) { mutableStateOf(false) }
    if (url.isNullOrBlank() || failed) {
        Box(
            artwork.semantics {
                contentDescription?.let { this.contentDescription = it }
                stateDescription = "Artwork unavailable"
            },
            contentAlignment = Alignment.Center,
        ) {
            Icon(WpIcons.Photo, contentDescription = null, tint = Wp.SecondaryLabel, modifier = Modifier.size(28.dp))
        }
        return
    }

    val context = LocalContext.current
    val request = remember(context, url, fadeIn) {
        ImageRequest.Builder(context).data(url).apply {
            if (!fadeIn) crossfade(false)
        }.build()
    }
    var loaded by remember(url) { mutableStateOf(false) }
    AsyncImage(
        model = request,
        imageLoader = SingletonImageLoader.get(context),
        contentDescription = contentDescription,
        modifier = artwork.semantics { stateDescription = if (loaded) "Artwork loaded" else "Artwork loading" },
        contentScale = ContentScale.Crop,
        onSuccess = { loaded = true },
        onError = { failed = true },
    )
}

/** Search poster with room for a title and its subtitle on separate lines. */
@Composable
fun PosterCell(item: MediaItem, onClick: () -> Unit, modifier: Modifier = Modifier, showName: Boolean = true) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = rememberHaptics()
    Column(
        modifier = modifier
            .pressScale(pressed, minScale = 0.96f)
            .clickable(interactionSource = interaction, indication = null) {
                haptics.tap()
                onClick()
            },
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f)) {
            Poster(item.poster, Modifier.fillMaxSize(), contentDescription = item.name)
            // iOS dims art on touch; the poster itself is opaque, so dim it from above.
            if (pressed) {
                Box(Modifier.matchParentSize().clip(WpPosterShape).background(Wp.Scrim))
            }
        }
        if (showName) {
            Spacer(Modifier.height(7.dp))
            WpText(item.name, WpType.Micro, Wp.Label, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Centered explanation with one blue action underneath, for empty or failed states. */
@Composable
fun StateMessage(
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = WpMetrics.ScreenMargin, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        WpText(message, WpType.Sub, Wp.SecondaryLabel, textAlign = TextAlign.Center)
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(14.dp))
            Box(
                Modifier
                    .heightIn(min = WpMetrics.MinTouch)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onAction,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                WpText(actionLabel, WpType.Title, Wp.Accent)
            }
        }
    }
}

/** Small handle at the top of a sheet. */
@Composable
fun SheetHandle() {
    Box(
        Modifier
            .padding(vertical = 6.dp)
            .size(width = 36.dp, height = 5.dp)
            .background(Wp.Tertiary, RoundedCornerShape(2.5.dp)),
    )
}

/**
 * Centered sheet title with a Done button on the right. Every sheet carries a visible exit, so a
 * sheet can never trap the user behind a swipe gesture the panel has swallowed.
 */
@Composable
fun SheetTitleRow(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    Box(modifier.fillMaxWidth().padding(start = 6.dp)) {
        WpText(
            title,
            WpType.Title,
            Wp.Label,
            Modifier.align(Alignment.Center).padding(horizontal = 64.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (onBack != null) {
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .size(WpMetrics.MinTouch)
                    .clickableNoRipple(onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(WpIcons.ChevronLeft, contentDescription = "Back", tint = Wp.Accent, modifier = Modifier.size(20.dp))
            }
        }
        // "Done" ends on the rail the group values use; its 48dp hit area grows left into the
        // title's breathing room instead of hanging off the sheet's edge.
        Box(
            Modifier
                .align(Alignment.CenterEnd)
                .padding(end = WpMetrics.GroupTextInset)
                .heightIn(min = WpMetrics.MinTouch)
                .widthIn(min = WpMetrics.MinTouch)
                .clickableNoRipple(onDismiss),
            contentAlignment = Alignment.CenterEnd,
        ) {
            WpText("Done", WpType.SubMedium, Wp.Accent)
        }
    }
}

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

@Composable
internal fun useLandscapeSidePanel(): Boolean =
    LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

/** A raised bottom sheet in portrait and a trailing panel in landscape. */
@Composable
internal fun WpSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    /** False for a step the user must complete: swipe, scrim tap and back cannot close it. */
    dismissible: Boolean = true,
    /**
     * False draws the sheet inside the current window instead of opening a dialog.
     * The player uses that so no second window can take focus and bring the system bars back
     * while a film is playing.
     */
    modal: Boolean = true,
    /** Keep native content, such as a trailer WebView, attached when its dialog rotates. */
    retainContentOnRotation: Boolean = false,
    onBackToParent: (() -> Unit)? = null,
    content: @Composable ColumnScope.(SheetDismiss) -> Unit,
) {
    val sidePanel = useLandscapeSidePanel()
    val density = LocalDensity.current
    val containerHeightPx = LocalWindowInfo.current.containerSize.height
    val safeTop = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val windowHeightDp = if (containerHeightPx > 0) {
        with(density) { containerHeightPx.toDp() }
    } else {
        LocalConfiguration.current.screenHeightDp.dp + safeTop + navBottom
    }
    if (!modal || sidePanel || retainContentOnRotation) {
        val overlay: @Composable () -> Unit = {
            SheetOverlay(
                onDismiss = onDismiss,
                dismissible = dismissible,
                windowHeightDp = windowHeightDp,
                safeTop = safeTop,
                modifier = modifier,
                sidePanel = sidePanel,
                onBack = onBackToParent,
                content = content,
            )
        }
        if (modal) {
            Dialog(
                onDismissRequest = {},
                properties = DialogProperties(
                    dismissOnBackPress = false,
                    dismissOnClickOutside = false,
                    usePlatformDefaultWidth = false,
                    decorFitsSystemWindows = false,
                ),
            ) {
                val window = (LocalView.current.parent as? DialogWindowProvider)?.window
                DisposableEffect(window) {
                    window?.setDimAmount(0f)
                    onDispose { }
                }
                DialogBackDispatcher(overlay)
            }
        } else {
            overlay()
        }
        return
    }
    // Keep modal sheets cleanly below the status bar with iOS-like breathing room above the handle.
    val maxContentHeight = (windowHeightDp - safeTop - navBottom - 17.dp - 16.dp).coerceAtLeast(240.dp)
    val scope = rememberCoroutineScope()
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    val backPreview = remember { Animatable(0f) }
    var pendingClose by remember { mutableStateOf<(() -> Unit)?>(null) }
    var finished by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { value ->
            dismissible || pendingClose != null || value != androidx.compose.material3.SheetValue.Hidden
        },
    )
    val finish = {
        if (!finished && !sheetState.isVisible) {
            finished = true
            (pendingClose ?: latestOnDismiss)()
        }
    }
    val sheet = SheetDismiss(onDismiss = { latestOnDismiss() }, isSidePanel = false) { action ->
        if (pendingClose == null && !finished) {
            pendingClose = action
            scope.launch {
                sheetState.hide()
                finish()
            }
        }
    }
    ModalBottomSheet(
        onDismissRequest = finish,
        // A second tap or drag on the panel must not interrupt a confirmed action in flight.
        modifier = modifier.graphicsLayer {
            val progress = backPreview.value
            // Material places the sheet below this modifier. Use its visible bottom as the pivot.
            if (progress > 0f && size.height > 0f) {
                transformOrigin = TransformOrigin(0.5f, 1f + sheetState.requireOffset() / size.height)
            }
            scaleX = 1f - 0.06f * progress
            scaleY = 1f - 0.04f * progress
            translationY = size.height * 0.08f * progress
        }.then(if (pendingClose != null) Modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                }
            }
        } else Modifier),
        sheetState = sheetState,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = false),
        shape = WpSheetShape,
        containerColor = Wp.Raised,
        contentColor = Wp.Label,
        dragHandle = { SheetHandle() },
        content = {
            DialogBackDispatcher {
                SheetBack(dismissible, backPreview, onBackToParent) {
                    if (pendingClose == null && !finished) sheet.close()
                }
            }
            Column(Modifier.fillMaxWidth().heightIn(max = maxContentHeight)) {
                CompositionLocalProvider(LocalRaisedSurface provides true) { content(sheet) }
            }
        },
    )
}

internal fun sidePanelWidth(windowWidth: Dp): Dp = minOf(windowWidth * 0.55f, 388.dp)

@Composable
private fun SheetOverlay(
    onDismiss: () -> Unit,
    dismissible: Boolean,
    windowHeightDp: Dp,
    safeTop: Dp,
    modifier: Modifier,
    sidePanel: Boolean,
    onBack: (() -> Unit)?,
    content: @Composable ColumnScope.(SheetDismiss) -> Unit,
) {
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    var pendingClose by remember { mutableStateOf<(() -> Unit)?>(null) }
    val sheet = SheetDismiss(onDismiss = { latestOnDismiss() }, isSidePanel = sidePanel) { action ->
        if (pendingClose == null) pendingClose = action
    }
    val hiddenFraction = remember { Animatable(1f) }
    val backPreview = remember { Animatable(0f) }
    var bottomDrag by remember(sidePanel) { mutableFloatStateOf(0f) }
    val dismissDistance = with(LocalDensity.current) { 56.dp.toPx() }
    LaunchedEffect(pendingClose) {
        val action = pendingClose
        hiddenFraction.animateTo(
            targetValue = if (action == null) 0f else 1f,
            animationSpec = tween(300, easing = FastOutSlowInEasing),
        )
        action?.invoke()
    }
    SheetBack(dismissible, backPreview, onBack.takeIf { pendingClose == null }) {
        if (pendingClose == null) sheet.close()
    }

    val maxHeight = minOf(
        windowHeightDp * 0.92f,
        (windowHeightDp - safeTop - 16.dp).coerceAtLeast(240.dp),
    )
    BoxWithConstraints(Modifier.fillMaxSize().zIndex(2f)) {
        val panelLayout = if (sidePanel) {
            Modifier.align(Alignment.CenterEnd).width(sidePanelWidth(maxWidth)).fillMaxHeight()
        } else {
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = maxHeight)
        }
        val shape = if (sidePanel) {
            RoundedCornerShape(topStart = WpMetrics.GroupCorner, bottomStart = WpMetrics.GroupCorner)
        } else {
            WpSheetShape
        }
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = (1f - hiddenFraction.value) * (1f - 0.38f * backPreview.value) }
                .background(Color.Black.copy(alpha = if (sidePanel) 0.24f else 0.60f))
                .then(if (dismissible) Modifier.clickableNoRipple(sheet::close) else Modifier),
        )
        Column(
            modifier
                .then(panelLayout)
                .graphicsLayer {
                    val hidden = hiddenFraction.value
                    val offset = hidden + (1f - hidden) * 0.24f * backPreview.value
                    if (sidePanel) {
                        translationX = size.width * offset
                    } else {
                        translationY = size.height * offset + bottomDrag * (1f - offset)
                    }
                }
                .clip(shape)
                .background(Wp.Raised)
                // Swallow taps on the panel so the video behind it never toggles controls.
                .pointerInput(Unit) { detectTapGestures {} }
                .then(
                    if (sidePanel) {
                        Modifier.windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.End + WindowInsetsSides.Vertical),
                        )
                    } else {
                        Modifier.navigationBarsPadding()
                    },
                )
                .padding(top = if (sidePanel) 4.dp else 0.dp, bottom = 6.dp),
        ) {
            // The handle is part of the panel, so it is centered here rather than relying on the
            // Material sheet's own dragHandle slot, which the in-window variant does not use.
            if (!sidePanel) {
                Box(
                    Modifier.fillMaxWidth().draggable(
                        state = rememberDraggableState { delta ->
                            bottomDrag = (bottomDrag + delta).coerceAtLeast(0f)
                        },
                        orientation = Orientation.Vertical,
                        enabled = dismissible && pendingClose == null,
                        onDragStopped = {
                            if (bottomDrag >= dismissDistance) sheet.close() else bottomDrag = 0f
                        },
                    ),
                    contentAlignment = Alignment.Center,
                ) { SheetHandle() }
            }
            CompositionLocalProvider(LocalRaisedSurface provides true) { content(sheet) }
        }
    }
}

@Composable
private fun SheetBack(
    enabled: Boolean,
    preview: Animatable<Float, AnimationVector1D>,
    onBackToParent: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val reset: suspend () -> Unit = {
        preview.animateTo(0f, tween(180, easing = FastOutSlowInEasing))
    }
    GestureBack(
        enabled = enabled,
        onProgress = { preview.snapTo(it) },
        onCancel = reset,
        onCommit = {
            if (onBackToParent == null) {
                onDismiss()
            } else {
                onBackToParent()
                reset()
            }
        },
    )
}

/** Row used inside a group as a radio choice: label + subline + blue check. */
@Composable
fun RadioRow(title: String, subline: String?, selected: Boolean, onClick: () -> Unit) {
    GroupRow(onClick = onClick) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            WpText(title, WpType.Body, Wp.Label)
            if (subline != null) {
                WpText(subline, WpType.Sub, Wp.SecondaryLabel, Modifier.padding(top = 1.dp))
            }
        }
        if (selected) {
            Icon(WpIcons.Check, contentDescription = "Selected", tint = Wp.Accent, modifier = Modifier.size(20.dp))
        }
    }
}

/** Group row with a trailing hand-drawn switch. */
@Composable
fun SwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    GroupRow(onClick = { onChange(!checked) }) {
        WpText(title, WpType.Body, Wp.Label, Modifier.weight(1f))
        CupertinoSwitch(checked = checked, onChange = onChange)
    }
}
