package com.imluckii.watchparty.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.serialization.json.JsonObject

internal class RoomLifecycleTest {

    @Test
    fun kickBansAndClosesTheSocket() {
        val fixture = CoordinatorFixture()
        fixture.create("Ada")
        val (guest, _) = fixture.guest("Bo")
        val id = requireNotNull(guest.last("room")?.string("selfId"))

        fixture.hostConnection.receive("""{"t":"kick","id":"$id"}""")

        assertEquals(
            "The host removed you from the room.",
            requireNotNull(guest.last("kicked")).string("msg"),
        )
        assertEquals(0, guestsField(requireNotNull(fixture.host.last("roster"))).size)
        assertEquals(0, guest.closeCount)

        fixture.time.advanceBy(29)
        assertEquals(0, guest.closeCount)
        fixture.time.advanceBy(1)
        assertEquals(1, guest.closeCount)

        val banned = FakePeer()
        fixture.joinRaw(banned, "ABC123", "Bo")
        assertNotNull(banned.last("kicked"))
        fixture.time.advanceBy(30)
        assertFalse(banned.open)
    }

    @Test
    fun droppedGuestStaysForThirtySecondsThenLeaves() {
        val fixture = CoordinatorFixture()
        fixture.create("Ada")
        val (_, guestConnection) = fixture.guest("Bo")

        guestConnection.closed()
        val roster = requireNotNull(fixture.host.last("roster"))
        assertEquals(1, guestsField(roster).size)
        assertFalse((guestsField(roster)[0] as JsonObject).bool("connected") == true)

        fixture.time.advanceBy(29_999)
        assertEquals(1, guestsField(requireNotNull(fixture.host.last("roster"))).size)

        fixture.time.advanceBy(1)
        assertEquals(0, guestsField(requireNotNull(fixture.host.last("roster"))).size)
    }

    @Test
    fun rejoinDuringGraceReusesTheRowAndCancelsRemoval() {
        val fixture = CoordinatorFixture()
        fixture.create("Ada")
        val (_, guestConnection) = fixture.guest("Bo")
        guestConnection.closed()

        val (returning, _) = fixture.guest("Bo")
        assertEquals("g1", requireNotNull(returning.last("room")?.string("selfId")))

        fixture.time.advanceBy(30_000)
        val roster = requireNotNull(fixture.host.last("roster"))
        assertEquals(1, guestsField(roster).size)
        assertTrue((guestsField(roster)[0] as JsonObject).bool("connected") == true)
    }

    @Test
    fun rejoinWhileStillConnectedCreatesANewRow() {
        val fixture = CoordinatorFixture()
        fixture.create("Ada")
        fixture.guest("Bo")
        val (sameName, _) = fixture.guest("Bo")

        assertEquals("g2", requireNotNull(sameName.last("room")?.string("selfId")))
        assertEquals(2, guestsField(requireNotNull(fixture.host.last("roster"))).size)
    }

    @Test
    fun capacityIsEightAndReconnectingRowsStillCount() {
        val fixture = CoordinatorFixture()
        fixture.create("Ada")
        val connections = mutableListOf<RoomConnection>()
        repeat(8) { index ->
            val (_, connection) = fixture.guest("G$index")
            connections += connection
        }
        assertEquals(8, guestsField(requireNotNull(fixture.host.last("roster"))).size)

        val ninth = FakePeer()
        fixture.joinRaw(ninth, "ABC123", "Ninth")
        assertEquals("This room is full.", requireNotNull(ninth.last("err")).string("msg"))

        connections[7].closed()
        val stillFull = FakePeer()
        fixture.joinRaw(stillFull, "ABC123", "Ninth")
        assertEquals("This room is full.", requireNotNull(stillFull.last("err")).string("msg"))

        fixture.time.advanceBy(30_000)
        val accepted = FakePeer()
        fixture.joinRaw(accepted, "ABC123", "Ninth")
        assertNotNull(accepted.last("room"))
    }

    @Test
    fun hostCloseSendsEndThenDropsSocketsAndRoom() {
        val fixture = CoordinatorFixture()
        fixture.create("Ada")
        val (guestA, _) = fixture.guest("A")
        val (guestB, _) = fixture.guest("B")

        fixture.hostConnection.closed()

        for (guest in listOf(guestA, guestB)) {
            val end = requireNotNull(guest.last("state"))
            assertTrue(end.bool("end") == true)
            assertFalse(end.bool("playing") == true)
            assertEquals(fixture.time.now, end.long("at"))
        }

        fixture.time.advanceBy(30)
        assertEquals(1, guestA.closeCount)
        assertEquals(1, guestB.closeCount)

        val late = FakePeer()
        fixture.joinRaw(late, "ABC123", "Late")
        assertEquals(
            "That room is not open on this address.",
            requireNotNull(late.last("err")).string("msg"),
        )
    }

    @Test
    fun namesAreCleanedAndBounded() {
        val fixture = CoordinatorFixture()
        fixture.create("Ada")
        val control = FakePeer()
        fixture.joinRaw(control, "ABC123", "A\\u0001da")
        assertEquals("Ada", requireNotNull(control.last("room")).string("selfName"))

        val long = FakePeer()
        fixture.joinRaw(long, "ABC123", "x".repeat(40))
        assertEquals(24, requireNotNull(long.last("room")).string("selfName")?.length)
    }

    @Test
    fun unnamedGuestsGetNumberedDefaultNames() {
        val fixture = CoordinatorFixture()
        fixture.create()
        val first = FakePeer()
        val second = FakePeer()
        fixture.joinRaw(first, "ABC123", null)
        fixture.joinRaw(second, "ABC123", null)

        assertEquals("Guest 1", requireNotNull(first.last("room")).string("selfName"))
        assertEquals("Guest 2", requireNotNull(second.last("room")).string("selfName"))
        assertNull(first.last("err"))
    }

    @Test
    fun codeCollisionsAreRetried() {
        val fixture = CoordinatorFixture(listOf("AAA111", "AAA111", "BBB222"))
        fixture.create("First")

        val secondHost = FakePeer()
        val secondConnection = fixture.coordinator.connect(secondHost)
        secondConnection.receive("""{"t":"create","name":"Second"}""")

        assertEquals("BBB222", requireNotNull(secondHost.last("room")).string("code"))
        assertEquals("AAA111", requireNotNull(fixture.host.last("room")).string("code"))
    }

    @Test
    fun shutdownEndsRoomsAndIsIdempotent() {
        val fixture = CoordinatorFixture()
        fixture.create()
        val (guest, _) = fixture.guest("Bo")

        fixture.coordinator.shutdown()
        assertTrue(requireNotNull(guest.last("state")).bool("end") == true)

        fixture.time.advanceBy(30)
        assertEquals(1, guest.closeCount)
        fixture.coordinator.shutdown()
        assertEquals(1, guest.closeCount)
    }
}
