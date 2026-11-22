package com.imluckii.watchparty.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient

/**
 * End-to-end LAN room over real loopback TCP: two WatchRoom instances, one listening,
 * one dialing 127.0.0.1. This is the same code path an Android host uses on Wi-Fi.
 */
internal class WatchRoomIntegrationTest {

    private val client = OkHttpClient()

    @Test
    fun hostAndGuestExchangeStateRequestsAndResults() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val host = WatchRoom(client, scope)
        val guest = WatchRoom(client, scope)
        try {
            host.hostLocal("Ada", 0)
            val hostLive = await("host live") {
                host.session.value.takeIf { it.phase == RoomPhase.LIVE }
            }
            assertTrue(hostLive.code.length == 6)
            assertTrue(hostLive.port > 0)

            guest.join(
                JoinTarget(code = hostLive.code, host = "127.0.0.1", port = hostLive.port),
                "Bo",
            )
            val guestLive = await("guest live") {
                guest.session.value.takeIf { it.phase == RoomPhase.LIVE }
            }
            assertEquals(RoomRole.GUEST, guestLive.role)

            val roster = await("roster") {
                guest.session.value.takeIf { it.participants.size == 2 }
            }
            val self = requireNotNull(roster.participants.firstOrNull { it.self })
            assertEquals("Bo", self.name)
            assertTrue(roster.participants.any { it.id == "host" && it.name == "Ada" })

            host.broadcast(
                PlaybackSnapshot(
                    infoHash = "abc123",
                    fileIdx = 1,
                    title = "Film",
                    playing = true,
                    position = 42.0,
                ),
            )
            val state = await("guest state") {
                guest.session.value.lastState?.takeIf { it.infoHash == "abc123" }
            }
            assertEquals(1, state.fileIdx)
            assertEquals(42.0, state.position, 0.0)
            assertTrue(state.playing)

            guest.request("pause")
            val request = await("host tray") {
                host.session.value.requests.firstOrNull()
            }
            assertEquals("pause", request.kind)

            host.resolve(request.id, true, "ok")
            val result = await("guest result") {
                guest.session.value.lastResult
            }
            assertTrue(result.ok)
            assertEquals("pause", result.kind)
            assertEquals("ok", result.message)

            // A direct HTTPS source has no infoHash; the stream URL alone must still broadcast.
            host.broadcast(
                PlaybackSnapshot(
                    title = "Direct",
                    playing = true,
                    position = 7.0,
                    streamUrl = "https://example.test/movie.mp4",
                ),
            )
            val direct = await("guest direct state") {
                guest.session.value.lastState?.takeIf {
                    it.streamUrl == "https://example.test/movie.mp4"
                }
            }
            assertTrue(direct.infoHash.isEmpty())
            assertEquals(7.0, direct.position, 0.0)

            host.kick(self.id)
            val ended = await("guest kicked") {
                guest.session.value.takeIf { it.phase == RoomPhase.ENDED }
            }
            assertTrue(ended.message.orEmpty().contains("removed", ignoreCase = true))
        } finally {
            guest.close()
            host.close()
            scope.cancel()
        }
    }

    @Test
    fun hostLeaveEndsTheScreeningGracefully() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val host = WatchRoom(client, scope)
        val guest = WatchRoom(client, scope)
        try {
            host.hostLocal("Ada", 0)
            val hostLive = await("host live") {
                host.session.value.takeIf { it.phase == RoomPhase.LIVE }
            }
            guest.join(
                JoinTarget(code = hostLive.code, host = "127.0.0.1", port = hostLive.port),
                "Bo",
            )
            await("guest live") {
                guest.session.value.takeIf { it.phase == RoomPhase.LIVE }
            }

            host.leave()

            val ended = await("guest ended") {
                guest.session.value.takeIf { it.phase == RoomPhase.ENDED }
            }
            assertEquals("The host ended the screening.", ended.message)
        } finally {
            guest.close()
            host.close()
            scope.cancel()
        }
    }

    @Test
    fun bindingAnOccupiedPortReportsAnError() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val first = WatchRoom(client, scope)
        val second = WatchRoom(client, scope)
        try {
            first.hostLocal("Ada", 0)
            val live = await("host live") {
                first.session.value.takeIf { it.phase == RoomPhase.LIVE }
            }

            second.hostLocal("Other", live.port)
            val failed = await("port busy") {
                second.session.value.takeIf { it.phase == RoomPhase.ERROR }
            }
            assertTrue(failed.message.orEmpty().contains("already in use"))
        } finally {
            second.close()
            first.close()
            scope.cancel()
        }
    }

    private suspend fun <T : Any> await(label: String, timeoutMs: Long = 8_000, block: () -> T?): T {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            block()?.let { return it }
            delay(20)
        }
        throw AssertionError("Timed out waiting for $label")
    }
}
