package com.imluckii.watchparty.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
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
import com.imluckii.watchparty.R
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Cupertino dark inset-grouped tokens. One source of truth: black canvas, graphite groups,
 * hairline separators, a single blue accent, Inter for SF-like proportions.
 */
object Wp {
    val Canvas = Color(0xFF000000)
    val Group = Color(0xFF1C1C1E)
    val Raised = Color(0xFF2C2C2E)
    /** Row highlight while pressed, inside a group. */
    val Pressed = Color(0xFF2C2C2E)
    /** Quiet tertiary gray for handles and empty controls. */
    val Tertiary = Color(0xFF48484A)
    val SecondaryLabel = Color(0xFF98989F)
    val Separator = Color(0xFF38383A)
    val Label = Color(0xFFFFFFFF)
    val Accent = Color(0xFF0A84FF)
    /** Accent, dimmed while pressed. */
    val AccentPressed = Color(0xFF0868C4)
    /** Reserved for actionable failures only. */
    val Red = Color(0xFFFF453A)

    /** Translucent black for circles floating over art or video. */
    val Scrim = Color(0x66000000)
    /** Near-opaque black for the tab bar over scrolling content. */
    val Chrome = Color(0xF2000000)
}

/** Inter, bundled at res/font, covering the weights the type scale uses. */
val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)

/**
 * Type scale from docs/DESIGN.md. Large left-aligned titles, quiet body, no all-caps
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

/** Screen margins and row rhythm from docs/DESIGN.md. */
object WpMetrics {
    val ScreenMargin = 20.dp
    val MinRowHeight = 52.dp
    val PosterCorner = 12.dp
    val GroupCorner = 20.dp
    val ButtonCorner = 14.dp
    val MinTouch = 48.dp
}

/**
 * iOS-style continuous corner: a superellipse quarter (n=5) instead of a circular arc, so
 * curvature ramps in gradually the way iOS inset groups do.
 */
class ContinuousCornerShape(private val radius: Dp) : Shape {

    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = min(with(density) { radius.toPx() }, min(size.width, size.height) / 2f)
        if (r <= 0f) return Outline.Rectangle(Rect(Offset.Zero, size))
        val w = size.width
        val h = size.height
        val path = Path()
        var started = false

        fun addCorner(cx: Float, cy: Float, sx: Float, sy: Float, swap: Boolean) {
            val steps = 14
            val exponent = 2.0 / 5.0
            for (i in 0..steps) {
                val theta = (Math.PI / 2.0) * i.toDouble() / steps
                val a = Math.pow(cos(theta), exponent)
                val b = Math.pow(sin(theta), exponent)
                val px = if (swap) cx + sx * (1f - b.toFloat()) * r else cx + sx * (1f - a.toFloat()) * r
                val py = if (swap) cy + sy * (1f - a.toFloat()) * r else cy + sy * (1f - b.toFloat()) * r
                if (!started) {
                    path.moveTo(px, py)
                    started = true
                } else {
                    path.lineTo(px, py)
                }
            }
        }

        addCorner(r, r, -1f, -1f, swap = false) // top-left: (r,0) -> (0,r)
        path.lineTo(0f, h - r)
        addCorner(r, h - r, -1f, 1f, swap = true) // bottom-left: (0,h-r) -> (r,h)
        path.lineTo(w - r, h)
        addCorner(w - r, h - r, 1f, 1f, swap = false) // bottom-right: (w-r,h) -> (w,h-r)
        path.lineTo(w, r)
        addCorner(w - r, r, 1f, -1f, swap = true) // top-right: (w,r) -> (w-r,0)
        path.close()
        return Outline.Generic(path)
    }
}

val WpGroupShape = ContinuousCornerShape(WpMetrics.GroupCorner)
val WpPosterShape = RoundedCornerShape(WpMetrics.PosterCorner)
val WpButtonShape = RoundedCornerShape(WpMetrics.ButtonCorner)
val WpSheetShape = RoundedCornerShape(topStart = WpMetrics.GroupCorner, topEnd = WpMetrics.GroupCorner)
val LocalMiniPlayerVisible = staticCompositionLocalOf { false }

/**
 * Bottom scroll padding so the last rows clear the floating tab bar (49dp bar + breathing
 * room) plus the device navigation bar inset.
 */
@Composable
fun rememberTabBarPadding(): PaddingValues {
    val navInsets = WindowInsets.navigationBars.asPaddingValues()
    return PaddingValues(bottom = 49.dp + 24.dp + (if (LocalMiniPlayerVisible.current) 56.dp else 0.dp) + navInsets.calculateBottomPadding())
}

/** Hairline inset from the group's left edge, where the label text starts. */
fun Modifier.groupDividerIndent(): Modifier = padding(start = 16.dp)

/** Clickable with iOS instant-highlight semantics handled by callers; no ripple. */
fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier = composed {
    clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
        onClick = onClick,
    )
}
