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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Immutable
internal data class TandemLayout(val width: Dp, val height: Dp) {
    val wide: Boolean get() = width >= 600.dp
    val short: Boolean get() = height < 480.dp
    val expanded: Boolean get() = width >= 840.dp && !short
    val railWidth: Dp get() = if (wide) 76.dp else 0.dp
    val catalogPosterWidth: Dp get() = when {
        wide && short -> 96.dp
        expanded -> 138.dp
        else -> 116.dp
    }
}

internal val LocalTandemLayout = staticCompositionLocalOf { TandemLayout(360.dp, 800.dp) }

@Composable
internal fun currentTandemLayout(): TandemLayout {
    val size = LocalWindowInfo.current.containerSize
    return with(LocalDensity.current) { TandemLayout(size.width.toDp(), size.height.toDp()) }
}

@Composable
internal fun Modifier.safeHorizontalPadding(): Modifier =
    windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
