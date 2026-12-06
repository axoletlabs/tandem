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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Immutable
internal data class TandemLayout(
    val width: Dp,
    val height: Dp,
    val mode: LayoutMode = LayoutMode.AUTO,
) {
    val wide: Boolean get() = when (mode) {
        LayoutMode.AUTO -> width >= 600.dp
        LayoutMode.PHONE -> false
        LayoutMode.TABLET -> true
    }
    val supportsTwoPanes: Boolean get() = wide && width >= 600.dp
    val phoneContentLimit: Dp get() = if (mode == LayoutMode.PHONE) 540.dp else Dp.Infinity
    val short: Boolean get() = height < 480.dp || (landscape && height < 540.dp && width >= height * 1.7f)
    val expanded: Boolean get() = wide && width >= 840.dp && !short
    val railWidth: Dp get() = when {
        !wide -> 0.dp
        width < 600.dp -> 64.dp
        expanded -> 96.dp
        else -> 84.dp
    }
    val landscape: Boolean get() = width > height
}

internal val LocalTandemLayout = staticCompositionLocalOf { TandemLayout(360.dp, 800.dp) }

@Composable
internal fun currentTandemLayout(mode: LayoutMode): TandemLayout {
    val size = LocalWindowInfo.current.containerSize
    val configuration = LocalConfiguration.current
    return with(LocalDensity.current) {
        TandemLayout(
            width = if (size.width > 0) size.width.toDp() else configuration.screenWidthDp.dp,
            height = if (size.height > 0) size.height.toDp() else configuration.screenHeightDp.dp,
            mode = mode,
        )
    }
}

@Composable
internal fun Modifier.safeHorizontalPadding(): Modifier =
    windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))

internal enum class SheetPlacement { Bottom, Center, Trailing }

internal fun TandemLayout.sheetPlacement(modal: Boolean): SheetPlacement = when {
    supportsTwoPanes && landscape -> SheetPlacement.Trailing
    supportsTwoPanes && modal -> SheetPlacement.Center
    else -> SheetPlacement.Bottom
}
