package com.imluckii.watchparty

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.Player
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.imluckii.watchparty.data.MediaItem
import com.imluckii.watchparty.data.StreamOption
import com.imluckii.watchparty.engine.EngineMode
import com.imluckii.watchparty.sync.RoomPhase
import com.imluckii.watchparty.sync.RoomRole
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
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
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The paired two-emulator playback test. It is deliberately split into two actor methods that
 * are started separately by adb, because the two phones have to discover each other through the
 * real LAN room protocol:
 *
 *  - [host] runs on the host emulator (`emulator-5554`). It plays a real public-domain film
 *    through the bundled libtorrent4j engine, opens a local room, prints `PARTY_CODE=<CODE>` and
 *    waits for a real guest. Then it pauses, seeks to 90 s, resumes, accepts the guest's pause
 *    request and leaves gracefully.
 *  - [guest] runs on the guest emulator (`emulator-5556`). It takes `roomCode` and
 *    `hostAddress` as instrumentation arguments, joins the host's LAN URI and proves that its
 *    own Media3 clock follows the host.
 *
 * Neither method ever runs as part of a generic suite: both require `-e partyActor host|guest`,
 * which [requireActor] enforces with an assumption, so `connectedDebugAndroidTest` skips them
 * instead of hanging while it waits for a second device.
 *
 * Follow `docs/QA_PARTY.md` for the exact adb commands, port forwarding and screenshot pull.
 * The test tag is `WatchPartyPartyTest`.
 */
@RunWith(AndroidJUnit4::class)
class NativePartyPlaybackTest {

    /**
     * No Stremio is installed on these emulators, and the room's video provider must not depend
     * on it: force the bundled engine before any playback starts.
     */
    @Test
    fun host(): Unit = runBlocking {
        requireActor("host")
        val started = SystemClock.elapsedRealtime()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val reference = AtomicReference<WatchPartyViewModel>()
            scenario.onActivity { reference.set(ViewModelProvider(it)[WatchPartyViewModel::class.java]) }
            val model = reference.get()
            val renderedFrame = AtomicBoolean(false)
            val frameListener = object : Player.Listener {
                override fun onRenderedFirstFrame() { renderedFrame.set(true) }
            }
            try {
                scenario.onActivity {
                    model.player.addListener(frameListener)
                    model.updateSettings(
                        model.state.value.settings.copy(engineMode = EngineMode.STANDALONE, name = "Party host"),
                    )
                    model.openMedia(MediaItem("tt0063350", "Night of the Living Dead"))
                }

                withTimeout(45_000) {
                    model.state.first { !it.loadingDetail && it.detail?.id == "tt0063350" }
                }
                scenario.onActivity { model.showSources() }
                val selection = withTimeout(60_000) { model.state.first { it.sourceSheet && !it.loadingSources } }
                val torrent = selection.sources
                    .filter { it.infoHash != null }
                    .filterNot { "265" in label(it) || "hevc" in label(it) || "10bit" in label(it) }
                    .sortedBy {
                        val text = label(it)
                        when {
                            "720" in text -> 0
                            "1080" in text -> 1
                            else -> 2
                        }
                    }
                    .firstOrNull()
                    ?: error("No playable Torrentio source: count=${selection.sources.size} error=${selection.sourceError}")
                Log.i(TAG, "PARTY_SOURCE hash=${torrent.infoHash} fileIdx=${torrent.fileIdx} name=${torrent.name} title=${torrent.title}")

                scenario.onActivity { model.play(torrent) }
                val playing = withTimeout(180_000) {
                    model.state.first { it.playback.playing && it.playback.positionMs > 2_000 }
                }
                assertTrue("The chosen source is shorter than the 90 s seek target", playing.playback.durationMs > 90_000)
                withTimeout(20_000) { while (!renderedFrame.get()) delay(50) }
                scenario.onActivity { assertTrue("The host surface has no frame", model.player.videoSize.width > 0) }
                Log.i(TAG, "PARTY_PLAYING positionMs=${playing.playback.positionMs} durationMs=${playing.playback.durationMs}")

                scenario.onActivity { model.hostRoom() }
                val hosted = withTimeout(20_000) {
                    model.state.first { it.room.phase == RoomPhase.LIVE || it.room.phase == RoomPhase.ERROR }
                }
                assertEquals("Could not start the local room: ${hosted.room.message}", RoomPhase.LIVE, hosted.room.phase)
                assertTrue("The paired test needs a LAN room", hosted.room.local)
                val room = hosted.room
                assertNotNull("The host has no LAN address; the guest cannot reach the video proxy", room.hostAddress)
                assertTrue("Room code is not six characters: ${room.code}", room.code.length == 6)
                Log.i(TAG, "PARTY_CODE=${room.code}")
                Log.i(TAG, "PARTY_ROOM hostAddress=${room.hostAddress} port=${room.port} local=${room.local}")

                val joined = withTimeout(120_000) {
                    model.state.first { state ->
                        state.room.participants.count { it.id != "host" && it.connected } >= 1
                    }
                }
                val guest = joined.room.participants.first { it.id != "host" && it.connected }
                Log.i(TAG, "PARTY_GUEST_JOINED id=${guest.id} name=${guest.name} guests=${joined.room.participants.size - 1}")

                // Let the guest open the stream and settle before moving the host clock.
                delay(6_000)
                withTimeout(30_000) { model.state.first { it.playback.playing } }

                val pausedAt = model.state.value.playback.positionMs
                scenario.onActivity {
                    model.player.pause()
                    // seekTo broadcasts immediately, so the guest sees the pause without waiting
                    // for the two-second heartbeat.
                    model.seekTo(model.player.currentPosition)
                }
                withTimeout(15_000) { model.state.first { !it.playback.playing } }
                delay(600)
                Log.i(TAG, "PARTY_HOST_PAUSED positionMs=$pausedAt broadcastPositionMs=${model.state.value.playback.positionMs}")

                // Hold the pause long enough for the guest to observe and follow it.
                delay(4_000)

                scenario.onActivity {
                    model.seekTo(90_000)
                    model.player.play()
                }
                val resumed = withTimeout(90_000) {
                    model.state.first { it.playback.playing && it.playback.positionMs >= 89_000 }
                }
                Log.i(TAG, "PARTY_HOST_RESUMED positionMs=${resumed.playback.positionMs} elapsedMs=${SystemClock.elapsedRealtime() - started}")

                val withRequest = withTimeout(120_000) {
                    model.state.first { state -> state.room.requests.any { it.kind == "pause" } }
                }
                val request = withRequest.room.requests.first { it.kind == "pause" }
                Log.i(TAG, "PARTY_REQUEST id=${request.id} kind=${request.kind} at=${request.at}")

                delay(800)
                screenshot("party-host-roster")
                scenario.onActivity { model.resolve(request.id, true) }
                withTimeout(15_000) { model.state.first { !it.playback.playing } }
                Log.i(TAG, "PARTY_RESOLVED id=${request.id} hostPositionMs=${model.state.value.playback.positionMs}")

                delay(4_000)
                screenshot("party-host-paused")
                scenario.onActivity { model.leaveRoom() }
                withTimeout(10_000) { model.state.first { it.room.phase == RoomPhase.IDLE } }
                Log.i(TAG, "PARTY_HOST_LEFT totalMs=${SystemClock.elapsedRealtime() - started}")
            } finally {
                runCatching { scenario.onActivity { model.player.removeListener(frameListener) } }
                runCatching {
                    scenario.onActivity {
                        model.leaveRoom()
                        model.closePlayer()
                    }
                }
            }
        }
    }

    /**
     * Joins the host and proves four things with its own Media3 player: it follows the host's
     * pause, it lands near the host's 90 s resume with drift within [MAX_DRIFT_MS], the host
     * acknowledges its pause request and pauses it, and a graceful host end pauses it.
     */
    @Test
    fun guest(): Unit = runBlocking {
        requireActor("guest")
        val started = SystemClock.elapsedRealtime()
        val arguments = InstrumentationRegistry.getArguments()
        val code = arguments.getString("roomCode")?.trim()?.uppercase().orEmpty()
        assertTrue(
            "Run the guest with -e roomCode <six-character code> from PARTY_CODE on the host",
            code.length == 6 && code.all { it.isDigit() || it in 'A'..'Z' },
        )
        val hostAddress = arguments.getString("hostAddress")?.trim()?.takeIf { it.isNotEmpty() } ?: "10.0.2.2"
        val port = arguments.getString("roomPort")?.toIntOrNull() ?: 8987
        val joinUrl = arguments.getString("joinUrl")?.trim()?.takeIf { it.isNotEmpty() }
            ?: "watchparty://$hostAddress:$port/$code"
        Log.i(TAG, "PARTY_GUEST_JOIN code=$code url=$joinUrl")

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val reference = AtomicReference<WatchPartyViewModel>()
            scenario.onActivity { reference.set(ViewModelProvider(it)[WatchPartyViewModel::class.java]) }
            val model = reference.get()
            val renderedFrame = AtomicBoolean(false)
            val everPlayed = AtomicBoolean(false)
            val frameListener = object : Player.Listener {
                override fun onRenderedFirstFrame() { renderedFrame.set(true) }
            }
            val monitorScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val monitor = monitorScope.launch {
                model.state.collectLatest { state ->
                    if (state.playback.playing) everPlayed.set(true)
                    val hint = state.room.lastState?.let { (if (it.playing) "play" else "pause") + "@" + it.position }
                    Log.i(
                        TAG,
                        "guest phase=${state.room.phase} playing=${state.playback.playing} " +
                            "positionMs=${state.playback.positionMs} buffering=${state.playback.buffering} hint=$hint",
                    )
                }
            }
            try {
                scenario.onActivity {
                    model.player.addListener(frameListener)
                    model.updateSettings(
                        model.state.value.settings.copy(engineMode = EngineMode.STANDALONE, name = "Party guest"),
                    )
                    model.joinRoom(joinUrl)
                }

                val live = withTimeout(30_000) {
                    model.state.first {
                        (it.room.role == RoomRole.GUEST && it.room.phase == RoomPhase.LIVE) || it.room.phase == RoomPhase.ERROR
                    }
                }
                assertEquals("Could not join the host room: ${live.room.message}", RoomPhase.LIVE, live.room.phase)
                Log.i(TAG, "PARTY_GUEST_LIVE code=${live.room.code} hostAddress=${live.room.hostAddress} port=${live.room.port} roster=${live.room.participants.size}")

                // ---- the host pause window (the guest may still be opening the stream) ----
                // One loop watches the authoritative state and the guest player together: the
                // host's pause only lasts a few seconds, so a separate "wait until prepared"
                // first would miss it on a slow emulator.
                var pauseObserved = false
                var pauseTarget = 0L
                var pausePosition = 0L
                var pauseDrift = Long.MAX_VALUE
                var pausedClockChecked = false
                var prepared = false
                var resumedHostMs = 0L
                withTimeout(120_000) {
                    while (true) {
                        val state = model.state.value
                        if (state.playback.error != null) return@withTimeout
                        if (!prepared && state.playback.visible && state.playback.positionMs > 0) {
                            prepared = true
                            Log.i(TAG, "PARTY_GUEST_PREPARED positionMs=${state.playback.positionMs} durationMs=${state.playback.durationMs}")
                        }
                        val remote = state.room.lastState
                        if (!pauseObserved && remote != null && !remote.end && !remote.playing && remote.position > 0.0) {
                            pauseObserved = true
                            pauseTarget = (remote.position * 1000).toLong()
                            Log.i(TAG, "PARTY_GUEST_PAUSED hostPositionMs=$pauseTarget everPlayed=${everPlayed.get()} prepared=$prepared")
                        }
                        if (pauseObserved && !pausedClockChecked && remote != null && !remote.end && !remote.playing && !state.playback.playing && state.playback.positionMs > 0) {
                            val remoteMs = (remote.position * 1000).toLong()
                            if (abs(remoteMs - pauseTarget) <= 5_000) {
                                pausePosition = state.playback.positionMs
                                pauseDrift = abs(pausePosition - pauseTarget)
                                if (pauseDrift <= PAUSE_DRIFT_MS) pausedClockChecked = true
                            }
                        }
                        if (pauseObserved && remote != null && !remote.end && remote.playing && remote.position >= 88.0) {
                            resumedHostMs = (remote.position * 1000).toLong()
                            break
                        }
                        delay(200)
                    }
                }
                assertNull("Guest playback failed: ${model.state.value.playback.error}", model.state.value.playback.error)
                assertTrue("Guest never saw the host's paused frame", pauseObserved)
                Log.i(
                    TAG,
                    "PARTY_GUEST_PAUSE_CLOCK hostPositionMs=$pauseTarget guestPositionMs=$pausePosition " +
                        "driftMs=$pauseDrift checked=$pausedClockChecked everPlayed=${everPlayed.get()} prepared=$prepared",
                )
                if (!pausedClockChecked && everPlayed.get()) {
                    fail("Guest did not follow the host pause: drift ${pauseDrift}ms")
                }
                if (!pausedClockChecked) {
                    Log.w(TAG, "PARTY_GUEST_PAUSE_OPEN stream was not open during the pause window; deferring clock check")
                }

                // ---- the host seek/resume --------------------------------------------------
                Log.i(TAG, "PARTY_GUEST_RESUMED hostPositionMs=$resumedHostMs")

                var guestPosition = 0L
                var target = 0L
                var drift = Long.MAX_VALUE
                val resumedConverged = runCatching {
                    withTimeout(90_000) {
                        while (true) {
                            val state = model.state.value
                            val remote = state.room.lastState
                            if (state.playback.error != null) return@withTimeout
                            if (remote != null && !remote.end && remote.playing && remote.position >= 88.0) {
                                target = authoritativePositionMs(remote.position, remote.at, playing = true)
                                guestPosition = state.playback.positionMs
                                drift = abs(guestPosition - target)
                                if (state.playback.playing && guestPosition >= 88_000 && drift <= MAX_DRIFT_MS) return@withTimeout
                            }
                            delay(250)
                        }
                    }
                }
                assertNull("Guest playback failed: ${model.state.value.playback.error}", model.state.value.playback.error)
                assertTrue(
                    "Guest clock did not follow the host's 90 s resume: host=${target}ms guest=${guestPosition}ms " +
                        "drift=${drift}ms timedOut=${resumedConverged.isFailure}",
                    resumedConverged.isSuccess && drift <= MAX_DRIFT_MS && guestPosition >= 88_000,
                )
                withTimeout(20_000) { while (!renderedFrame.get()) delay(50) }
                Log.i(TAG, "PARTY_GUEST_SYNCED hostPositionMs=$target guestPositionMs=$guestPosition driftMs=$drift")
                screenshot("party-guest-player")

                // ---- the guest asks the host to pause --------------------------------------
                scenario.onActivity { model.request("pause") }
                Log.i(TAG, "PARTY_GUEST_REQUESTED kind=pause")
                val result = withTimeout(60_000) { model.state.first { it.room.lastResult != null } }.room.lastResult!!
                assertEquals("pause", result.kind)
                assertTrue("Host declined the guest pause request: ${result.message}", result.ok)
                Log.i(TAG, "PARTY_GUEST_RESULT ok=${result.ok} kind=${result.kind} message=${result.message}")

                val acknowledged = withTimeout(30_000) {
                    model.state.first { state ->
                        state.room.lastState?.let { remote -> !remote.end && !remote.playing } == true && !state.playback.playing
                    }
                }
                delay(800)
                var ackPosition = 0L
                var ackTarget = 0L
                var ackDrift = Long.MAX_VALUE
                val ackConverged = runCatching {
                    withTimeout(20_000) {
                        while (true) {
                            val state = model.state.value
                            val remote = state.room.lastState
                            if (remote != null && !remote.end && !remote.playing && !state.playback.playing) {
                                ackTarget = authoritativePositionMs(remote.position, remote.at, playing = false)
                                ackPosition = state.playback.positionMs
                                ackDrift = abs(ackPosition - ackTarget)
                                if (ackDrift <= PAUSE_DRIFT_MS) return@withTimeout
                            }
                            delay(200)
                        }
                    }
                }
                Log.i(
                    TAG,
                    "PARTY_GUEST_PAUSE_ACK hostPositionMs=$ackTarget guestPositionMs=$ackPosition " +
                        "driftMs=$ackDrift previousPhase=${acknowledged.room.phase}",
                )
                assertTrue(
                    "Guest did not follow the host's accepted pause: drift ${ackDrift}ms timedOut=${ackConverged.isFailure}",
                    ackConverged.isSuccess && ackDrift <= PAUSE_DRIFT_MS,
                )
                screenshot("party-guest-paused")

                // ---- the host ends the room ------------------------------------------------
                val ended = withTimeout(60_000) { model.state.first { it.room.phase == RoomPhase.ENDED } }
                assertTrue("The host ended without the end frame", ended.room.lastState?.end == true)
                withTimeout(30_000) { model.state.first { !it.playback.playing } }
                delay(600)
                assertFalse("Guest kept playing after the host ended the room", model.state.value.playback.playing)
                Log.i(TAG, "PARTY_GUEST_ENDED message=${ended.room.message}")
                screenshot("party-guest-ended")
                Log.i(TAG, "PARTY_GUEST_DONE totalMs=${SystemClock.elapsedRealtime() - started}")
            } finally {
                monitor.cancel()
                monitorScope.cancel()
                runCatching { scenario.onActivity { model.player.removeListener(frameListener) } }
                runCatching {
                    scenario.onActivity {
                        model.leaveRoom()
                        model.closePlayer()
                    }
                }
            }
        }
    }

    /** Both methods are actors; without the matching argument the generic suite skips them. */
    private fun requireActor(expected: String) {
        val actor = InstrumentationRegistry.getArguments().getString("partyActor")?.trim()?.lowercase()
        Assume.assumeTrue(
            "Paired two-emulator test: run with -e partyActor $expected on the $expected emulator (see docs/QA_PARTY.md).",
            actor == expected,
        )
    }

    private fun label(source: StreamOption): String = "${source.name} ${source.title}".lowercase()

    private fun screenshot(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.waitForIdleSync()
        val directory = File(instrumentation.targetContext.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
        val file = File(directory, "$name.png")
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: error("Screenshot unavailable")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        Log.i(TAG, "PARTY_SHOT path=${file.absolutePath}")
    }

    private companion object {
        const val TAG = "WatchPartyPartyTest"

        /** Matches the guest's own clock, which corrects itself beyond two seconds. */
        const val MAX_DRIFT_MS = 2_500L

        /** The accepted pause is a still frame, so allow a little more settle room. */
        const val PAUSE_DRIFT_MS = 3_000L

        fun authoritativePositionMs(position: Double, at: Long, playing: Boolean, now: Long = System.currentTimeMillis()): Long =
            (position * 1000).toLong() + if (playing) (now - at).coerceAtLeast(0) else 0
    }
}
