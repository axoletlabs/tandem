package com.axolet.tandem.ui

import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.findViewTreeOnBackPressedDispatcherOwner
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.axolet.tandem.data.MediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class NativeMotionTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun reorderMovesAnExistingCardBetweenRowsAndColumns() {
        val titles = (1..6).map { MediaItem("tt$it", "Title $it") }
        var items by mutableStateOf(titles)
        compose.setContent { ResultsGrid(items, onOpen = {}) }

        val moved = compose.onNodeWithText("Title 1")
        val original = moved.getUnclippedBoundsInRoot()
        val destination = compose.onNodeWithText("Title 5").getUnclippedBoundsInRoot()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { items = titles.toMutableList().apply { add(4, removeAt(0)) } }
        compose.mainClock.advanceTimeBy(96)
        val inFlight = moved.getUnclippedBoundsInRoot()
        assertTrue(inFlight.left > original.left && inFlight.left < destination.left)
        assertTrue(inFlight.top > original.top && inFlight.top < destination.top)

        compose.mainClock.advanceTimeBy(700)
        val settled = moved.getUnclippedBoundsInRoot()
        assertEquals(destination.left.value, settled.left.value, 1f)
        assertEquals(destination.top.value, settled.top.value, 1f)
    }

    @Test fun routePreviewReturnsOnCancelAndCommitsOnlyOnce() {
        var visible by mutableStateOf(true)
        var dismissals = 0
        compose.setContent {
            Box(Modifier.fillMaxSize()) {
                WpText("Home", WpType.Body)
                PredictiveVisibility(
                    visible = visible,
                    backEnabled = true,
                    enter = slideInHorizontally { it } + fadeIn(),
                    exit = slideOutHorizontally(tween(240)) { it } + fadeOut(tween(150)),
                    onBack = { dismissals++; visible = false },
                ) {
                    Box(Modifier.fillMaxSize()) { WpText("Details", WpType.Body) }
                }
            }
        }
        val detail = compose.onNodeWithText("Details")
        val resting = detail.getUnclippedBoundsInRoot()
        val dispatcher = compose.activity.onBackPressedDispatcher
        preview(dispatcher)
        assertTrue(detail.getUnclippedBoundsInRoot().left > resting.left)
        compose.runOnIdle { dispatcher.dispatchOnBackCancelled() }
        assertEquals(resting, detail.getUnclippedBoundsInRoot())
        compose.runOnIdle { assertEquals(0, dismissals) }

        preview(dispatcher)
        compose.runOnIdle { dispatcher.onBackPressed() }
        detail.assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, dismissals) }
    }

    @Test fun detailSlidesFromItsGesturePositionWithoutRestarting() {
        var visible by mutableStateOf(true)
        var dismissals = 0
        compose.setContent {
            DetailRoute(
                visible = visible,
                backEnabled = true,
                onBack = { dismissals++; visible = false },
            ) {
                Box(Modifier.fillMaxSize()) { WpText("Details", WpType.Body) }
            }
        }
        val detail = compose.onNodeWithText("Details")
        val resting = detail.getUnclippedBoundsInRoot()
        val dispatcher = compose.activity.onBackPressedDispatcher
        preview(dispatcher)
        assertTrue(detail.getUnclippedBoundsInRoot().left > resting.left)
        compose.runOnIdle { dispatcher.dispatchOnBackCancelled() }
        assertEquals(resting, detail.getUnclippedBoundsInRoot())

        preview(dispatcher)
        val preview = detail.getUnclippedBoundsInRoot().left
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { dispatcher.onBackPressed() }
        compose.mainClock.advanceTimeBy(80)
        val leaving = detail.getUnclippedBoundsInRoot().left
        assertTrue(leaving > preview)
        compose.mainClock.advanceTimeBy(80)
        assertTrue(detail.getUnclippedBoundsInRoot().left > leaving)
        compose.mainClock.advanceTimeBy(300)
        detail.assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, dismissals) }
    }

    @Test fun modalSheetConsumesBackBeforeTheScreenBelow() {
        checkSheetBack(modal = true)
    }

    @Test fun inlineSheetKeepsItsParentOpenOnBack() {
        checkSheetBack(modal = false)
    }

    private fun checkSheetBack(modal: Boolean) {
        var open by mutableStateOf(true)
        var nested by mutableStateOf(true)
        var screenDismissals = 0
        lateinit var dispatcher: OnBackPressedDispatcher
        compose.setContent {
            GestureBack(true, onProgress = {}, onCancel = {}, onCommit = { screenDismissals++ })
            if (open) {
                WpSheet(
                    modal = modal,
                    onDismiss = { open = false },
                    onBackToParent = if (nested) ({ nested = false }) else null,
                ) {
                    val view = LocalView.current
                    SideEffect { dispatcher = checkNotNull(view.findViewTreeOnBackPressedDispatcherOwner()).onBackPressedDispatcher }
                    WpText(if (nested) "Nested panel" else "Parent panel", WpType.Body)
                }
            }
        }
        val child = compose.onNodeWithText("Nested panel")
        val resting = child.getUnclippedBoundsInRoot()
        preview(dispatcher)
        val moved = child.getUnclippedBoundsInRoot()
        assertTrue("Sheet moved from ${resting.top} to ${moved.top}", moved.top > resting.top)
        compose.runOnIdle { dispatcher.dispatchOnBackCancelled() }
        assertEquals(resting, child.getUnclippedBoundsInRoot())

        preview(dispatcher)
        compose.runOnIdle { dispatcher.onBackPressed() }
        compose.onNodeWithText("Parent panel").assertExists()
        child.assertDoesNotExist()
        preview(dispatcher)
        compose.runOnIdle { dispatcher.onBackPressed() }
        compose.onNodeWithText("Parent panel").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, screenDismissals) }
    }

    private fun preview(dispatcher: OnBackPressedDispatcher) {
        compose.runOnIdle {
            dispatcher.dispatchOnBackStarted(BackEventCompat(0f, 0f, 0f, BackEventCompat.EDGE_LEFT))
            dispatcher.dispatchOnBackProgressed(BackEventCompat(180f, 0f, 0.6f, BackEventCompat.EDGE_LEFT))
        }
    }
}
