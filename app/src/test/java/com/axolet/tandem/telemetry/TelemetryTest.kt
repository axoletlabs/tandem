package com.axolet.tandem.telemetry

import com.axolet.tandem.sync.RoomPhase
import com.axolet.tandem.sync.RoomRole
import com.axolet.tandem.telemetryPlatform
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TelemetryTest {
    private fun play(meter: WatchMeter, startMs: Long, ticks: Int, stepMs: Long = 500): Pair<Int, Long> {
        var now = startMs
        var reported = 0
        repeat(ticks) { reported += meter.tick(now); now += stepMs }
        return reported to now
    }

    private fun event(kind: String, seconds: Int = 0, at: Long = 0) = TelemetryQueue.Event(kind, seconds, at)

    @Test
    fun twoMinutesOfPlayingTicksReportTwoWatchEvents() {
        val meter = WatchMeter()
        assertEquals(0, meter.tick(1_000))
        assertEquals(60, play(meter, 1_500, 120).first)
        assertEquals(60, play(meter, 61_500, 120).first)
    }

    @Test
    fun subSecondRemaindersCarryIntoTheNextMinute() {
        val meter = WatchMeter()
        // Ticks arrive a little late in real life: 520 ms apart, so the second minute lands early.
        meter.tick(1_000)
        assertEquals(0, play(meter, 1_520, 114, stepMs = 520).first)
        assertEquals(60, play(meter, 1_520 + 114 * 520, 2).first)
    }

    @Test
    fun bufferingTimeIsNotWatchTime() {
        val meter = WatchMeter()
        meter.tick(1_000)
        assertEquals(0, play(meter, 1_500, 60).first) // 30 s watched
        meter.pause() // the player started buffering
        val (reported, now) = play(meter, 90_000, 1) // back 59.5 s later: the gap counts for nothing
        assertEquals(0, reported)
        assertEquals(60, play(meter, now, 120).first) // another minute of real playback
    }

    @Test
    fun aFrozenTickerCountsNothing() {
        val meter = WatchMeter()
        meter.tick(1_000)
        // The process was suspended between two ticks; the film was not playing in that time.
        assertEquals(0, play(meter, 400_000, 119).first)
        assertEquals(60, play(meter, 400_000 + 119 * 500, 2).first)
    }

    @Test
    fun theQueueKeepsTheNewestEventsWhenFull() {
        val queue = TelemetryQueue(maxEvents = 3)
        assertTrue(queue.add(event("open", at = 1)))
        assertTrue(queue.add(event("watch", 60, 2)))
        assertTrue(queue.add(event("watch", 60, 3)))
        assertFalse(queue.add(event("watch", 60, 4)))
        assertEquals(3, queue.size)
        assertEquals(listOf(2L, 3L, 4L), queue.batch(10).map { it.at })
    }

    @Test
    fun aBatchLeavesTheQueueOnlyWhenRemoved() {
        val queue = TelemetryQueue()
        queue.add(event("open", at = 1))
        queue.add(event("watch", 60, 2))
        queue.add(event("open", at = 3))
        assertEquals(2, queue.batch(2).size)
        assertEquals(3, queue.size)
        queue.remove(2)
        assertEquals(listOf("open"), queue.batch(10).map { it.kind })
        queue.remove(50)
        assertEquals(0, queue.size)
    }

    @Test
    fun thePayloadCarriesOnlyTheAnonymousFields() {
        val queue = TelemetryQueue()
        queue.add(event("open", at = 1_700_000_000_000))
        queue.add(event("watch", 60, 1_700_000_060_000))
        queue.add(TelemetryQueue.Event("room", 0, 1_700_000_070_000, role = "host"))
        queue.add(TelemetryQueue.Event("play", 0, 1_700_000_080_000, type = "series"))
        val body = Json.Default.parseToJsonElement(queue.payload("11111111-aaaa-4bbb-8ccc-dddddddddddd", "0.1.45", queue.batch(10))).jsonObject
        assertEquals(setOf("install", "v", "events"), body.keys)
        val events = body["events"]!!.jsonArray
        assertEquals(setOf("k", "at"), events[0].jsonObject.keys)
        assertEquals(setOf("k", "s", "at"), events[1].jsonObject.keys)
        assertEquals("60", events[1].jsonObject["s"]!!.jsonPrimitive.content)
        assertEquals(setOf("k", "at", "r"), events[2].jsonObject.keys)
        assertEquals("host", events[2].jsonObject["r"]!!.jsonPrimitive.content)
        assertEquals(setOf("k", "at", "t"), events[3].jsonObject.keys)
        assertEquals("series", events[3].jsonObject["t"]!!.jsonPrimitive.content)
    }

    @Test
    fun onlyMovieOrSeriesEverReachesTheReportAsATitleType() {
        assertEquals("movie", mediaKind("movie"))
        assertEquals("series", mediaKind("series"))
        // The type comes from addon catalogs, so none of these may travel as text.
        for (type in listOf<String?>(null, "", "channel", "Movie", " movie", "movie\u0000", "tt0133093", "x".repeat(10_000))) {
            assertNull(type?.take(24), mediaKind(type))
        }
    }

    @Test
    fun thePayloadCarriesTheCoarseDeviceTypeWhenGiven() {
        val queue = TelemetryQueue()
        queue.add(event("open", at = 5))
        val device = deviceJson("realme", "RMX3261", "11", 30, "arm64-v8a", 360, 780, 320, "EN", false)
        val body = Json.Default.parseToJsonElement(
            queue.payload("11111111-aaaa-4bbb-8ccc-dddddddddddd", "0.1.48", queue.batch(10), device),
        ).jsonObject
        assertEquals(setOf("install", "v", "device", "events"), body.keys)
        val d = body["device"]!!.jsonObject
        assertEquals(setOf("m", "mo", "os", "sdk", "abi", "w", "h", "dpi", "l", "em"), d.keys)
        assertEquals("realme", d["m"]!!.jsonPrimitive.content)
        assertEquals("en", d["l"]!!.jsonPrimitive.content)
        assertEquals("false", d["em"]!!.jsonPrimitive.content)
        assertEquals("360", d["w"]!!.jsonPrimitive.content)
    }

    @Test
    fun thePayloadReportsTvAsItsOwnPlatform() {
        assertEquals("tv", telemetryPlatform(isTv = true))
        assertEquals("android", telemetryPlatform(isTv = false))

        val queue = TelemetryQueue()
        queue.add(event("open", at = 5))
        val device = deviceJson("Google", "Chromecast HD", "12", 32, "armeabi-v7a", 960, 540, 320, "en", false)
        val tvBody = Json.Default.parseToJsonElement(
            queue.payload("11111111-aaaa-4bbb-8ccc-dddddddddddd", "0.1.51", queue.batch(10), device, telemetryPlatform(true)),
        ).jsonObject
        assertEquals("tv", tvBody["platform"]!!.jsonPrimitive.content)

        val phoneBody = Json.Default.parseToJsonElement(
            queue.payload("11111111-aaaa-4bbb-8ccc-dddddddddddd", "0.1.51", queue.batch(10), device, telemetryPlatform(false)),
        ).jsonObject
        assertEquals("android", phoneBody["platform"]!!.jsonPrimitive.content)
    }

    @Test
    fun theDeviceTypeStaysPlainAndShort() {
        val d = Json.Default.parseToJsonElement(
            deviceJson("<script>alert(1)</script>Realme", "C21Y\n\t" + "x".repeat(80), "11", 30, "arm64-v8a", 360, 780, 320, "en-US!", true),
        ).jsonObject
        val make = d["m"]!!.jsonPrimitive.content
        assertFalse(make.contains('<') || make.contains('>'))
        assertTrue(make.length <= 24)
        assertTrue(d["mo"]!!.jsonPrimitive.content.length <= 40)
        assertFalse(d["mo"]!!.jsonPrimitive.content.contains('\n'))
        assertEquals("en-us", d["l"]!!.jsonPrimitive.content)
        assertEquals("true", d["em"]!!.jsonPrimitive.content)
    }

    @Test
    fun emulatorsAreRecognisedAndPhonesAreNot() {
        assertTrue(isEmulator(fingerprint = "google/sdk_gphone64_arm64/emu64a:14/UE1A/1:userdebug/dev-keys", model = "sdk_gphone64_arm64", product = "sdk_gphone64_arm64", hardware = "ranchu", brand = "google"))
        assertTrue(isEmulator(fingerprint = "Android/sdk/vbox86p:9/1:eng", model = "Android SDK built for x86", product = "sdk", hardware = "vbox86", brand = "Android"))
        assertFalse(isEmulator(fingerprint = "realme/RMX3261/RMX3261:11/RP1A/1:user/release-keys", model = "RMX3261", product = "RMX3261", hardware = "mt6765", brand = "realme"))
    }

    @Test
    fun restoreReadsWhatEncodeWroteAndSurvivesRubbish() {
        val queue = TelemetryQueue()
        queue.add(event("open", at = 1))
        queue.add(TelemetryQueue.Event("room-end", 600, 2, role = "guest"))
        val restored = TelemetryQueue()
        restored.restore(queue.encode())
        assertEquals(queue.batch(10), restored.batch(10))
        restored.restore("not json")
        assertEquals(0, restored.size)
        restored.restore(null)
        assertEquals(0, restored.size)
    }

    @Test
    fun aRoomCountsOnceFromLiveToEnd() {
        val rooms = RoomMeter()
        assertNull(rooms.phase(RoomPhase.CONNECTING, RoomRole.HOST, 1_000))
        val start = rooms.phase(RoomPhase.LIVE, RoomRole.HOST, 2_000)!!
        assertEquals("room", start.kind)
        assertEquals("host", start.role)
        assertNull(rooms.phase(RoomPhase.LIVE, RoomRole.HOST, 2_500)) // a roster refresh
        assertNull(rooms.phase(RoomPhase.RECONNECTING, RoomRole.HOST, 3_000))
        assertNull(rooms.phase(RoomPhase.LIVE, RoomRole.HOST, 9_000)) // back inside the same session
        val end = rooms.phase(RoomPhase.IDLE, RoomRole.HOST, 62_000)!!
        assertEquals("room-end", end.kind)
        assertEquals(60, end.seconds)
        assertEquals("host", end.role)
        assertNull(rooms.phase(RoomPhase.IDLE, RoomRole.HOST, 63_000))
    }

    @Test
    fun aJoinThatNeverGoesLiveIsNotASession() {
        val rooms = RoomMeter()
        assertNull(rooms.phase(RoomPhase.CONNECTING, RoomRole.GUEST, 1_000))
        assertNull(rooms.phase(RoomPhase.ERROR, RoomRole.GUEST, 4_000))
        val guest = rooms.phase(RoomPhase.LIVE, RoomRole.GUEST, 10_000)!!
        assertEquals("guest", guest.role)
        val ended = rooms.phase(RoomPhase.ENDED, RoomRole.GUEST, 40_000)!!
        assertEquals(30, ended.seconds)
    }
}
