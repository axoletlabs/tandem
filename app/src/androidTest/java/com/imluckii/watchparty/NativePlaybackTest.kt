package com.imluckii.watchparty

import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.Player
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.imluckii.watchparty.data.MediaItem
import com.imluckii.watchparty.engine.EngineMode
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Requires real swarm connectivity: public-domain film, real libtorrent and Media3 decoder. */
@RunWith(AndroidJUnit4::class)
class NativePlaybackTest {
    @Test fun standaloneTorrentPlaysAndSeeksWithoutStremio(): Unit = runBlocking { exerciseEngine(EngineMode.STANDALONE) }

    @Test fun stremioEnginePlaysAndSeeks(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        @Suppress("DEPRECATION")
        val installed = runCatching { context.packageManager.getPackageInfo("com.stremio.one", 0) }.isSuccess
        org.junit.Assume.assumeTrue("Install and open Stremio before this optional engine test", installed)
        exerciseEngine(EngineMode.STREMIO)
    }

    private suspend fun exerciseEngine(mode: EngineMode) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val reference = AtomicReference<WatchPartyViewModel>()
            scenario.onActivity { reference.set(ViewModelProvider(it)[WatchPartyViewModel::class.java]) }
            val model = reference.get()
            val renderedFrame = AtomicBoolean(false)
            val frameListener = object : Player.Listener {
                override fun onRenderedFirstFrame() { renderedFrame.set(true) }
            }
            scenario.onActivity { model.player.addListener(frameListener) }
            scenario.onActivity {
                model.updateSettings(model.state.value.settings.copy(engineMode = mode))
                model.openMedia(MediaItem("tt0063350", "Night of the Living Dead"))
            }
            withTimeout(45_000) { model.state.first { !it.loadingDetail && it.detail?.id == "tt0063350" } }
            scenario.onActivity { model.showSources() }
            val selection = withTimeout(60_000) { model.state.first { it.sourceSheet && !it.loadingSources } }
            val torrent = selection.sources.filter { it.infoHash != null && !it.title.contains("265") && !it.title.contains("HEVC", true) }
                .sortedBy { if (it.name.contains("720")) 0 else if (it.name.contains("1080")) 1 else 2 }.first()
            Log.i("WatchPartySmoke", "source ${torrent.infoHash}/${torrent.fileIdx} ${torrent.name} ${torrent.title}")
            val loggerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val logger = loggerScope.launch { model.state.collectLatest { Log.i("WatchPartySmoke", "engine=${it.engineStatus} playback=${it.playback}") } }
            try {
                scenario.onActivity { model.play(torrent) }
                val playing = withTimeout(180_000) { model.state.first { it.playback.playing && it.playback.positionMs > 2_000 } }
                assertTrue(playing.playback.durationMs > 60_000)
                withTimeout(10_000) { while (!renderedFrame.get()) delay(50) }
                scenario.onActivity { assertTrue(model.player.videoSize.width > 0) }
                screenshot(if (mode == EngineMode.STREMIO) "stremio-player" else "player")
                val destination = (playing.playback.durationMs / 2).coerceAtLeast(60_000)
                scenario.onActivity { model.seekTo(destination) }
                withTimeout(90_000) { model.state.first { it.playback.playing && it.playback.positionMs >= destination + 1_000 } }
                screenshot(if (mode == EngineMode.STREMIO) "stremio-player-seek" else "player-seek")
                scenario.onActivity { model.hostRoom() }
                withTimeout(10_000) { model.state.first { it.room.code.length == 6 } }
                delay(1_000)
                screenshot(if (mode == EngineMode.STREMIO) "stremio-player-room" else "player-room")
                scenario.onActivity { model.leaveRoom(); model.closePlayer() }
            } finally { scenario.onActivity { model.player.removeListener(frameListener) }; logger.cancel(); loggerScope.cancel() }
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
