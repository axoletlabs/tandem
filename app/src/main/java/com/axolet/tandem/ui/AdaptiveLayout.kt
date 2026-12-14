package com.axolet.tandem.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.axolet.tandem.isTvDevice

@Immutable
internal data class TandemLayout(
    val width: Dp,
    val height: Dp,
    val mode: LayoutMode = LayoutMode.AUTO,
    val isTvDevice: Boolean = false,
) {
    val tv: Boolean get() = when (mode) {
        LayoutMode.TV -> true
        LayoutMode.AUTO -> isTvDevice
        LayoutMode.PHONE, LayoutMode.TABLET -> false
    }
    val wide: Boolean get() = when (mode) {
        LayoutMode.TV -> true
        LayoutMode.AUTO -> isTvDevice || width >= 600.dp
        LayoutMode.PHONE -> false
        LayoutMode.TABLET -> true
    }
    val supportsTwoPanes: Boolean get() = wide && (tv || width >= 600.dp)
    val phoneContentLimit: Dp get() = if (mode == LayoutMode.PHONE) 540.dp else Dp.Infinity
    val short: Boolean get() = !tv && (height < 480.dp || (landscape && height < 540.dp && width >= height * 1.7f))
    val expanded: Boolean get() = wide && (tv || (width >= 840.dp && !short))
    val railWidth: Dp get() = when {
        !wide -> 0.dp
        tv -> 168.dp
        width < 600.dp -> 72.dp
        expanded -> 96.dp
        else -> 84.dp
    }
    val landscape: Boolean get() = width > height
    /** Overscan-safe horizontal margin (5% of 960dp) on TV, standard 20dp on phones. */
    val screenGutter: Dp get() = if (tv) 48.dp else WpMetrics.ScreenMargin
    /** Horizontal content gutter inside the rail-offset pane. */
    val contentGutter: Dp get() = if (tv) 28.dp else WpMetrics.ScreenMargin
    /** Overscan-safe vertical margin (5% of 540dp) on TV. */
    val overscanVertical: Dp get() = if (tv) 27.dp else 0.dp
    val minRowHeight: Dp get() = if (tv) 68.dp else WpMetrics.MinRowHeight
    val minFocusTarget: Dp get() = if (tv) 64.dp else WpMetrics.MinTouch
}

internal val LocalTandemLayout = staticCompositionLocalOf { TandemLayout(360.dp, 800.dp) }

@Composable
internal fun currentTandemLayout(mode: LayoutMode): TandemLayout {
    val size = LocalWindowInfo.current.containerSize
    val configuration = LocalConfiguration.current
    val tv = isTvDevice(LocalContext.current)
    return with(LocalDensity.current) {
        TandemLayout(
            width = if (size.width > 0) size.width.toDp() else configuration.screenWidthDp.dp,
            height = if (size.height > 0) size.height.toDp() else configuration.screenHeightDp.dp,
            mode = mode,
            isTvDevice = tv,
        )
    }
}

@Composable
internal fun Modifier.safeHorizontalPadding(): Modifier =
    windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))

internal enum class SheetPlacement { Bottom, Center, Trailing }

internal fun TandemLayout.sheetPlacement(modal: Boolean): SheetPlacement = when {
    tv -> SheetPlacement.Center
    supportsTwoPanes && landscape -> SheetPlacement.Trailing
    supportsTwoPanes && modal -> SheetPlacement.Center
    else -> SheetPlacement.Bottom
}
