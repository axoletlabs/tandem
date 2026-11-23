package com.imluckii.cinepair.sync

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Transport-free port of `src/lib/roomEngine.ts` / `backend/server.mjs`.
 *
 * The coordinator owns rooms on the host side: identities, roster, the request tray,
 * rate limits, kick/ban and the drop grace that keeps a reconnecting guest on the roster.
 * It knows nothing about sockets. [RoomPeer] is the transport contract; [RoomScheduler]
 * supplies timers so tests can drive time by hand.
 */
internal interface RoomPeer {
    /** Queue one JSON frame. Returns false if the peer is already gone. */
    fun send(frame: JsonObject): Boolean
    fun close()
    fun isOpen(): Boolean
}

internal interface RoomConnection {
    fun receive(text: String)
    fun closed()
}

/** Schedules a delayed task and returns a canceller. */
internal fun interface RoomScheduler {
    fun schedule(delayMillis: Long, block: () -> Unit): () -> Unit
}

internal class CoroutineRoomScheduler(private val scope: CoroutineScope) : RoomScheduler {
    override fun schedule(delayMillis: Long, block: () -> Unit): () -> Unit {
        val job: Job = scope.launch {
            delay(delayMillis)
            block()
        }
        return { job.cancel() }
    }
}

private const val REQUEST_GAP_MS = 5_000L
private const val MAX_PENDING = 12
private const val MAX_GUESTS = 8

private val PREFERRED_CODE = Regex("^[A-Z0-9]{6}$")

/** A dropped guest stays on the roster as "reconnecting" for this long. */
private const val DROP_GRACE_MS = 30_000L

/**
 * A host that drops for a moment keeps its room and code: a shared link must survive a tunnel
 * drop, a cell handoff or a process restart. Guests are told the host is reconnecting; after
 * this window the room ends for everyone.
 */
private const val HOST_GRACE_MS = 120_000L

/** Give a kicked/banned/ended socket a moment to receive its goodbye frame. */
private const val CLOSE_GRACE_MS = 30L

private class Guest(
    val id: String,
    val name: String,
    val joinedAt: Long,
    var connected: Boolean,
    var timer: (() -> Unit)?,
)

private class Pending(
    val peer: RoomPeer,
    val rid: String?,
    val kind: String,
    val at: Long,
)

private class Room(
    var host: RoomPeer?,
    val hostName: String,
    val createdAt: Long,
    val guests: LinkedHashMap<RoomPeer, Guest> = LinkedHashMap(),
    val banned: MutableSet<String> = mutableSetOf(),
    var state: JsonObject? = null,
    val pending: LinkedHashMap<String, Pending> = LinkedHashMap(),
    var seq: Int = 0,
    var guestSeq: Int = 0,
    /** Runs when the host grace window expires; cancelled when the host comes back. */
    var graceTimer: (() -> Unit)? = null,
)

private class ConnectionState(val peer: RoomPeer) {
    var role: String? = null
    var code: String? = null
    var lastRequestAt: Long = 0L
    var closed: Boolean = false
}

private sealed interface Outbound {
    data class Send(val peer: RoomPeer, val frame: JsonObject) : Outbound
    data class CloseSoon(val peer: RoomPeer, val delayMs: Long) : Outbound
}

internal class RoomCoordinator(
    private val clock: () -> Long = System::currentTimeMillis,
    private val scheduler: RoomScheduler,
    private val newCode: () -> String = RoomCode::random,
    /** Reuse this code when it is still free, so a rebound LAN room keeps its invite link. */
    private val preferredCode: String? = null,
) {
    private val lock = Any()
    private val rooms = LinkedHashMap<String, Room>()
    private val connections = mutableSetOf<ConnectionState>()

    /** Cancellers for guest drop-grace timers and delayed closes. Guarded by [lock]. */
    private val timers = mutableSetOf<() -> Unit>()

    fun connect(peer: RoomPeer): RoomConnection {
        val connection = synchronized(lock) {
            ConnectionState(peer).also { connections.add(it) }
        }
        return object : RoomConnection {
            override fun receive(text: String) {
                if (text.length > RoomWire.MAX_FRAME_CHARS) return
                val frame = RoomWire.decode(text) ?: return
                handle(connection, frame)
            }

            override fun closed() {
                closeConnection(connection)
            }
        }
    }

    fun shutdown() {
        val closing = synchronized(lock) { connections.toList() }
        for (connection in closing) closeConnection(connection)
        synchronized(lock) {
            // Leave already-scheduled guest closes alone: they deliver the end frame's socket
            // close. Drop-grace timers that fire later find a cleared room and do nothing.
            connections.clear()
            rooms.clear()
            timers.clear()
        }
    }

    // ---------------------------------------------------------------- frames

    private fun handle(connection: ConnectionState, frame: JsonObject) {
        when (frame.string("t")) {
            "create" -> create(connection, frame)
            "join" -> join(connection, frame)
            "state" -> state(connection, frame)
            "kick" -> kick(connection, frame)
            "req" -> request(connection, frame)
            "resolve" -> resolve(connection, frame)
            "ping" -> dispatch(listOf(Outbound.Send(connection.peer, RoomWire.pong())))
            else -> Unit
        }
    }

    private fun create(connection: ConnectionState, frame: JsonObject) {
        val out = mutableListOf<Outbound>()
        try {
            synchronized(lock) {
                if (connection.closed || connection.role != null) return
                val wanted = preferredCode?.takeIf { PREFERRED_CODE.matches(it) }
                // A host that is rebinding its own room after a drop reclaims the same code and
                // its guests, so the invite link already shared keeps working.
                val existing = wanted?.let { rooms[it] }
                if (existing != null && existing.host == null) {
                    existing.graceTimer?.let { cancelTimer(it) }
                    existing.graceTimer = null
                    existing.host = connection.peer
                    connection.role = "host"
                    connection.code = wanted
                    out += Outbound.Send(connection.peer, buildJsonObject {
                        put("t", "room")
                        put("code", wanted)
                        existing.state?.let { put("state", it) }
                    })
                    rosterLocked(existing, out)
                    return
                }
                var code = wanted ?: newCode()
                var guard = 0
                while (rooms.containsKey(code) && guard++ < 1_000) code = newCode()
                val room = Room(
                    host = connection.peer,
                    hostName = cleanName(frame["name"], "Host"),
                    createdAt = clock(),
                )
                rooms[code] = room
                connection.role = "host"
                connection.code = code
                out += Outbound.Send(connection.peer, buildJsonObject {
                    put("t", "room")
                    put("code", code)
                })
                rosterLocked(room, out)
            }
        } finally {
            dispatch(out)
        }
    }

    private fun join(connection: ConnectionState, frame: JsonObject) {
        val out = mutableListOf<Outbound>()
        try {
            synchronized(lock) {
                if (connection.closed) return
                val wantedCode = (frame.anyString("code") ?: "").uppercase()
                val room = rooms[wantedCode]
                if (room == null) {
                    out += Outbound.Send(connection.peer, err("That room is not open on this address."))
                    return
                }
                if (connection.role != null) return

                val wanted = guestName(room, frame["name"])
                if (room.banned.contains(wanted.lowercase())) {
                    out += Outbound.Send(connection.peer, kicked("The host removed you from this room."))
                    out += Outbound.CloseSoon(connection.peer, CLOSE_GRACE_MS)
                    return
                }

                val wantedKey = wanted.lowercase()
                val rejoin = room.guests.entries.firstOrNull { (_, guest) ->
                    !guest.connected && guest.name.lowercase() == wantedKey
                }

                if (rejoin == null && room.guests.size >= MAX_GUESTS) {
                    out += Outbound.Send(connection.peer, err("This room is full."))
                    return
                }

                val guest: Guest
                if (rejoin != null) {
                    val (oldPeer, existing) = rejoin
                    existing.timer?.let { cancelTimer(it) }
                    room.guests.remove(oldPeer)
                    existing.connected = true
                    existing.timer = null
                    guest = existing
                    room.guests[connection.peer] = guest
                } else {
                    guest = Guest(
                        id = "g${++room.guestSeq}",
                        name = wanted,
                        joinedAt = clock(),
                        connected = true,
                        timer = null,
                    )
                    room.guests[connection.peer] = guest
                }

                connection.role = "guest"
                connection.code = wantedCode
                out += Outbound.Send(connection.peer, buildJsonObject {
                    put("t", "room")
                    put("code", wantedCode)
                    room.state?.let { put("state", it) }
                    put("selfId", guest.id)
                    put("selfName", guest.name)
                })
                rosterLocked(room, out)
            }
        } finally {
            dispatch(out)
        }
    }

    private fun state(connection: ConnectionState, frame: JsonObject) {
        val out = mutableListOf<Outbound>()
        try {
            synchronized(lock) {
                if (connection.closed || connection.role != "host") return
                val room = rooms[connection.code] ?: return
                val stored = buildJsonObject {
                    for ((key, value) in frame) if (key != "at") put(key, value)
                    put("at", clock())
                }
                room.state = stored
                for (guestPeer in room.guests.keys) out += Outbound.Send(guestPeer, stored)
            }
        } finally {
            dispatch(out)
        }
    }

    private fun kick(connection: ConnectionState, frame: JsonObject) {
        val out = mutableListOf<Outbound>()
        try {
            synchronized(lock) {
                if (connection.closed || connection.role != "host") return
                val room = rooms[connection.code] ?: return
                val id = textValue(frame["id"], 40)
                val found = room.guests.entries.firstOrNull { (_, guest) -> guest.id == id } ?: return
                val (guestPeer, guest) = found
                guest.timer?.let { cancelTimer(it) }
                room.guests.remove(guestPeer)
                room.banned.add(guest.name.lowercase())
                dropPendingFor(room, guestPeer)
                out += Outbound.Send(guestPeer, kicked("The host removed you from the room."))
                out += Outbound.CloseSoon(guestPeer, CLOSE_GRACE_MS)
                rosterLocked(room, out)
            }
        } finally {
            dispatch(out)
        }
    }

    private fun request(connection: ConnectionState, frame: JsonObject) {
        val out = mutableListOf<Outbound>()
        try {
            synchronized(lock) {
                if (connection.closed || connection.role != "guest") return
                val room = rooms[connection.code] ?: return
                val rid = textValue(frame["rid"], 40).ifEmpty { null }
                val kind = frame.string("kind") ?: return
                val now = clock()

                fun deny(reason: String, message: String) {
                    out += Outbound.Send(connection.peer, buildJsonObject {
                        put("t", "req-result")
                        if (rid != null) put("rid", rid)
                        put("ok", false)
                        put("kind", kind)
                        put("reason", reason)
                        put("message", message)
                    })
                }

                if (kind != "pause" && kind != "play" && kind != "movie") return
                if (now - connection.lastRequestAt < REQUEST_GAP_MS) {
                    deny("rate", "One request every few seconds.")
                    return
                }
                if (room.pending.size >= MAX_PENDING) {
                    deny("busy", "The host already has a full request tray.")
                    return
                }
                val payload = cleanPayload(kind, frame["payload"]) ?: run {
                    deny("bad", "That request had nothing in it.")
                    return
                }

                connection.lastRequestAt = now
                val id = "r${++room.seq}"
                room.pending[id] = Pending(connection.peer, rid, kind, now)
                val hostPeer = room.host
                if (hostPeer != null) {
                    val requester = room.guests[connection.peer]?.name.orEmpty()
                    out += Outbound.Send(hostPeer, buildJsonObject {
                        put("t", "guest-req")
                        put("id", id)
                        put("code", connection.code)
                        put("kind", kind)
                        if (requester.isNotEmpty()) put("name", requester)
                        if (payload.isNotEmpty()) put("payload", payload)
                        put("at", now)
                    })
                }
            }
        } finally {
            dispatch(out)
        }
    }

    private fun resolve(connection: ConnectionState, frame: JsonObject) {
        val out = mutableListOf<Outbound>()
        try {
            synchronized(lock) {
                if (connection.closed || connection.role != "host") return
                val room = rooms[connection.code] ?: return
                val id = frame.anyString("id") ?: ""
                val entry = room.pending.remove(id) ?: return
                out += Outbound.Send(entry.peer, buildJsonObject {
                    put("t", "req-result")
                    put("id", id)
                    if (entry.rid != null) put("rid", entry.rid)
                    put("ok", frame.bool("ok") ?: false)
                    put("kind", entry.kind)
                    val message = textValue(frame["message"], 160)
                    if (message.isNotEmpty()) put("message", message)
                })
            }
        } finally {
            dispatch(out)
        }
    }

    // ------------------------------------------------------------- lifecycle

    private fun closeConnection(connection: ConnectionState) {
        val out = mutableListOf<Outbound>()
        try {
            synchronized(lock) {
                if (connection.closed) return
                connection.closed = true
                connections.remove(connection)

                if (connection.role == "host") {
                    val room = rooms[connection.code] ?: return
                    if (room.host !== connection.peer) return
                    // Hold the room and its code for a grace window. A guest sees "The host is
                    // reconnecting." instead of the screening ending because a socket blinked.
                    room.host = null
                    val away = err("The host is reconnecting.", "host-away")
                    for (guestPeer in room.guests.keys) out += Outbound.Send(guestPeer, away)
                    room.graceTimer = schedule(HOST_GRACE_MS) {
                        val endOut = mutableListOf<Outbound>()
                        synchronized(lock) {
                            room.graceTimer = null
                            if (room.host == null && rooms[connection.code] === room) {
                                val end = buildJsonObject {
                                    put("t", "state")
                                    put("playing", false)
                                    put("end", true)
                                    put("at", clock())
                                }
                                for (guestPeer in room.guests.keys) {
                                    endOut += Outbound.Send(guestPeer, end)
                                    endOut += Outbound.CloseSoon(guestPeer, CLOSE_GRACE_MS)
                                }
                                for ((_, guest) in room.guests) guest.timer?.let { cancelTimer(it) }
                                rooms.remove(connection.code)
                            }
                        }
                        dispatch(endOut)
                    }
                } else if (connection.role == "guest") {
                    val room = rooms[connection.code] ?: return
                    val guest = room.guests[connection.peer] ?: return
                    guest.connected = false
                    dropPendingFor(room, connection.peer)
                    guest.timer?.let { cancelTimer(it) }
                    guest.timer = schedule(DROP_GRACE_MS) {
                        val rosterOut = mutableListOf<Outbound>()
                        synchronized(lock) {
                            if (!guest.connected && room.guests[connection.peer] === guest) {
                                room.guests.remove(connection.peer)
                                rosterLocked(room, rosterOut)
                            }
                        }
                        dispatch(rosterOut)
                    }
                    rosterLocked(room, out)
                }
            }
        } finally {
            dispatch(out)
        }
    }

    // --------------------------------------------------------------- helpers

    private fun rosterLocked(room: Room, out: MutableList<Outbound>) {
        room.host?.let { out += Outbound.Send(it, rosterFrame(room, it)) }
        for (peer in room.guests.keys) out += Outbound.Send(peer, rosterFrame(room, peer))
    }

    private fun rosterFrame(room: Room, selfPeer: RoomPeer): JsonObject = buildJsonObject {
        put("t", "roster")
        put("host", buildJsonObject {
            put("id", "host")
            put("name", room.hostName)
            put("joinedAt", room.createdAt)
            put("connected", room.host?.isOpen() == true)
            if (selfPeer === room.host) put("self", true)
        })
        put("guests", JsonArray(room.guests.entries
            .sortedBy { (_, guest) -> guest.joinedAt }
            .map { (peer, guest) -> participant(guest, peer === selfPeer) }))
        put("at", clock())
    }

    private fun participant(guest: Guest, self: Boolean): JsonObject = buildJsonObject {
        put("id", guest.id)
        put("name", guest.name)
        put("joinedAt", guest.joinedAt)
        put("connected", guest.connected)
        if (self) put("self", true)
    }

    private fun dropPendingFor(room: Room, peer: RoomPeer) {
        val doomed = room.pending.filterValues { it.peer === peer }.keys
        for (id in doomed) room.pending.remove(id)
    }

    private fun guestName(room: Room, raw: JsonElement?): String {
        val wanted = cleanName(raw, "")
        if (wanted.isNotEmpty()) return wanted
        var n = room.guestSeq + 1
        val taken = room.guests.values.map { it.name.lowercase() }.toSet()
        while (taken.contains("guest $n")) n += 1
        return "Guest $n"
    }

    /**
     * Only the fields the host needs travel on. Mirrors `cleanPayload` in roomEngine.ts:
     * movie asks must carry a real IMDb id and a title; everything else is dropped.
     */
    private fun cleanPayload(kind: String, payload: JsonElement?): JsonObject? {
        if (payload !is JsonObject) return if (kind == "movie") null else buildJsonObject { }
        if (kind != "movie") return buildJsonObject { }
        val imdbId = textValue(payload["imdbId"], 40)
        val title = textValue(payload["title"], 120)
        if (!Regex("^tt\\d{5,10}$").matches(imdbId) || title.isEmpty()) return null
        val poster = textValue(payload["poster"], 400)
        val query = textValue(payload["query"], 120)
        return buildJsonObject {
            put("imdbId", imdbId)
            put("title", title)
            if (poster.isNotEmpty()) put("poster", poster)
            if (query.isNotEmpty()) put("query", query)
        }
    }

    private fun err(message: String, reason: String? = null): JsonObject = buildJsonObject {
        put("t", "err")
        put("msg", message)
        if (reason != null) put("reason", reason)
    }

    private fun kicked(message: String): JsonObject = buildJsonObject {
        put("t", "kicked")
        put("msg", message)
    }

    private fun schedule(delayMillis: Long, block: () -> Unit): () -> Unit {
        val holder = arrayOfNulls<() -> Unit>(1)
        val canceller = scheduler.schedule(delayMillis) {
            val current = holder[0]
            if (current != null) synchronized(lock) { timers.remove(current) }
            block()
        }
        holder[0] = canceller
        synchronized(lock) { timers.add(canceller) }
        return canceller
    }

    private fun cancelTimer(cancel: () -> Unit) {
        synchronized(lock) { timers.remove(cancel) }
        cancel()
    }

    private fun dispatch(out: List<Outbound>) {
        if (out.isEmpty()) return
        for (item in out) {
            when (item) {
                is Outbound.Send -> {
                    if (item.peer.isOpen()) {
                        try {
                            item.peer.send(item.frame)
                        } catch (_: Throwable) {
                            // A broken transport is handled by that transport's close callback.
                        }
                    }
                }
                is Outbound.CloseSoon -> {
                    schedule(item.delayMs) {
                        try {
                            item.peer.close()
                        } catch (_: Throwable) {
                            // Already gone.
                        }
                    }
                }
            }
        }
    }
}
