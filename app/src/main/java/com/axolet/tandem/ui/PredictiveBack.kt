package com.axolet.tandem.ui

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.findViewTreeOnBackPressedDispatcherOwner
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
