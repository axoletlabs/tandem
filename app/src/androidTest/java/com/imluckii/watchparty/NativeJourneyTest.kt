package com.imluckii.watchparty

import android.graphics.Bitmap
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.imluckii.watchparty.data.MediaItem
import com.imluckii.watchparty.engine.EngineMode
import com.imluckii.watchparty.ui.AppTab
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Live smoke tests, deliberately run only in the disposable Android sandbox. */
@RunWith(AndroidJUnit4::class)
class NativeJourneyTest {
    @Test fun realCatalogSearchDetailSourcesAndRoomScreens(): Unit = runBlocking {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val reference = AtomicReference<WatchPartyViewModel>()
            scenario.onActivity { reference.set(ViewModelProvider(it)[WatchPartyViewModel::class.java]) }
            val model = reference.get()
            withTimeout(60_000) { model.state.first { !it.loadingHome && it.rails.any { rail -> rail.items.isNotEmpty() } } }
            delay(3_000)
            screenshot("home")
            scenario.onActivity { model.selectTab(AppTab.SEARCH); model.search("Night of the Living Dead") }
            val search = withTimeout(45_000) { model.state.first { !it.searching && it.searchResults.any { film -> film.id == "tt0063350" } } }
            assertTrue(search.searchResults.isNotEmpty())
            delay(1_000)
            screenshot("search")
            scenario.onActivity { model.openMedia(search.searchResults.first { film -> film.id == "tt0063350" }) }
            val detail = withTimeout(45_000) { model.state.first { !it.loadingDetail } }
            assertNull("Detail error: ${detail.detailError}", detail.detailError)
            assertFalse("Missing synopsis: ${detail.detail}", detail.detail?.description.isNullOrBlank())
            assertTrue(detail.detail!!.cast.isNotEmpty())
            delay(1_000)
            screenshot("detail")
            scenario.onActivity { model.showSources() }
            val sources = withTimeout(60_000) { model.state.first { it.sourceSheet && !it.loadingSources } }
            assertNull(sources.sourceError)
            assertTrue(sources.sources.any { it.infoHash != null || it.url != null })
            screenshot("sources")
            scenario.onActivity { model.dismissSources(); model.closeDetail(); model.selectTab(AppTab.SETTINGS) }
            delay(1_000)
            screenshot("settings")
            scenario.onActivity { model.selectTab(AppTab.PARTY); model.hostRoom() }
            withTimeout(10_000) { model.state.first { it.room.code.length == 6 } }
            delay(1_000)
            screenshot("room")
            scenario.onActivity { model.leaveRoom() }
            scenario.onActivity { model.openMedia(MediaItem("tt1475582", "Sherlock", type = "series")) }
            val series = withTimeout(45_000) { model.state.first { !it.loadingDetail && it.detail?.id == "tt1475582" && it.detail.videos.isNotEmpty() } }
            assertTrue(series.detail!!.videos.any { it.season == 1 && it.episode == 1 })
            delay(1_000)
            screenshot("series")
            scenario.onActivity { model.closeDetail() }
        }
    }

    private fun screenshot(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.waitForIdleSync()
        val directory = File(instrumentation.targetContext.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: error("Screenshot unavailable")
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
}
