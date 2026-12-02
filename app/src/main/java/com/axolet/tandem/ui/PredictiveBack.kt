package com.axolet.tandem.ui

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.findViewTreeOnBackPressedDispatcherOwner
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/** Drive the preview with the finger. Only a completed gesture may change navigation state. */
@Composable
internal fun GestureBack(
    enabled: Boolean,
    onProgress: suspend (Float) -> Unit,
    onCancel: suspend () -> Unit,
    onCommit: suspend () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val canCommit by rememberUpdatedState(enabled)
    val commit by rememberUpdatedState(onCommit)
    val cancel by rememberUpdatedState(onCancel)
    PredictiveBackHandler(enabled) { events ->
        try {
            events.collect { onProgress(it.progress.coerceIn(0f, 1f)) }
            if (canCommit) commit() else cancel()
        } catch (e: CancellationException) {
            scope.launch(start = CoroutineStart.UNDISPATCHED) { cancel() }
            throw e
        }
    }
}

/** A dialog has a separate window and must consume back ahead of the activity underneath. */
@Composable
internal fun DialogBackDispatcher(content: @Composable () -> Unit) {
    val owner = checkNotNull(LocalView.current.findViewTreeOnBackPressedDispatcherOwner())
    CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides owner, content = content)
}

@Composable
internal fun DetailRoute(
    visible: Boolean,
    backEnabled: Boolean,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    val offset = remember { Animatable(1f, visibilityThreshold = 0.001f) }
    val onScreen by remember { derivedStateOf { offset.value < 1f } }
    val stillVisible by rememberUpdatedState(visible)
    var gestureStart by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(visible) {
        gestureStart = null
        offset.animateTo(
            if (visible) 0f else 1f,
            tween(if (visible) 300 else 220, easing = FastOutSlowInEasing),
        )
    }

    GestureBack(
        enabled = visible && backEnabled,
        onProgress = { progress ->
            if (stillVisible) {
                // A gesture that starts during entry takes over at the page's current position.
                val start = gestureStart ?: offset.value.also { gestureStart = it }
                offset.snapTo(start + (1f - start) * progress * 0.38f)
            }
        },
        onCancel = {
            gestureStart = null
            if (stillVisible) offset.animateTo(0f, tween(190, easing = FastOutSlowInEasing))
        },
        // The visibility change completes the same slide from the current gesture position.
        onCommit = { onBack() },
    )

    if (visible || onScreen) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                translationX = size.width * offset.value
                clip = true
            },
        ) { content() }
    }
}

@Composable
internal fun PredictiveVisibility(
    visible: Boolean,
    backEnabled: Boolean,
    enter: EnterTransition,
    exit: ExitTransition,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    val state = remember { SeekableTransitionState(false) }
    val transition = rememberTransition(state, label = "Screen back")
    val stillVisible by rememberUpdatedState(visible)
    val latestOnBack by rememberUpdatedState(onBack)
    LaunchedEffect(visible) { state.animateTo(visible) }
    GestureBack(
        enabled = visible && backEnabled,
        onProgress = { state.seekTo(it, false) },
        onCancel = { state.animateTo(stillVisible) },
        // Keep playback and the current orientation alive until the exit finishes.
        onCommit = {
            state.animateTo(false)
            if (stillVisible) latestOnBack()
        },
    )
    transition.AnimatedVisibility(visible = { it }, enter = enter, exit = exit) { content() }
}
