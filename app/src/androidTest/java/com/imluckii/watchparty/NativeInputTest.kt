package com.imluckii.watchparty

import android.graphics.Bitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.imluckii.watchparty.ui.AppTab
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises actual touch/text entry, including the field's inner editor and route changes. */
@RunWith(AndroidJUnit4::class)
class NativeInputTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun canTypeSearchOpenDetailsAndNavigateToSettings() {
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[WatchPartyViewModel::class.java] }
        compose.onNodeWithText("Search").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("Dune")
        compose.onNode(hasSetTextAction()).assertTextContains("Dune")
        compose.waitUntil(45_000) { !model.state.value.searching && model.state.value.searchResults.any { it.name == "Dune" } }
        compose.waitForIdle()
        screenshot("search-typed")
        compose.onAllNodes(hasContentDescription("Dune") and hasClickAction()).onFirst().performClick()
        compose.waitUntil(30_000) { model.state.value.detail != null && !model.state.value.loadingDetail }
        compose.onNodeWithText("Overview").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).assertIsNotFocused()
        screenshot("detail-input")
        compose.runOnIdle { model.selectTab(AppTab.SETTINGS) }
        compose.onNodeWithText("Profile").assertIsDisplayed()
        compose.waitForIdle()
        screenshot("settings")
    }

    private fun screenshot(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val directory = File(instrumentation.targetContext.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: error("Screenshot unavailable")
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
}
