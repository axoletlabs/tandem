package com.imluckii.watchparty.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** Deterministic scheduler/clock so the coordinator's grace and close timers can be stepped. */
internal class FakeTime(start: Long = 1_000_000L) {
    var now: Long = start
        private set
    val scheduler = FakeScheduler(this)

    fun advanceBy(millis: Long) {
        val target = now + millis
        scheduler.advanceTo(target)
        now = maxOf(now, target)
    }
}

internal class FakeScheduler(private val time: FakeTime) : RoomScheduler {
    private class Task(val due: Long, val block: () -> Unit) {
        var cancelled = false
    }

    private val tasks = mutableListOf<Task>()

    override fun schedule(delayMillis: Long, block: () -> Unit): () -> Unit {
        val task = Task(time.now + delayMillis, block)
        tasks += task
        return { task.cancelled = true }
    }

    fun advanceTo(target: Long) {
        while (true) {
            val next = tasks
                .filter { !it.cancelled && it.due <= target }
                .minByOrNull { it.due } ?: break
            tasks.remove(next)
            next.block()
        }
    }

    val pending: Int get() = tasks.count { !it.cancelled }
}

internal class FakePeer : RoomPeer {
    val frames = mutableListOf<JsonObject>()
    var open = true
        private set
    var closeCount = 0
        private set

    override fun send(frame: JsonObject): Boolean {
        if (!open) return false
        frames += frame
        return true
    }

    override fun close() {
        open = false
        closeCount += 1
    }

    override fun isOpen(): Boolean = open

    fun ofType(type: String): List<JsonObject> = frames.filter { it.string("t") == type }

    fun last(type: String): JsonObject? = frames.lastOrNull { it.string("t") == type }

    fun clear() = frames.clear()
}

internal fun hostField(roster: JsonObject): JsonObject = roster.obj("host")!!
internal fun guestsField(roster: JsonObject): JsonArray = roster.array("guests")!!

internal class CoordinatorFixture(
    codes: List<String> = listOf("ABC123"),
) {
    val time = FakeTime()
    private val codeQueue = ArrayDeque(codes)
    val coordinator = RoomCoordinator(
        clock = { time.now },
        scheduler = time.scheduler,
        newCode = {
            if (codeQueue.size > 1) codeQueue.removeFirst() else codeQueue.first()
        },
    )
    val host = FakePeer()
    val hostConnection = coordinator.connect(host)

    fun create(name: String = "Ada"): String {
        hostConnection.receive("""{"t":"create","name":"$name"}""")
        return requireNotNull(host.last("room")?.string("code"))
    }

    fun guest(name: String = "Bo", code: String = "ABC123"): Pair<FakePeer, RoomConnection> {
        val peer = FakePeer()
        val connection = coordinator.connect(peer)
        connection.receive("""{"t":"join","code":"$code","name":"$name"}""")
        return peer to connection
    }

    fun joinRaw(peer: FakePeer, code: String, name: String?): RoomConnection {
        val connection = coordinator.connect(peer)
        val nameJson = if (name == null) "" else ",\"name\":\"$name\""
        connection.receive("""{"t":"join","code":"$code"$nameJson}""")
        return connection
    }
}

internal class RoomCoordinatorTest {

    @Test
    fun createAnnouncesRoomAndSelfRoster() {
        val fixture = CoordinatorFixture()
        val code = fixture.create("Ada")

        assertEquals("ABC123", code)
        val roster = requireNotNull(fixture.host.last("roster"))
        assertEquals("Ada", hostField(roster).string("name"))
        assertEquals("host", hostField(roster).string("id"))
        assertTrue(hostField(roster).bool("self") == true)
        assertEquals(0, guestsField(roster).size)
    }

    @Test
    fun blankHostNameFallsBackToHost() {
        val fixture = CoordinatorFixture()
        fixture.hostConnection.receive("""{"t":"create"}""")
        assertNotNull(fixture.host.last("room"))
        val roster = requireNotNull(fixture.host.last("roster"))
        assertEquals("Host", hostField(roster).string("name"))
    }

    @Test
    fun guestJoinWalksRosterAndMarksSelf() {
        val fixture = CoordinatorFixture()
        fixture.create("Ada")
        val (guest, _) = fixture.guest("Bo")

        val room = requireNotNull(guest.last("room"))
        assertEquals("ABC123", room.string("code"))
        assertEquals("Bo", room.string("selfName"))
        assertEquals("g1", room.string("selfId"))
        assertNull(room["state"])

        val hostRoster = requireNotNull(fixture.host.last("roster"))
        assertEquals(1, guestsField(hostRoster).size)
        assertTrue((guestsField(hostRoster)[0] as JsonObject).bool("self") != true)

        val guestRoster = requireNotNull(guest.last("roster"))
        assertTrue((guestsField(guestRoster)[0] as JsonObject).bool("self") == true)
    }

    @Test
    fun unknownRoomGetsAnError() {
        val fixture = CoordinatorFixture()
        fixture.create()
        val peer = FakePeer()
        fixture.joinRaw(peer, "ZZZ999", "Bo")
        assertEquals(
            "That room is not open on this address.",
            requireNotNull(peer.last("err")).string("msg"),
        )
    }

    @Test
    fun initialStateIsReplayedToLateGuest() {
        val fixture = CoordinatorFixture()
        fixture.create("Ada")
        fixture.hostConnection.receive(
            """{"t":"state","infoHash":"abc","fileIdx":2,"title":"Film","playing":true,"position":12.5}""",
        )
        val (guest, _) = fixture.guest("Bo")
        val state = requireNotNull(guest.last("room")?.obj("state"))
        assertEquals("abc", state.string("infoHash"))
        assertEquals(2, state.int("fileIdx"))
        assertEquals(12.5, state.double("position"))
        assertEquals(fixture.time.now, state.long("at"))
    }

    @Test
    fun stateReachesEveryGuestAndIsStamped() {
        val fixture = CoordinatorFixture()
        fixture.create()
        val (guestA, _) = fixture.guest("A")
        val (guestB, _) = fixture.guest("B")
        fixture.host.clear()
        fixture.time.advanceBy(500)

        fixture.hostConnection.receive(
            """{"t":"state","infoHash":"abc","fileIdx":0,"title":"Film","playing":false,"position":3}""",
        )

        val sent = requireNotNull(guestA.last("state"))
        assertEquals("abc", sent.string("infoHash"))
        assertEquals(fixture.time.now, sent.long("at"))
        assertNotNull(guestB.last("state"))
        assertEquals(0, fixture.host.ofType("state").size)
    }

    @Test
    fun guestCannotBroadcastState() {
        val fixture = CoordinatorFixture()
        fixture.create()
        val (guestA, guestAConnection) = fixture.guest("A")
        val (guestB, _) = fixture.guest("B")
        guestA.clear()
        guestB.clear()

        guestAConnection.receive(
            """{"t":"state","infoHash":"evil","fileIdx":0,"title":"Fake","playing":true,"position":0}""",
        )

        assertEquals(0, guestA.ofType("state").size)
        assertEquals(0, guestB.ofType("state").size)
        assertNull(fixture.host.last("room")?.obj("state"))
    }

    @Test
    fun requestTrayResolveAndResult() {
        val fixture = CoordinatorFixture()
        fixture.create("Ada")
        val (guest, connection) = fixture.guest("Bo")
        guest.clear()

        connection.receive("""{"t":"req","rid":"c1","kind":"pause"}""")
        val tray = requireNotNull(fixture.host.last("guest-req"))
        assertEquals("r1", tray.string("id"))
        assertEquals("pause", tray.string("kind"))
        // The coordinator does not echo the client tag to the host frame.
        assertNull(tray.string("rid"))

        fixture.hostConnection.receive("""{"t":"resolve","id":"r1","ok":true,"message":"Done"}""")
        val result = requireNotNull(guest.last("req-result"))
        assertEquals("r1", result.string("id"))
        assertEquals("c1", result.string("rid"))
        assertTrue(result.bool("ok") == true)
        assertEquals("Done", result.string("message"))
        assertEquals("pause", result.string("kind"))
    }

    @Test
    fun requestRateLimitIsPerGuestConnection() {
        val fixture = CoordinatorFixture()
        fixture.create()
        val (guest, connection) = fixture.guest("Bo")

        connection.receive("""{"t":"req","rid":"c1","kind":"play"}""")
        connection.receive("""{"t":"req","rid":"c2","kind":"play"}""")

        val denied = requireNotNull(guest.last("req-result"))
        assertEquals("rate", denied.string("reason"))
        assertTrue(denied.bool("ok") == false)
        assertEquals("c2", denied.string("rid"))

        fixture.time.advanceBy(4_999)
        connection.receive("""{"t":"req","rid":"c3","kind":"play"}""")
        assertEquals("rate", requireNotNull(guest.last("req-result")).string("reason"))

        fixture.time.advanceBy(1)
        connection.receive("""{"t":"req","rid":"c4","kind":"play"}""")
        assertEquals(2, fixture.host.ofType("guest-req").size)
    }

    @Test
    fun moviePayloadIsScrubbedAndInvalidIsRejected() {
        val fixture = CoordinatorFixture()
        fixture.create()
        val (guest, connection) = fixture.guest("Bo")

        connection.receive(
            """{"t":"req","rid":"c1","kind":"movie","payload":{"imdbId":"bad","title":"Nope"}}""",
        )
        assertEquals("bad", requireNotNull(guest.last("req-result")).string("reason"))

        fixture.time.advanceBy(5_000)
        connection.receive(
            """{"t":"req","rid":"c2","kind":"movie","payload":{"imdbId":"tt0111161","title":"Shawshank","poster":"p","query":"q","junk":"drop"}}""",
        )
        val tray = requireNotNull(fixture.host.last("guest-req"))
        val payload = requireNotNull(tray.obj("payload"))
        assertEquals("tt0111161", payload.string("imdbId"))
        assertEquals("Shawshank", payload.string("title"))
        assertEquals("p", payload.string("poster"))
        assertEquals("q", payload.string("query"))
        assertNull(payload["junk"])
    }

    @Test
    fun pauseAndPlayDropTheirPayload() {
        val fixture = CoordinatorFixture()
        fixture.create()
        val (_, connection) = fixture.guest("Bo")

        connection.receive("""{"t":"req","rid":"c1","kind":"play","payload":{"imdbId":"tt0111161"}}""")
        val tray = requireNotNull(fixture.host.last("guest-req"))
        assertNull(tray["payload"])
    }

    @Test
    fun fullTrayAnswersBusy() {
        val fixture = CoordinatorFixture()
        fixture.create()
        val (guest, connection) = fixture.guest("Bo")

        repeat(12) { index ->
            connection.receive("""{"t":"req","rid":"c$index","kind":"pause"}""")
            fixture.time.advanceBy(5_000)
        }
        assertEquals(12, fixture.host.ofType("guest-req").size)

        connection.receive("""{"t":"req","rid":"c99","kind":"pause"}""")
        val denied = requireNotNull(guest.last("req-result"))
        assertEquals("busy", denied.string("reason"))
        assertEquals("c99", denied.string("rid"))
    }

    @Test
    fun unknownKindIsIgnored() {
        val fixture = CoordinatorFixture()
        fixture.create()
        val (guest, connection) = fixture.guest("Bo")
        guest.clear()
        connection.receive("""{"t":"req","rid":"c1","kind":"explode"}""")
        assertEquals(0, guest.frames.size)
        assertEquals(0, fixture.host.ofType("guest-req").size)
    }

    @Test
    fun pingIsAnswered() {
        val fixture = CoordinatorFixture()
        fixture.create()
        val (guest, connection) = fixture.guest("Bo")
        connection.receive("""{"t":"ping"}""")
        assertNotNull(guest.last("pong"))
    }

    @Test
    fun malformedAndNonObjectFramesAreIgnored() {
        val fixture = CoordinatorFixture()
        fixture.create()
        val (guest, connection) = fixture.guest("Bo")
        guest.clear()
        connection.receive("not json")
        connection.receive("[1,2,3]")
        connection.receive("""{"t":"nope"}""")
        assertEquals(0, guest.frames.size)
    }
}
