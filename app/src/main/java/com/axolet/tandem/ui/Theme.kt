package com.axolet.tandem.ui

import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import android.view.View
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.axolet.tandem.R
import kotlin.math.min

/**
 * Cupertino dark inset-grouped tokens. One source of truth: Night canvas, graphite groups,
 * hairline separators, a single Blue accent, Inter for SF-like proportions.
 *
 * Canvas, Label and Accent are the brand kit's Night, Mist and Blue (the Weave mark). The
 * graphite steps between them are not in the kit; they sit on the same Night-to-Mist line.
 */
object Wp {
    val Canvas = Color(0xFF0B0B0C)
    val Group = Color(0xFF1C1C1E)
    val Raised = Color(0xFF2C2C2E)
    /** Row highlight while pressed, inside a group. */
    val Pressed = Color(0xFF2C2C2E)
    /** Row highlight while pressed, on a raised sheet (whose rest color equals Pressed). */
    val PressedRaised = Color(0xFF3A3A3C)
    /** Quiet tertiary gray for handles and empty controls. */
    val Tertiary = Color(0xFF48484A)
    val SecondaryLabel = Color(0xFF98989F)
    val Separator = Color(0xFF38383A)
    val Label = Color(0xFFE6E6EA)
    val Accent = Color(0xFF409CFF)
    /** Accent, dimmed while pressed: the accent's own blue scaled to 80%. */
    val AccentPressed = Color(0xFF337DCC)
    /**
     * Text and icons on a filled accent. Blue is a light colour: Mist on it is 2.3:1 and white
     * 2.8:1, where Night is 6.9:1. The kit pairs the two the same way, Blue on Night.
     */
    val OnAccent = Color(0xFF0B0B0C)
    /** Reserved for actionable failures only. */
    val Red = Color(0xFFFF453A)

    /** Translucent black for circles floating over art or video. */
    val Scrim = Color(0x66000000)
    /** Near-opaque canvas for the tab bar over scrolling content. */
    val Chrome = Color(0xF20B0B0C)
}

/** Inter, bundled at res/font, covering the weights the type scale uses. */
val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)

/**
 * Type scale: large left-aligned titles, quiet body, no all-caps
 * decoration anywhere.
 */
object WpType {
    val LargeTitle = TextStyle(
        fontFamily = Inter,
        fontWeight = FontWeight.Bold,
        fontSize = 34.sp,
        lineHeight = 41.sp,
        letterSpacing = (-0.4).sp,
    )
    val RailTitle = TextStyle(
        fontFamily = Inter,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 27.sp,
        letterSpacing = (-0.2).sp,
    )
    val Title = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 22.sp)
    val Body = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 17.sp, lineHeight = 22.sp)
    val Sub = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 20.sp)
    val SubMedium = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 20.sp)
    val Micro = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 17.sp)
    val Caption = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 14.sp)
}

/**
 * Ten-foot typography mapping for TV mode: keeps the exact Inter weights and Night/Mist hierarchy
 * while ensuring no label drops below 16sp and body/rail headings read cleanly from a couch.
 */
internal fun tvTextStyle(style: TextStyle): TextStyle {
    val size = style.fontSize
    if (size == androidx.compose.ui.unit.TextUnit.Unspecified) return style
    val spValue = size.value
    return when {
        spValue <= 12.5f -> style.copy(fontSize = 16.sp, lineHeight = 20.sp)
        spValue <= 13.5f -> style.copy(fontSize = 16.sp, lineHeight = 21.sp)
        spValue <= 15.5f -> style.copy(fontSize = 18.sp, lineHeight = 24.sp)
        spValue <= 17.5f -> style.copy(fontSize = 20.sp, lineHeight = 26.sp)
        spValue <= 23.0f -> style.copy(fontSize = 26.sp, lineHeight = 32.sp)
        spValue <= 35.0f -> style.copy(fontSize = 38.sp, lineHeight = 44.sp)
        else -> style
    }
}

/** Screen margins and row rhythm. */
object WpMetrics {
    val ScreenMargin = 20.dp
    /**
     * Where the text inside a group starts, measured from the screen edge: cards sit at
     * [ScreenMargin] and their labels 16dp further in. Group headers, footers and any free
     * standing note align here so a screen carries one text rail.
     */
    val GroupTextInset = ScreenMargin + 16.dp
    val MinRowHeight = 52.dp
    val PosterCorner = 12.dp
    val GroupCorner = 20.dp
    val ButtonCorner = 14.dp
    val MinTouch = 48.dp
}

/**
 * iOS-style continuous corner. Each corner is one cubic Bézier whose control points sit on
 * the edges, so the curve leaves both edges tangentially (no kink) and hugs the corner
 * fuller than a circular arc, the way iOS inset groups do. A superellipse quarter was tried
 * here first: sampled or not, it meets each edge at a right angle, which rendered as notched
 * corners and side "ears" on every inset group.
 */
class ContinuousCornerShape(private val radius: Dp) : Shape {

    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = min(with(density) { radius.toPx() }, min(size.width, size.height) / 2f)
        if (r <= 0f) return Outline.Rectangle(Rect(Offset.Zero, size))
        val w = size.width
        val h = size.height
        // Handle length as a fraction of r. 0.5523 is a circular arc; above that the curve
        // takes over more of the edge and rounds in more gradually (softer, squircle-like).
        val e = 0.8f * r
        val path = Path()
        path.moveTo(r, 0f)
        path.cubicTo(r - e, 0f, 0f, r - e, 0f, r) // top-left
        path.lineTo(0f, h - r)
        path.cubicTo(0f, h - r + e, r - e, h, r, h) // bottom-left
        path.lineTo(w - r, h)
        path.cubicTo(w - r + e, h, w, h - r + e, w, h - r) // bottom-right
        path.lineTo(w, r)
        path.cubicTo(w, r - e, w - r + e, 0f, w - r, 0f) // top-right
        path.close()
        return Outline.Generic(path)
    }
}

val WpGroupShape = ContinuousCornerShape(WpMetrics.GroupCorner)
/** Posters get the same continuous corner as groups, so every card edge reads as one family. */
val WpPosterShape = ContinuousCornerShape(WpMetrics.PosterCorner)
val WpButtonShape = RoundedCornerShape(WpMetrics.ButtonCorner)
val WpSheetShape = RoundedCornerShape(topStart = WpMetrics.GroupCorner, topEnd = WpMetrics.GroupCorner)
/** A side panel runs to the trailing edge, so only its leading edge is rounded. */
val WpSideSheetShape = RoundedCornerShape(topStart = WpMetrics.GroupCorner, bottomStart = WpMetrics.GroupCorner)
/** True inside a raised sheet, where [Wp.Pressed] would vanish against the background. */
val LocalRaisedSurface = staticCompositionLocalOf { false }

/**
 * Bottom scroll padding so the last rows clear the floating tab bar (49dp bar + breathing
 * room) plus the device navigation bar inset.
 */
@Composable
fun rememberTabBarPadding(): PaddingValues {
    val navInsets = WindowInsets.navigationBars.asPaddingValues()
    val chrome = if (LocalTandemLayout.current.wide) 0.dp else 49.dp
    return PaddingValues(bottom = chrome + 24.dp + navInsets.calculateBottomPadding())
}

/** Clickable with iOS instant-highlight semantics handled by callers; no ripple. */
fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier = composed {
    clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
        onClick = onClick,
    )
}

/**
 * Spring press: 0.97 while held, released with a short overshooting spring so a tap reads as
 * physical rather than a flat color swap. Apply to buttons, tiles and chips, not full rows.
 */
@Composable
fun Modifier.pressScale(pressed: Boolean, minScale: Float = 0.965f): Modifier {
    val scale by pressScaleState(pressed, minScale)
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

@Composable
internal fun pressScaleState(pressed: Boolean, minScale: Float) =
    animateFloatAsState(
        targetValue = if (pressed) minScale else 1f,
        animationSpec = if (pressed) {
            tween(durationMillis = 80, easing = LinearOutSlowInEasing)
        } else {
            spring(dampingRatio = 0.45f, stiffness = 650f)
        },
        label = "press-scale",
    )

/** Light tick on tap, heavier one for actions that change state (join, play, install). */
@Composable
fun rememberHaptics(): WpHaptics {
    val view = LocalView.current
    val enabled = !LocalTandemLayout.current.tv
    return remember(view, enabled) { WpHaptics(view, enabled) }
}

class WpHaptics(private val view: View, private val enabled: Boolean = true) {
    fun tap() {
        if (!enabled) return
        // No FLAG_IGNORE_GLOBAL_SETTING: if the phone has touch feedback switched off, stay quiet.
        view.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
    }

    fun confirm() {
        if (!enabled) return
        view.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
    }
}
