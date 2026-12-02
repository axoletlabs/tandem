package com.axolet.tandem

import android.graphics.Bitmap
import androidx.activity.BackEventCompat
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.axolet.tandem.ui.AppTab
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertTrue
import org.junit.runner.RunWith

/** Exercises actual touch/text entry, including the field's inner editor and route changes. */
@RunWith(AndroidJUnit4::class)
class NativeInputTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun canTypeSearchOpenDetailsAndNavigateToSettings() {
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[TandemViewModel::class.java] }
        compose.onNodeWithText("Search").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("Dune")
        compose.onNode(hasSetTextAction()).assertTextContains("Dune")
        compose.waitUntil(45_000) { !model.state.value.searching && model.state.value.searchResults.any { it.name == "Dune" } }
        compose.waitForIdle()
        screenshot("search-typed")
        compose.onAllNodes(hasContentDescription("Dune") and hasClickAction()).onFirst().performClick()
        compose.waitUntil(30_000) { model.state.value.detail != null && !model.state.value.loadingDetail }
        val overview = compose.onNodeWithText("Overview")
        overview.assertIsDisplayed()
        compose.onNode(hasSetTextAction()).assertIsNotFocused()
        screenshot("detail-input")
        val detailBounds = overview.getUnclippedBoundsInRoot()
        val back = compose.activity.onBackPressedDispatcher
        compose.runOnIdle {
            back.dispatchOnBackStarted(BackEventCompat(0f, 0f, 0f, BackEventCompat.EDGE_LEFT))
            back.dispatchOnBackProgressed(BackEventCompat(160f, 0f, 0.6f, BackEventCompat.EDGE_LEFT))
        }
        assertEquals(detailBounds, overview.getUnclippedBoundsInRoot())
        compose.runOnIdle { back.onBackPressed() }
        compose.waitUntil(5_000) { model.state.value.detail == null }
        compose.onNodeWithText("Overview").assertDoesNotExist()
        compose.runOnIdle { model.selectTab(AppTab.SETTINGS) }
        compose.onNodeWithText("Stremio account").assertIsDisplayed()
        compose.waitForIdle()
        screenshot("settings")
    }

    @Test fun catalogSearchHandlesTypingFranchiseAndIndianTitles() {
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[TandemViewModel::class.java] }
        compose.onNodeWithText("Search").performClick()
        val field = compose.onNode(hasSetTextAction())
        val examples = listOf(
            Triple("Mission Impossible", "Mission: Impossible", "mission-impossible"),
            Triple("Panchayat", "Panchayat", "panchayat"),
            Triple("Scam 1992", "Scam 1992: The Harshad Mehta Story", "scam-1992"),
            Triple("Laapataa Ladies", "Lost Ladies", "laapataa-ladies"),
        )
        for ((query, expected, image) in examples) {
            field.performTextClearance()
            query.forEachIndexed { index, letter ->
                field.performTextInput(letter.toString())
                field.assertTextContains(query.take(index + 1))
                Thread.sleep(if (index % 4 == 2) 350 else 55)
            }
            compose.waitUntil(30_000) {
                val state = model.state.value
                state.query == query && !state.searching && state.searchResults.take(6).any { it.name == expected }
            }
            if (query == "Mission Impossible") {
                val films = setOf("tt0117060", "tt0120755", "tt0317919", "tt1229238", "tt2381249", "tt4912910", "tt9603212", "tt9603208")
                val ids = model.state.value.searchResults.take(12).map { it.id }.toSet()
                assertTrue("Missing franchise films: ${films - ids}", ids.containsAll(films))
                assertTrue(model.state.value.searchResults.take(3).all { it.id in films })
            }
            screenshot(image)
        }
    }

    private fun screenshot(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val directory = File(instrumentation.targetContext.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: error("Screenshot unavailable")
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
}
