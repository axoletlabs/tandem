package com.imluckii.watchparty

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.imluckii.watchparty.sync.JoinTarget
import com.imluckii.watchparty.sync.PlaybackSnapshot
import com.imluckii.watchparty.sync.RoomPhase
import com.imluckii.watchparty.sync.WatchRoom
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeTransportTest {
    @Test fun lanRoomReplaysStateRoutesRequestsAndEndsWhenHostLeaves(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val host = WatchRoom(OkHttpClient(), scope)
        val guest = WatchRoom(OkHttpClient(), scope)
        try {
            host.hostLocal("Host", 0)
            val created = withTimeout(10_000) { host.session.first { it.phase == RoomPhase.LIVE } }
            host.broadcast(PlaybackSnapshot("a".repeat(40), 2, "A film", playing = true, position = 42.0))
            guest.join(JoinTarget(created.code, "127.0.0.1", created.port), "Guest")
            val joined = withTimeout(10_000) { guest.session.first { it.phase == RoomPhase.LIVE && it.lastState != null } }
            assertEquals(42.0, joined.lastState!!.position, 0.01)
            assertTrue(joined.lastState!!.playing)
            withTimeout(10_000) { host.session.first { it.participants.any { person -> person.id != "host" && person.connected } } }
            guest.request("pause")
            val requested = withTimeout(10_000) { host.session.first { it.requests.isNotEmpty() } }.requests.single()
            host.resolve(requested.id, true, "Paused")
            val result = withTimeout(10_000) { guest.session.first { it.lastResult != null } }.lastResult!!
            assertTrue(result.ok)
            assertEquals("pause", result.kind)
            host.leave()
            val ended = withTimeout(10_000) { guest.session.first { it.phase == RoomPhase.ENDED } }
            assertTrue(ended.lastState?.end == true)
        } finally { host.close(); guest.close(); scope.cancel() }
    }

    @Test fun nativeClientsInteroperateWithLiveRelay(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val host = WatchRoom(OkHttpClient(), scope)
        val guest = WatchRoom(OkHttpClient(), scope)
        try {
            host.hostRelay("Native smoke host", "wss://stremio.imlucky.me/sync")
            val created = withTimeout(20_000) { host.session.first { it.phase == RoomPhase.LIVE } }
            guest.join(JoinTarget(created.code), "Native smoke guest")
            withTimeout(20_000) { guest.session.first { it.phase == RoomPhase.LIVE } }
            host.broadcast(PlaybackSnapshot("b".repeat(40), 1, "Relay smoke", playing = false, position = 17.0))
            val frame = withTimeout(20_000) { guest.session.first { it.lastState?.title == "Relay smoke" } }.lastState!!
            assertEquals(17.0, frame.position, 0.01)
            host.leave()
            withTimeout(20_000) { guest.session.first { it.phase == RoomPhase.ENDED } }
        } finally { host.close(); guest.close(); scope.cancel() }
    }
}
