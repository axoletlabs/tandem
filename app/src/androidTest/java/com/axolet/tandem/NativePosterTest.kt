package com.axolet.tandem

import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import com.axolet.tandem.update.UpdatePhase
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Live pixels and decoded-image states in every real Discover rail, including a return scroll. */
@RunWith(AndroidJUnit4::class)
class NativePosterTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun holdingACatalogPosterOpensItsActions() {
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[TandemViewModel::class.java] }
        compose.waitUntil(60_000) {
            val state = model.state.value
            state.settingsLoaded && !state.loadingHome && state.rails.any { it.items.isNotEmpty() }
        }
        val state = model.state.value
        val railIndex = state.rails.indexOfFirst { it.items.isNotEmpty() }
        val firstCatalogIndex = listOf(state.continueWatching, state.library).count { it.isNotEmpty() }
        val item = state.rails[railIndex].items.first()
        compose.onNodeWithTag("discover-feed").performScrollToIndex(firstCatalogIndex + railIndex)

        compose.onAllNodes(hasContentDescription(item.name) and hasClickAction()).onFirst()
            .performTouchInput { longClick() }

        compose.onNodeWithText("View details").assertIsDisplayed()
        when {
            state.library.any { it.id == item.id } -> compose.onNodeWithText("Remove from list").assertIsDisplayed()
            item.id in state.inProgressIds -> {
                compose.onNodeWithText("Add to Watch Later").assertDoesNotExist()
                compose.onNodeWithText("Add to library").assertDoesNotExist()
            }
            else -> compose.onNodeWithText(if (item.type == "movie") "Add to Watch Later" else "Add to library")
                .assertIsDisplayed()
        }
    }

    @Test fun allDiscoverRailsRenderPostersAndStayLoadedWhenReturning() {
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[TandemViewModel::class.java] }
        compose.waitUntil(60_000) { !model.state.value.loadingHome && model.state.value.rails.size == 7 }
        compose.waitUntil(30_000) { model.state.value.update.phase != UpdatePhase.CHECKING }
        compose.runOnIdle { model.dismissUpdate() }
        val rails = model.state.value.rails
        rails.forEachIndexed { index, rail ->
            assertTrue("Empty rail ${rail.title}: ${rail.error}", rail.items.size >= 3)
            compose.onNodeWithTag("discover-feed").performScrollToIndex(index)
            compose.onNodeWithText(rail.title).assertIsDisplayed()
            rail.items.take(3).forEach { item ->
                val loaded = hasContentDescription(item.name) and
                    SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Artwork loaded")
                compose.waitUntil(40_000) { compose.onAllNodes(loaded).fetchSemanticsNodes().isNotEmpty() }
            }
            compose.waitForIdle()
            Thread.sleep(300) // let the 180 ms cold-load transition finish before capturing pixels
            screenshot("posters-${rail.key}")
            Log.i("TandemPosterTest", "RAIL_LOADED key=${rail.key} posters=${rail.items.take(3).map { it.id }}")
        }
        compose.onNodeWithTag("discover-feed").performScrollToIndex(0)
        rails.first().items.take(3).forEach { item ->
            val loaded = hasContentDescription(item.name) and
                SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Artwork loaded")
            compose.waitUntil(10_000) { compose.onAllNodes(loaded).fetchSemanticsNodes().isNotEmpty() }
        }
        compose.waitForIdle()
        screenshot("posters-scroll-return")
    }

    private fun screenshot(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val directory = File(instrumentation.targetContext.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
        val descriptor = instrumentation.uiAutomation.executeShellCommand("screencap -p")
        ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { input ->
            File(directory, "$name.png").outputStream().use { output -> input.copyTo(output) }
        }
    }
}
