package com.axolet.tandem

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Environment
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.performImeAction
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.text.Cue
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.axolet.tandem.data.CatalogRail
import com.axolet.tandem.data.ContinueItem
import com.axolet.tandem.data.Episode
import com.axolet.tandem.data.InstalledAddon
import com.axolet.tandem.data.MediaItem
import com.axolet.tandem.data.ReleaseInfo
import com.axolet.tandem.data.SourceEntry
import com.axolet.tandem.data.StreamOption
import com.axolet.tandem.data.SubtitleOption
import com.axolet.tandem.engine.EnginePhase
import com.axolet.tandem.engine.EngineStatus
import com.axolet.tandem.sync.GuestRequest
import com.axolet.tandem.sync.MovieRequest
import com.axolet.tandem.sync.Participant
import com.axolet.tandem.sync.RoomCode
import com.axolet.tandem.sync.RoomPhase
import com.axolet.tandem.sync.RoomRole
import com.axolet.tandem.sync.RoomSession
import com.axolet.tandem.ui.AppSettings
import com.axolet.tandem.ui.AppTab
import com.axolet.tandem.ui.EnginePreset
import com.axolet.tandem.ui.LayoutMode
import com.axolet.tandem.ui.LibrarySource
import com.axolet.tandem.ui.PlaybackUi
import com.axolet.tandem.ui.PlayerProgress
import com.axolet.tandem.ui.PlayerTrack
import com.axolet.tandem.ui.SubtitleStyle
import com.axolet.tandem.ui.TandemApp
import com.axolet.tandem.ui.TandemModel
import com.axolet.tandem.ui.UiState
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end TV UI and D-pad key event suite, running on a 1920x1080 Android TV emulator.
 * Covers every TV screen, key-driven navigation, focus visibility/retention, player remote keys,
 * Together code keypad + keyboard entry, and phone mode regression.
 */
@RunWith(AndroidJUnit4::class)
class TvNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var fakeModel: FakeTandemModel
    private lateinit var artwork: TestArtwork

    @Before
    fun setUp() {
        // These expectations are written for a television: skipped when the whole suite runs on a phone.
        assumeTrue("TV navigation tests run on a TV device", isTvDevice(InstrumentationRegistry.getInstrumentation().targetContext))
        val activity = compose.activity
        compose.runOnUiThread {
            WindowCompat.setDecorFitsSystemWindows(activity.window, false)
            val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        artwork = TestArtwork(activity.cacheDir)
        val player = compose.runOnUiThread { ExoPlayer.Builder(activity).build() }
        fakeModel = FakeTandemModel(player, buildSampleState(artwork))
    }

    @After
    fun tearDown() {
        if (::fakeModel.isInitialized) {
            compose.runOnUiThread { fakeModel.player.release() }
        }
    }

    /** Opens the app on a screen and lets its first focus request settle before the test looks. */
    private fun showOnTv() {
        compose.setContent { TandemApp(fakeModel) }
        compose.waitForIdle()
        waitLong()
    }

    @Test
    fun discoverAndLeftRailNavigateWithDpadKeysWithoutLosingFocus() {
        showOnTv()

        // Initial focus lands inside Discover content (first poster of Continue watching).
        compose.onNodeWithText("Continue watching").assertIsDisplayed()
        compose.onNodeWithTag("tv-rail-discover").assertIsDisplayed()
        compose.onNodeWithTag("tv-rail-library").assertIsDisplayed()

        // The ring starts on the first poster of the first rail, never on nothing.
        compose.onAllNodesWithText("Dune: Part Two").onFirst().assertIsFocused()
        screenshot("tv-discover")

        // Right moves along the rail of posters.
        sendKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.waitForIdle()
        compose.onAllNodesWithText("Severance").onFirst().assertIsFocused()

        // Down moves to the rail below (the library rail's poster in the same column), never off screen.
        sendKey(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.waitForIdle()
        compose.onAllNodesWithText("Severance")[1].assertIsFocused()

        // Back on the root screen hands focus to the navigation rail instead of exiting.
        sendKey(KeyEvent.KEYCODE_BACK)
        compose.waitForIdle()
        compose.onNodeWithTag("tv-rail-discover").assertIsFocused()

        // Step down through every TV rail destination with D-pad Down.
        sendKey(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.waitForIdle()
        compose.onNodeWithTag("tv-rail-search").assertIsFocused()

        sendKey(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.waitForIdle()
        compose.onNodeWithTag("tv-rail-library").assertIsFocused()

        sendKey(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.waitForIdle()
        compose.onNodeWithTag("tv-rail-together").assertIsFocused()

        sendKey(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.waitForIdle()
        compose.onNodeWithTag("tv-rail-settings").assertIsFocused()
    }

    @Test
    fun searchScreenNavigatesFiltersAndPosterGridWithDpad() {
        fakeModel.update {
            it.copy(
                tab = AppTab.SEARCH,
                query = "Dune",
                searchResults = sampleMovies(artwork),
            )
        }
        showOnTv()

        compose.onAllNodesWithText("Search").onFirst().assertIsDisplayed()
        compose.onNodeWithText("Movies").assertIsDisplayed()
        compose.onNodeWithText("Series").assertIsDisplayed()
        // The field starts with focus, which also raises the system on-screen keyboard.
        compose.onNode(hasSetTextAction()).assertIsFocused()
        screenshot("tv-search")

        // The search key on that keyboard submits and closes it; afterwards Down leaves the field.
        compose.onNode(hasSetTextAction()).performImeAction()
        waitShort()
        screenshot("tv-search-results")
        sendKey(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.waitForIdle()
        waitShort()
        assertOneOfFocused("search: field to filter", "All", "Movies", "Series")

        // Down again reaches the poster grid; Select opens the focused title.
        sendKey(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.waitForIdle()
        logFocus("search: right after the second Down")
        screenshot("tv-search-grid-focus")
        waitShort()
        assertOneOfFocused(
            "search: filter to grid",
            "Dune: Part Two", "Interstellar", "Oppenheimer", "Blade Runner", "Arrival", "Inception", "Spider-Verse",
        )
        sendKey(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitForIdle()
        assertNotNull("Selecting a search poster should open Detail", fakeModel.openedMedia)
    }

    @Test
    fun detailAndSourcesNavigateWithDpadAndKeepFocusInsideSourcesOverlay() {
        val series = sampleSeriesDetail(artwork)
        fakeModel.update {
            it.copy(
                detail = series,
                loadingDetail = false,
                selectedSeason = 1,
                selectedEpisode = series.videos.first(),
                sourceEntries = sampleSources(),
            )
        }
        showOnTv()

        // Primary Play action holds initial focus on Detail.
        compose.onNodeWithTag("tv-detail-play").assertIsDisplayed()
        compose.onNodeWithTag("tv-detail-play").assertIsFocused()
        screenshot("tv-detail")

        // Move right onto Sources button and open the centered Sources overlay.
        sendKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.waitForIdle()
        compose.onNodeWithTag("tv-detail-sources").assertIsFocused()
        sendKey(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitForIdle()
        waitShort()

        logFocus("sources: open")
        screenshot("tv-sources")
        compose.onNodeWithTag("source-row-0").assertIsDisplayed()
        compose.onNodeWithTag("source-row-0").assertIsFocused()
        screenshot("tv-sources")

        // Move down to the second source row, then select it to start playback.
        sendKey(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.waitForIdle()
        compose.onNodeWithTag("source-row-1").assertIsFocused()
        sendKey(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitForIdle()
        waitShort()
        assertNotNull("Selecting a source row should invoke play()", fakeModel.playedSource)
    }

    @Test
    fun libraryScreenRendersFullTvGridAndClosesOnBack() {
        fakeModel.update { it.copy(libraryOpen = true) }
        showOnTv()
        logFocus("library: open")
        screenshot("tv-library")
        compose.onAllNodesWithText("Library").onFirst().assertIsDisplayed()
        compose.onNodeWithText("Sort: Recent").assertExists()
        compose.onNodeWithText("Movies").assertExists()

        // The first poster holds the ring; Right moves across the grid; Back closes Library.
        compose.onAllNodesWithText("Dune: Part Two").onFirst().assertIsFocused()
        sendKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.waitForIdle()
        compose.onAllNodesWithText("Severance").onFirst().assertIsFocused()
        sendKey(KeyEvent.KEYCODE_BACK)
        compose.waitForIdle()
        assertFalse(fakeModel.state.value.libraryOpen)
    }

    @Test
    fun settingsScreenNavigatesSplitPanesAndExposesTvLayoutOption() {
        fakeModel.update { it.copy(tab = AppTab.SETTINGS) }
        showOnTv()

        compose.onAllNodesWithText("Settings").onFirst().assertIsDisplayed()
        compose.onNodeWithText("Sign in to Stremio").assertIsFocused()
        // Move down the index to "Layout" and open it.
        moveDownUntil("settings: index", "Layout")
        sendKey(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitForIdle()
        waitShort()
        logFocus("settings: layout page")
        screenshot("tv-settings")
        compose.onNodeWithText("Ten-foot layout with D-pad focus.").assertIsDisplayed()
        compose.onAllNodesWithText("Layout").onFirst().assertIsFocused()

        // Right crosses from the index into the page pane; the TV layout is one D-pad step away.
        sendKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.waitForIdle()
        assertOneOfFocused("settings: into the page", "Automatic", "Phone", "Tablet", "TV")
        repeat(3) {
            sendKey(KeyEvent.KEYCODE_DPAD_DOWN)
            compose.waitForIdle()
        }
        compose.onNodeWithText("Ten-foot layout with D-pad focus.").assertIsFocused()
        screenshot("tv-settings-layout-tv")
        sendKey(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitForIdle()
        assertEquals(LayoutMode.TV, fakeModel.state.value.settings.layoutMode)
    }

    @Test
    fun playerHandlesDpadSeekVolumePlayPauseBackAndSubtitleAudioMenus() {
        fakeModel.setProgress(PlayerProgress(positionMs = 1_800_000L, bufferedMs = 2_400_000L, durationMs = 7_200_000L))
        fakeModel.update {
            it.copy(
                playback = PlaybackUi(
                    visible = true,
                    expanded = true,
                    title = "Interstellar · 4K HDR",
                    playing = true,
                    positionMs = 1_800_000L,
                    durationMs = 7_200_000L,
                    bufferedMs = 2_400_000L,
                    sourceLabel = "2160p · BluRay · Atmos",
                    seriesId = "tt0816692",
                    hasPrevious = true,
                    hasNext = true,
                ),
                engineStatus = EngineStatus(phase = EnginePhase.READY, peers = 18),
                audioTracks = listOf(
                    PlayerTrack("a0", "English", selected = true, detail = "E-AC-3 · 5.1"),
                    PlayerTrack("a1", "Spanish", selected = false, detail = "AAC · Stereo"),
                ),
                subtitleTracks = listOf(
                    PlayerTrack("text:off", "Off", selected = false),
                    PlayerTrack("s0", "English", selected = true, detail = "SRT", badges = listOf("SDH")),
                    PlayerTrack("s1", "French", selected = false, detail = "SRT"),
                ),
                addonSubtitles = listOf(
                    SubtitleOption("sub-en", "https://example.invalid/en.srt", "en", "OpenSubtitles"),
                ),
            )
        }
        showOnTv()

        // Scrim opens with Play/Pause focused.
        compose.onNodeWithTag("tv-player-play").assertIsDisplayed()
        compose.onNodeWithTag("tv-player-play").assertIsFocused()
        screenshot("tv-player-scrim")

        // First Back hides the scrim without leaving the player.
        sendKey(KeyEvent.KEYCODE_BACK)
        compose.waitForIdle()
        waitShort()
        assertEquals(0, fakeModel.minimizeCalls)

        // D-pad Right seeks +10s with seek puff; D-pad Left seeks -10s.
        sendKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.waitForIdle()
        assertEquals(1_810_000L, fakeModel.lastSeekMs)
        compose.onNodeWithTag("tv-seek-puff").assertIsDisplayed()

        sendKey(KeyEvent.KEYCODE_DPAD_LEFT)
        compose.waitForIdle()
        assertEquals(1_800_000L, fakeModel.lastSeekMs)

        // D-pad Up adjusts volume and reveals volume HUD.
        sendKey(KeyEvent.KEYCODE_DPAD_UP)
        compose.waitForIdle()
        compose.onNodeWithTag("tv-volume-hud").assertIsDisplayed()

        // Media Play/Pause toggles playback and reveals scrim.
        sendKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        compose.waitForIdle()
        waitShort()
        assertTrue(fakeModel.togglePlaybackCalls >= 1)
        compose.onNodeWithTag("tv-player-play").assertIsDisplayed()

        // Captions key opens the existing Subtitles sheet with D-pad focus.
        sendKey(KeyEvent.KEYCODE_CAPTIONS)
        compose.waitForIdle()
        waitShort()
        compose.onNodeWithText("In this stream").assertIsDisplayed()
        screenshot("tv-player-subtitles")

        // Back closes the subtitle sheet without exiting playback.
        sendKey(KeyEvent.KEYCODE_BACK)
        compose.waitForIdle()
        waitShort()
        assertEquals(0, fakeModel.minimizeCalls)

        // Navigate down from Play/Pause -> Seekbar -> bottom pills row, then across to Audio.
        logFocus("player: after the subtitle sheet closed")
        compose.onNodeWithTag("tv-player-play").assertIsFocused()
        sendKey(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.waitForIdle()
        compose.onNodeWithTag("tv-player-seekbar").assertIsFocused()
        sendKey(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.waitForIdle()
        sendKey(KeyEvent.KEYCODE_DPAD_LEFT)
        sendKey(KeyEvent.KEYCODE_DPAD_LEFT)
        compose.waitForIdle()
        compose.onNodeWithTag("tv-player-subtitles").assertIsFocused()
        sendKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.waitForIdle()
        compose.onNodeWithTag("tv-player-audio").assertIsFocused()
        sendKey(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitForIdle()
        waitShort()
        compose.onNodeWithText("Audio tracks").assertIsDisplayed()
        sendKey(KeyEvent.KEYCODE_BACK)
        compose.waitForIdle()
        waitShort()

        // Back hides scrim, second Back leaves the player.
        sendKey(KeyEvent.KEYCODE_BACK)
        compose.waitForIdle()
        waitShort()
        assertEquals(0, fakeModel.minimizeCalls)
        sendKey(KeyEvent.KEYCODE_BACK)
        compose.waitForIdle()
        assertTrue("A second Back should leave the player", fakeModel.minimizeCalls >= 1)
    }

    @Test
    fun togetherJoinsWithKeypadAndKeyboardAndDisplaysHostRoomQr() {
        fakeModel.update {
            it.copy(
                tab = AppTab.PARTY,
                settings = it.settings.copy(name = "Living Room", namePrompted = true),
            )
        }
        showOnTv()
        // Together opens with the ring on the first row, "Host a room".
        compose.onNodeWithTag("tv-host-row").assertIsFocused()

        // Move right from "Host a room" to "Enter room code" and open the TV keypad sheet.
        sendKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.waitForIdle()
        compose.onNodeWithTag("tv-join-row").assertIsFocused()
        sendKey(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitForIdle()
        waitShort()

        compose.onNodeWithTag("tv-code-cells").assertIsDisplayed()
        compose.onNodeWithTag("tv-key-A").assertIsFocused()

        // Type six characters ("ABCDEF") using D-pad keys alone.
        repeat(6) { index ->
            sendKey(KeyEvent.KEYCODE_DPAD_CENTER)
            compose.waitForIdle()
            if (index < 5) {
                sendKey(KeyEvent.KEYCODE_DPAD_RIGHT)
                compose.waitForIdle()
            }
        }
        screenshot("tv-together-join")

        // Switch to on-screen keyboard entry to verify IME path works.
        repeat(4) {
            sendKey(KeyEvent.KEYCODE_DPAD_DOWN)
            compose.waitForIdle()
        }
        compose.onNodeWithTag("tv-key-keyboard").assertIsFocused()
        sendKey(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitForIdle()
        waitShort()
        compose.onNode(hasSetTextAction()).assertIsDisplayed()

        // Back closes the on-screen keyboard first; a second Back returns to the keypad.
        sendKey(KeyEvent.KEYCODE_BACK)
        compose.waitForIdle()
        waitShort()
        if (compose.onAllNodesWithTag("tv-key-A", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()) {
            sendKey(KeyEvent.KEYCODE_BACK)
            compose.waitForIdle()
            waitShort()
        }
        waitLong()
        logFocus("together: back on the keypad")
        compose.onNodeWithTag("tv-key-A").assertIsFocused()
        screenshot("tv-together-keyboard-back")
        repeat(5) {
            sendKey(KeyEvent.KEYCODE_DPAD_DOWN)
            compose.waitForIdle()
        }
        sendKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.waitForIdle()
        sendKey(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitForIdle()
        assertTrue("Expected a valid 6-character code join, got '${fakeModel.joinedCode}'", RoomCode.isValid(fakeModel.joinedCode.orEmpty()))

        // Render active host room on TV: large code, inline QR, roster and focusable guest request.
        fakeModel.update {
            it.copy(
                room = RoomSession(
                    role = RoomRole.HOST,
                    phase = RoomPhase.LIVE,
                    code = "K7M2PX",
                    local = false,
                    participants = listOf(
                        Participant("host", "Living Room", self = true, connected = true),
                        Participant("g1", "Alex", connected = true),
                    ),
                    requests = listOf(
                        GuestRequest(
                            id = "r1",
                            kind = "movie",
                            name = "Alex",
                            payload = MovieRequest("tt15239678", "Dune: Part Two"),
                        ),
                    ),
                ),
            )
        }
        compose.waitForIdle()
        waitShort()
        compose.onNodeWithText("K7M2PX").assertIsDisplayed()
        compose.onNodeWithText("Scan with Tandem on a phone").assertIsDisplayed()
        compose.onNodeWithText("Allow").assertIsDisplayed()
        screenshot("tv-together-host")
    }

    @Test
    fun phoneModeRetainsFourTabBottomBarWithoutTvRail() {
        fakeModel.update { it.copy(settings = it.settings.copy(layoutMode = LayoutMode.PHONE)) }
        compose.setContent { TandemApp(fakeModel) }
        compose.waitForIdle()

        compose.onNodeWithTag("tv-rail-library").assertDoesNotExist()
        compose.onNodeWithTag("tv-rail-discover").assertDoesNotExist()
        compose.onAllNodesWithText("Discover").onFirst().assertIsDisplayed()
        compose.onAllNodesWithText("Settings").onFirst().assertIsDisplayed()
    }

    /** Every node holding focus right now, as its tag, text or description. */
    private fun focusedLabels(): List<String> = compose
        .onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Focused))
        .fetchSemanticsNodes()
        .filter { it.config[SemanticsProperties.Focused] == true }
        .map(::label)

    private fun label(node: SemanticsNode): String =
        node.config.getOrNull(SemanticsProperties.TestTag)
            ?: node.config.getOrNull(SemanticsProperties.Text)?.joinToString("|") { it.text }
            ?: node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString("|")
            ?: "#${node.id} ${node.config.toString().take(160)}"

    private fun logFocus(step: String) {
        android.util.Log.d("TandemTvFocus", "[$step] focused=${focusedLabels()}")
    }

    private fun assertOneOfFocused(step: String, vararg labels: String) {
        logFocus(step)
        val focused = focusedLabels()
        assertTrue("$step: expected focus on one of $labels, found $focused", focused.any { held -> labels.any { held.contains(it) } })
    }

    /** Steps Down until one of [labels] holds the ring; lazy lists may need a step to compose the next row. */
    private fun moveDownUntil(step: String, vararg labels: String) {
        repeat(12) {
            val focused = focusedLabels()
            if (focused.any { held -> labels.any { held.contains(it) } }) return
            sendKey(KeyEvent.KEYCODE_DPAD_DOWN)
            compose.waitForIdle()
        }
        assertOneOfFocused(step, *labels)
    }

    private fun sendKey(keyCode: Int) {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(keyCode)
        Thread.sleep(90)
    }

    private fun waitShort() {
        Thread.sleep(350)
        compose.waitForIdle()
    }

    private fun waitLong() {
        Thread.sleep(1000)
        compose.waitForIdle()
    }

    private fun screenshot(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val dir = File(instrumentation.targetContext.getExternalFilesDir(null), "tv-screenshots").apply { mkdirs() }
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: error("Screenshot unavailable")
        assertEquals("Expected 1920px wide TV screenshot", 1920, bitmap.width)
        assertEquals("Expected 1080px tall TV screenshot", 1080, bitmap.height)
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        // The connected-test runner uninstalls the app (and its external files) afterwards; the
        // public pictures folder survives that so CI can pull the shots.
        runCatching {
            val public = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "tandem-tv").apply { mkdirs() }
            File(public, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        bitmap.recycle()
    }
}

/** Deterministic local artwork so 1920x1080 CI screenshots render sharp posters with zero network calls. */
private class TestArtwork(cacheDir: File) {
    private val dir = File(cacheDir, "tv-test-art").apply { mkdirs() }

    fun poster(id: String, title: String, topColor: Int, bottomColor: Int, tag: String = ""): String {
        val file = File(dir, "$id.png")
        if (!file.exists()) {
            val bmp = Bitmap.createBitmap(400, 600, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, 0f, 400f, 600f, topColor, bottomColor, Shader.TileMode.CLAMP)
            }
            canvas.drawRect(0f, 0f, 400f, 600f, bg)
            val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x26FFFFFF }
            canvas.drawCircle(310f, 150f, 150f, glow)
            val band = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, 340f, 0f, 600f, 0x000B0B0C, 0xE60B0B0C.toInt(), Shader.TileMode.CLAMP)
            }
            canvas.drawRect(0f, 340f, 400f, 600f, band)
            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFE6E6EA.toInt()
                textSize = 42f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            }
            val lines = title.split(" ").chunked(2).map { it.joinToString(" ") }.take(3)
            var y = 440f
            for (line in lines) {
                canvas.drawText(line.take(15), 28f, y, titlePaint)
                y += 48f
            }
            if (tag.isNotBlank()) {
                val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCC0B0B0C.toInt() }
                canvas.drawRoundRect(RectF(26f, 26f, 146f, 68f), 14f, 14f, pill)
                val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = 0xFF409CFF.toInt()
                    textSize = 24f
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                }
                canvas.drawText(tag, 42f, 55f, tagPaint)
            }
            file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 92, it) }
            bmp.recycle()
        }
        return file.toURI().toString()
    }

    fun backdrop(id: String, topColor: Int, bottomColor: Int): String {
        val file = File(dir, "$id-bg.png")
        if (!file.exists()) {
            val bmp = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, 0f, 1280f, 720f, topColor, bottomColor, Shader.TileMode.CLAMP)
            }
            canvas.drawRect(0f, 0f, 1280f, 720f, bg)
            val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x22409CFF }
            canvas.drawCircle(960f, 240f, 340f, halo)
            file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
            bmp.recycle()
        }
        return file.toURI().toString()
    }
}

private fun sampleMovies(art: TestArtwork): List<MediaItem> = listOf(
    MediaItem("tt15239678", "Dune: Part Two", "movie", art.poster("dune2", "Dune: Part Two", 0xFF8C5A2B.toInt(), 0xFF1F1610.toInt(), "4K HDR"), releaseInfo = "2024", imdbRating = "8.5"),
    MediaItem("tt0816692", "Interstellar", "movie", art.poster("interstellar", "Interstellar", 0xFF1D3A5F.toInt(), 0xFF0A101A.toInt(), "IMAX"), releaseInfo = "2014", imdbRating = "8.7"),
    MediaItem("tt15398776", "Oppenheimer", "movie", art.poster("oppenheimer", "Oppenheimer", 0xFF9C3B19.toInt(), 0xFF1A0F0B.toInt(), "4K"), releaseInfo = "2023", imdbRating = "8.3"),
    MediaItem("tt1856101", "Blade Runner 2049", "movie", art.poster("br2049", "Blade Runner 2049", 0xFF9E5A31.toInt(), 0xFF18222B.toInt(), "HDR10"), releaseInfo = "2017", imdbRating = "8.0"),
    MediaItem("tt2543164", "Arrival", "movie", art.poster("arrival", "Arrival", 0xFF455763.toInt(), 0xFF12171C.toInt(), "HD"), releaseInfo = "2016", imdbRating = "7.9"),
    MediaItem("tt1375666", "Inception", "movie", art.poster("inception", "Inception", 0xFF28425B.toInt(), 0xFF0F141A.toInt(), "4K"), releaseInfo = "2010", imdbRating = "8.8"),
    MediaItem("tt4633694", "Into the Spider-Verse", "movie", art.poster("spider", "Into the Spider-Verse", 0xFF7A1D3D.toInt(), 0xFF141024.toInt(), "4K"), releaseInfo = "2018", imdbRating = "8.4"),
)

private fun sampleSeries(art: TestArtwork): List<MediaItem> = listOf(
    MediaItem("tt11280740", "Severance", "series", art.poster("severance", "Severance", 0xFF1E524E.toInt(), 0xFF0D1719.toInt(), "SERIES"), releaseInfo = "2022–", imdbRating = "8.7"),
    MediaItem("tt9253284", "Andor", "series", art.poster("andor", "Andor", 0xFF6B3A26.toInt(), 0xFF131318.toInt(), "4K"), releaseInfo = "2022–", imdbRating = "8.4"),
    MediaItem("tt3581920", "The Last of Us", "series", art.poster("tlou", "The Last of Us", 0xFF394F34.toInt(), 0xFF111510.toInt(), "HDR"), releaseInfo = "2023–", imdbRating = "8.7"),
    MediaItem("tt14688458", "Silo", "series", art.poster("silo", "Silo", 0xFF4E4B42.toInt(), 0xFF141311.toInt(), "4K"), releaseInfo = "2023–", imdbRating = "8.1"),
    MediaItem("tt2788316", "Shogun", "series", art.poster("shogun", "Shogun", 0xFF6E2424.toInt(), 0xFF150E10.toInt(), "4K"), releaseInfo = "2024", imdbRating = "8.6"),
    MediaItem("tt0903747", "Breaking Bad", "series", art.poster("bb", "Breaking Bad", 0xFF3C5F29.toInt(), 0xFF10170E.toInt(), "HD"), releaseInfo = "2008–2013", imdbRating = "9.5"),
)

private fun sampleSeriesDetail(art: TestArtwork): MediaItem = MediaItem(
    id = "tt11280740",
    name = "Severance",
    type = "series",
    poster = art.poster("severance", "Severance", 0xFF1E524E.toInt(), 0xFF0D1719.toInt(), "SERIES"),
    background = art.backdrop("severance", 0xFF1E524E.toInt(), 0xFF0B0B0C.toInt()),
    description = "Mark leads a team of office workers whose memories have been surgically divided between their work and personal lives.",
    releaseInfo = "2022–",
    imdbRating = "8.7",
    runtime = "50 min",
    genres = listOf("Drama", "Mystery", "Sci-Fi"),
    cast = listOf("Adam Scott", "Zach Cherry", "Britt Lower", "Tramell Tillman", "John Turturro"),
    director = listOf("Ben Stiller"),
    trailer = "xEQP4VVuyrY",
    videos = listOf(
        Episode("ep1", "Good News About Hell", season = 1, episode = 1, overview = "Mark is promoted to lead a team of four employees at Lumon Industries.", thumbnail = art.backdrop("ep1", 0xFF214A47.toInt(), 0xFF111417.toInt())),
        Episode("ep2", "Half Loop", season = 1, episode = 2, overview = "The team trains new hire Helly on macrodata refinement.", thumbnail = art.backdrop("ep2", 0xFF284359.toInt(), 0xFF101216.toInt())),
        Episode("ep3", "In Perpetuity", season = 1, episode = 3, overview = "Mark takes the team on a trip to the Perpetuity Wing.", thumbnail = art.backdrop("ep3", 0xFF3A3452.toInt(), 0xFF121018.toInt())),
        Episode("ep4", "Hello, Ms. Cobel", season = 2, episode = 1, overview = "Mark returns to work under different circumstances.", thumbnail = art.backdrop("ep4", 0xFF1E4438.toInt(), 0xFF0F1312.toInt())),
    ),
)

private fun sampleSources(): List<SourceEntry> = listOf(
    SourceEntry(
        key = "src-0",
        source = StreamOption(name = "Torrentio\n4K", title = "Severance.S01E01.2160p.ATVP.WEB-DL.DDP5.1.HDR.HEVC", infoHash = "a".repeat(40)),
        info = ReleaseInfo(title = "Severance S01E01", year = "2022", quality = "4K", vision = "HDR10", audio = "DDP 5.1", codec = "HEVC", source = "WEB", size = "5.8 GB", seeders = 412, provider = "Torrentio", languages = listOf("EN")),
    ),
    SourceEntry(
        key = "src-1",
        source = StreamOption(name = "Torrentio\n1080p", title = "Severance.S01E01.1080p.BluRay.x264.AAC", infoHash = "b".repeat(40)),
        info = ReleaseInfo(title = "Severance S01E01", year = "2022", quality = "1080p", audio = "AAC", codec = "H.264", source = "BluRay", size = "2.1 GB", seeders = 685, provider = "Torrentio", languages = listOf("EN", "Multi")),
    ),
    SourceEntry(
        key = "src-2",
        source = StreamOption(name = "Torrentio\n720p", title = "Severance.S01E01.720p.WEB-DL.H264", infoHash = "c".repeat(40)),
        info = ReleaseInfo(title = "Severance S01E01", year = "2022", quality = "720p", audio = "AAC", codec = "H.264", source = "WEB", size = "940 MB", seeders = 190, provider = "Torrentio", languages = listOf("EN")),
    ),
)

private fun buildSampleState(art: TestArtwork): UiState {
    val movies = sampleMovies(art)
    val series = sampleSeries(art)
    return UiState(
        tab = AppTab.DISCOVER,
        settingsLoaded = true,
        loadingHome = false,
        settings = AppSettings(name = "Living Room", namePrompted = true, layoutMode = LayoutMode.AUTO),
        continueWatching = listOf(
            ContinueItem(movies[0], positionMs = 3_400_000L, durationMs = 9_960_000L),
            ContinueItem(series[0], Episode("ep1", "Good News About Hell", 1, 2), positionMs = 1_500_000L, durationMs = 3_100_000L),
            ContinueItem(movies[1], positionMs = 4_200_000L, durationMs = 10_140_000L),
        ),
        library = listOf(movies[0], series[0], movies[1], series[1], movies[3], series[4]),
        watched = setOf("tt0816692|movie", "tt11280740|1|1"),
        rails = listOf(
            CatalogRail("trending", "Trending now", "mixed", listOf(movies[0], series[0], movies[2], series[1], movies[3], series[2], movies[4])),
            CatalogRail("popular-movies", "Popular movies", "movie", movies),
            CatalogRail("popular-series", "Popular series", "series", series),
        ),
        addons = listOf(
            InstalledAddon(
                transportUrl = "https://v3-cinemeta.strem.io",
                manifestJson = """{"id":"com.linvo.cinemeta","version":"3.0.13","name":"Cinemeta","description":"Official metadata","resources":["catalog","meta"],"types":["movie","series"]}""",
                enabled = true,
                resources = listOf("catalog", "meta"),
            ),
            InstalledAddon(
                transportUrl = "https://torrentio.strem.fun",
                manifestJson = """{"id":"com.stremio.torrentio.addon","version":"0.0.14","name":"Torrentio","description":"Torrent streams","resources":["stream"],"types":["movie","series"]}""",
                enabled = true,
                resources = listOf("stream"),
            ),
        ),
    )
}

private class FakeTandemModel(
    override val player: ExoPlayer,
    initial: UiState,
) : TandemModel {
    private val _state = MutableStateFlow(initial)
    override val state = _state.asStateFlow()
    private val _progress = MutableStateFlow(PlayerProgress())
    override val progress = _progress.asStateFlow()
    private val _cues = MutableStateFlow<List<Cue>>(emptyList())
    override val cues = _cues.asStateFlow()

    var openedMedia: MediaItem? = null
    var playedSource: StreamOption? = null
    var lastSeekMs: Long? = null
    var togglePlaybackCalls = 0
    var minimizeCalls = 0
    var joinedCode: String? = null

    fun update(transform: (UiState) -> UiState) = _state.update(transform)
    fun setProgress(value: PlayerProgress) { _progress.value = value }

    override fun onFirstFrame() {}
    override fun selectTab(tab: AppTab) = _state.update { it.copy(tab = tab, libraryOpen = false, detail = null) }
    override fun refreshHome() {}
    override fun search(query: String) = _state.update { it.copy(query = query) }
    override fun openMedia(item: MediaItem) {
        openedMedia = item
        _state.update { it.copy(detail = item, loadingDetail = false, libraryOpen = false) }
    }
    override fun closeDetail() = _state.update { it.copy(detail = null, sourceSheet = false) }
    override fun selectSeason(season: Int) = _state.update { it.copy(selectedSeason = season) }
    override fun selectEpisode(episode: Episode) = _state.update { it.copy(selectedEpisode = episode, sourceSheet = true) }
    override fun focusSearch() = _state.update { it.copy(tab = AppTab.SEARCH, searchFocus = it.searchFocus + 1) }
    override fun openImdb(id: String, fullCredits: Boolean) {}
    override fun showSources() = _state.update { it.copy(sourceSheet = true) }
    override fun dismissSources() = _state.update { it.copy(sourceSheet = false) }
    override fun play(source: StreamOption) {
        playedSource = source
        _state.update { it.copy(sourceSheet = false) }
    }
    override fun closePlayer() = _state.update { it.copy(playback = PlaybackUi()) }
    override fun minimizePlayer() {
        minimizeCalls++
        _state.update { it.copy(playback = PlaybackUi()) }
    }
    override fun expandPlayer() = _state.update { it.copy(playback = it.playback.copy(visible = true, expanded = true)) }
    override fun togglePlayback() {
        togglePlaybackCalls++
        _state.update { it.copy(playback = it.playback.copy(playing = !it.playback.playing)) }
    }
    override fun seekTo(positionMs: Long) {
        lastSeekMs = positionMs
        _progress.update { it.copy(positionMs = positionMs) }
    }
    override fun retryPlayback() {}
    override fun useBuiltInEngine() {}
    override fun selectTrack(id: String) {}
    override fun refreshTracks() {}
    override fun nextEpisode() {}
    override fun previousEpisode() {}
    override fun hostRoom() {}
    override fun joinRoom(raw: String) {
        joinedCode = raw
        _state.update { it.copy(joinDraft = raw) }
    }
    override fun handleJoinLink(raw: String) = joinRoom(raw)
    override fun updateJoinDraft(value: String) = _state.update { it.copy(joinDraft = value) }
    override fun retryJoin() {}
    override fun leaveRoom() = _state.update { it.copy(room = RoomSession(), roomSheet = false) }
    override fun request(kind: String) {}
    override fun requestMovie(item: MediaItem) {}
    override fun requestTitle() {}
    override fun resolve(id: String, accepted: Boolean) {}
    override fun dismissRequestToast() = _state.update { it.copy(requestToast = null) }
    override fun kick(id: String) {}
    override fun showRoom(show: Boolean) = _state.update { it.copy(roomSheet = show) }
    override fun updateSettings(settings: AppSettings) = _state.update { it.copy(settings = settings) }
    override fun setLayoutMode(mode: LayoutMode) = _state.update { it.copy(settings = it.settings.copy(layoutMode = mode)) }
    override fun showSubtitleSettings(show: Boolean) = _state.update { it.copy(subtitleSheet = show) }
    override fun updateSubtitleStyle(persist: Boolean, change: (SubtitleStyle) -> SubtitleStyle) =
        _state.update { it.copy(settings = it.settings.copy(subtitles = change(it.settings.subtitles))) }
    override fun selectEnginePreset(preset: EnginePreset) {}
    override fun saveProfileName(name: String) = _state.update { it.copy(settings = it.settings.copy(name = name, namePrompted = true), profilePrompt = false) }
    override fun openProfilePrompt() = _state.update { it.copy(profilePrompt = true) }
    override fun dismissProfilePrompt() = _state.update { it.copy(profilePrompt = false, profileDismissed = true) }
    override fun probeEngine() {}
    override fun openStremio() {}
    override fun clearMessage() = _state.update { it.copy(message = null) }
    override fun checkForUpdates() {}
    override fun showUpdateSheet(show: Boolean) = _state.update { it.copy(updateSheet = show) }
    override fun downloadUpdate() {}
    override fun installUpdate() {}
    override fun openUpdatePage() {}
    override fun dismissUpdate() {}
    override fun toggleLibrary(item: MediaItem) {}
    override fun addToLibrary(item: MediaItem) {}
    override fun toggleWatched(key: String, item: MediaItem?) {}
    override fun openContinue(entry: ContinueItem) = openMedia(entry.item)
    override fun resumeContinue(entry: ContinueItem) = openMedia(entry.item)
    override fun openContinueDetails(entry: ContinueItem) = openMedia(entry.item)
    override fun removeFromContinueWatching(key: String) {}
    override fun refreshStorage() {}
    override fun clearStorage(bucketId: String) {}
    override fun showAccount(show: Boolean) = _state.update { it.copy(accountSheet = show) }
    override fun signIn(email: String, password: String) {}
    override fun signInWithToken(token: String) {}
    override fun startLinkSignIn() {}
    override fun cancelLinkSignIn() {}
    override fun signOut() {}
    override fun syncNow() {}
    override fun setLibrarySource(source: LibrarySource) = _state.update { it.copy(settings = it.settings.copy(librarySource = source)) }
    override fun openLibrary() = _state.update { it.copy(libraryOpen = true) }
    override fun closeLibrary() = _state.update { it.copy(libraryOpen = false) }
    override fun showLibraryActions(id: String?) = _state.update { it.copy(libraryActionsFor = id) }
    override fun removeFromLibrary(item: MediaItem) {}
    override fun showAddons(show: Boolean) = _state.update { it.copy(addonSheet = show) }
    override fun addAddon(url: String) {}
    override fun removeAddon(transportUrl: String) {}
    override fun toggleAddon(transportUrl: String, enabled: Boolean) {}
    override fun moveAddon(transportUrl: String, up: Boolean) {}
    override fun setAddonEditing(editing: Boolean) = _state.update { it.copy(addonEditing = editing) }
    override fun configureAddon(transportUrl: String) {}
    override fun showAddonHub(show: Boolean) = _state.update { it.copy(addonHubVisible = show) }
    override fun refreshAddonHub() {}
    override fun selectSubtitle(subtitle: SubtitleOption?) = _state.update { it.copy(selectedSubtitle = subtitle?.id) }
}
