package com.axolet.tandem.sync

/**
 * Public room models. These mirror the wire types used by the proven Expo client
 * (`src/lib/useWatchRoom.ts`) so a native guest can join an existing room and vice versa.
 */

enum class RoomRole { HOST, GUEST }

enum class RoomPhase { IDLE, CONNECTING, LIVE, RECONNECTING, ENDED, ERROR }

/** One row of the room roster, as the room server sees it. */
data class Participant(
    val id: String,
    val name: String,
    val joinedAt: Long = 0,
    val connected: Boolean = true,
    /** True on the receiver's own row. */
    val self: Boolean = false,
)

/** A guest's film ask. */
data class MovieRequest(
    val imdbId: String,
    val title: String,
    val poster: String? = null,
    val query: String? = null,
)

/** A guest's ask, as the host receives it. [id] is the server's handle for the resolve. */
data class GuestRequest(
    val id: String,
    val kind: String,
    val payload: MovieRequest? = null,
    val at: Long = 0,
    /** Who asked; the host toast names them. */
    val name: String = "",
    /** Local receipt time, so an unanswered ask expires on this phone's clock, not the guest's. */
    val receivedAt: Long = System.currentTimeMillis(),
)

/** How long a guest ask waits for an answer before it is resolved as timed out. */
internal const val GUEST_REQUEST_TIMEOUT_MS = 30_000L

internal fun GuestRequest.isExpired(now: Long = System.currentTimeMillis()): Boolean =
    now - receivedAt >= GUEST_REQUEST_TIMEOUT_MS

/** What came back for a request this guest sent (`rid` is the client's own tag). */
data class RequestResult(
    val rid: String? = null,
    val ok: Boolean,
    val kind: String,
    val message: String? = null,
    /** `rate`, `busy` or `bad` when the server denied the ask. */
    val reason: String? = null,
)

/** The host's playback clock, as it travels to guests. */
data class PlaybackSnapshot(
    val infoHash: String = "",
    val fileIdx: Int = 0,
    val title: String = "",
    val poster: String? = null,
    val playing: Boolean = false,
    val position: Double = 0.0,
    /** Server/receiver stamp, milliseconds since epoch. */
    val at: Long = 0,
    val end: Boolean = false,
    val streamUrl: String? = null,
    /** Announce URLs for this exact stream, so a guest does not have to search for peers again. */
    val trackers: List<String> = emptyList(),
    /** The file the host picked inside the torrent, when the addon named it. */
    val filename: String? = null,
    /** The host is waiting on data; the guest should keep the film open, not pause it. */
    val buffering: Boolean = false,
    /** Monotonic per host session; lets a guest drop a frame that arrived out of order. */
    val seq: Long = 0,
)

/** Everything the UI needs to render the room, exposed as [WatchRoom.session]. */
data class RoomSession(
    val role: RoomRole? = null,
    val phase: RoomPhase = RoomPhase.IDLE,
    val code: String = "",
    val local: Boolean = true,
    val hostAddress: String? = null,
    val port: Int = 8987,
    val participants: List<Participant> = emptyList(),
    val requests: List<GuestRequest> = emptyList(),
    val lastState: PlaybackSnapshot? = null,
    val lastResult: RequestResult? = null,
    /** Kind of the guest ask that is still waiting for the host's answer. */
    val pendingRequest: String? = null,
    /** When that ask was sent, so a host that never answers cannot block the next one forever. */
    val pendingSince: Long = 0,
    val message: String? = null,
    /** Machine reason from the server, e.g. `not-found`, `full`, `host-away`. */
    val reason: String? = null,
)

/**
 * Where a guest should connect. A non-null [host] means an on-device room on the LAN;
 * a null [host] means the relay whose room code is [code].
 */
data class JoinTarget(
    val code: String,
    val host: String? = null,
    val port: Int = 8987,
)
