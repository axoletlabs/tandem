package com.axolet.tandem.sync

import com.axolet.tandem.sync.RoomPhase.CONNECTING
import com.axolet.tandem.sync.RoomPhase.ENDED
import com.axolet.tandem.sync.RoomPhase.ERROR
import com.axolet.tandem.sync.RoomPhase.LIVE
import com.axolet.tandem.sync.RoomPhase.RECONNECTING
import com.axolet.tandem.sync.RoomRole.GUEST
import com.axolet.tandem.sync.RoomRole.HOST
import java.io.IOException
import java.net.BindException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient

/**
 * The room client and host. It owns both proven transports:
 *
 *  - **LAN**: this phone listens on TCP port 8987 (newline-delimited JSON) and runs a
 *    [RoomCoordinator], a port of the server in `backend/server.mjs`.
 *  - **relay**: a WebSocket to an existing tandem sync server; the server is authoritative.
 *
 * UI/player code creates one instance and observes [session]. The player calls [broadcast]
 * every ~2 seconds and immediately after host controls, per the shared contract.
 */
class WatchRoom(
    private val client: OkHttpClient,
    private val scope: CoroutineScope,
) {

    private val _session = MutableStateFlow(RoomSession())

    /** Everything the UI needs to render the room. */
    val session: StateFlow<RoomSession> = _session.asStateFlow()

    private val requestSeq = AtomicInteger(0)
    private val runtimeLock = Any()

    /** Bumped every time the current room is torn down, so work started for it can tell. */
    private val attemptSeq = AtomicInteger(0)

    @Volatile
    private var closed = false

    @Volatile
    private var runtime: Runtime? = null

    // ------------------------------------------------------------------ host

    /**
     * Host the room on this phone's Wi-Fi. Binds before returning; a failure is reported in
     * [session] as [RoomPhase.ERROR] rather than thrown. Pass `port = 0` for an ephemeral port
     * (the chosen port lands in `session.port`).
     */
    suspend fun hostLocal(name: String, port: Int = DEFAULT_PORT, preferredCode: String? = null) {
        if (closed) return
        stopCurrentRoom(resetSession = false)
        // Binding yields to other work. If the user leaves, joins or hosts again before it
        // returns, this attempt is stale and must not publish a room or keep the port.
        val attempt = attemptSeq.get()
        // Interface enumeration can be slow on Android; keep it off the caller's thread.
        val hostAddress = withContext(Dispatchers.IO) { LanAddress.find() }
        if (superseded(attempt)) return
        _session.value = RoomSession(
            role = HOST,
            phase = CONNECTING,
            local = true,
            hostAddress = hostAddress,
            port = port,
        )

        var server: ServerSocket? = null
        var bindError: Exception? = null
        try {
            // The bind itself is not interruptible on purpose: a socket that comes back after
            // cancellation must still reach the check below, or the port would stay taken.
            val opened = withContext(NonCancellable + Dispatchers.IO) {
                try {
                    ServerSocket().apply {
                        reuseAddress = true
                        bind(InetSocketAddress(port))
                    }.also { server = it }
                } catch (e: Exception) {
                    bindError = e
                    null
                }
            }
            val bound = opened ?: run {
                val failure = bindError
                val busy = failure is BindException ||
                    failure?.message?.contains("in use", ignoreCase = true) == true
                val message = when {
                    port == 0 -> "Could not start the room."
                    busy -> "Port $port is already in use on this phone. Close the other room and try again."
                    else -> "Could not start the room on port $port."
                }
                if (!superseded(attempt)) _session.update { it.copy(phase = ERROR, message = message) }
                return
            }
            if (superseded(attempt)) {
                runCatching { bound.close() }
                return
            }
            val rt = newRuntime(HOST, local = true, initialName = name.trim().take(24))
            rt.server = bound
            _session.update {
                it.copy(port = bound.localPort, hostAddress = hostAddress ?: it.hostAddress)
            }

            val coordinator = RoomCoordinator(
                scheduler = CoroutineRoomScheduler(rt.scope),
                preferredCode = preferredCode?.trim()?.uppercase()?.takeIf { it.length == 6 },
            )
            rt.coordinator = coordinator

            val inbox = Channel<JsonObject>(Channel.UNLIMITED)
            val loopback = LoopbackPeer(inbox)
            rt.hostLoop = loopback
            rt.hostConnection = coordinator.connect(loopback)

            rt.scope.launch {
                for (frame in inbox) {
                    if (rt.leaving) break
                    handleFrame(rt, frame)
                }
            }
            rt.scope.launch { acceptGuests(rt, coordinator, bound) }

            rt.hostConnection?.receive(RoomWire.encode(RoomWire.create(rt.initialName.ifBlank { null })))
        } catch (t: Throwable) {
            // Whatever went wrong, this attempt's own socket must not stay bound. A newer room
            // that replaced this attempt owns the runtime now and is left alone.
            runCatching { server?.close() }
            if (superseded(attempt)) {
                if (t is CancellationException) throw t
                return
            }
            stopCurrentRoom(resetSession = false)
            if (t is CancellationException) throw t
            _session.update {
                it.copy(phase = ERROR, message = "Could not start the room on port ${server?.localPort ?: port}.")
            }
        }
    }

    private fun superseded(attempt: Int): Boolean = closed || attemptSeq.get() != attempt

    /** Host through a relay WebSocket. The server is authoritative for the code it hands out. */
    fun hostRelay(
        name: String,
        relayUrl: String,
        preferredCode: String? = null,
        hostKey: String? = null,
    ) {
        if (closed) return
        stopCurrentRoom(resetSession = false)
        val reuse = preferredCode?.trim()?.uppercase()?.takeIf { RoomCode.isValid(it) }.orEmpty()
        _session.value = RoomSession(role = HOST, phase = CONNECTING, local = false, port = DEFAULT_PORT, code = reuse)
        val rt = newRuntime(HOST, local = false, initialName = name.trim().take(24))
        rt.hostKey = hostKey?.takeIf { it.length in 1..256 }
        val url = normalizeRelayUrl(relayUrl)
        if (url.isBlank()) {
            patch(rt) { it.copy(phase = ERROR, message = RELAY_EXPLAINER) }
            return
        }
        rt.scope.launch { hostRelayLoop(rt, url) }
    }

    /** Reclaim secret issued by the relay for the active hosted room, or null. */
    fun currentHostKey(): String? = runtime?.takeIf { it.role == HOST && !it.local && !it.leaving }?.hostKey

    // ------------------------------------------------------------------ join

    /**
     * Join a room. [JoinTarget.host] non-null means the host phone on the LAN; null means the
     * relay whose room code is [JoinTarget.code].
     */
    fun join(target: JoinTarget, name: String, relayUrl: String = DEFAULT_RELAY_URL) {
        if (closed) return
        stopCurrentRoom(resetSession = false)

        val code = target.code.trim().uppercase()
        val local = !target.host.isNullOrBlank()
        val initialName = name.trim().take(24)
        _session.value = RoomSession(
            role = GUEST,
            phase = CONNECTING,
            code = code,
            local = local,
            hostAddress = if (local) target.host?.trim() else null,
            port = if (local) target.port else DEFAULT_PORT,
        )
        val rt = newRuntime(GUEST, local = local, initialName = initialName)
        rt.settledName.set(initialName)

        val url = normalizeRelayUrl(relayUrl)
        if (!local && url.isBlank()) {
            patch(rt) { it.copy(phase = ERROR, message = RELAY_EXPLAINER) }
            return
        }
        rt.scope.launch { guestLoop(rt, target, url) }
    }

    // --------------------------------------------------------------- actions

    /** Host: push the current playback clock. Ignored when there is no film yet. */
    fun broadcast(state: PlaybackSnapshot) {
        val rt = runtime ?: return
        if (rt.role != HOST || rt.leaving) return
        // A direct HTTPS source may have no infoHash; the stream URL is enough to identify it.
        if (state.infoHash.isBlank() && state.streamUrl.isNullOrBlank()) return
        sendHostFrame(rt, RoomWire.state(state))
        patch(rt) {
            val at = if (state.at != 0L) state.at else System.currentTimeMillis()
            it.copy(lastState = state.copy(at = at))
        }
    }

    /** Guest: ask the host for pause/play, or for a film. One ask at a time. */
    fun request(kind: String, payload: MovieRequest? = null) {
        val rt = runtime ?: return
        if (rt.role != GUEST || rt.leaving || kind.isBlank()) return
        // No host in the room, no one to answer: an ask sent into a host-away wait is lost.
        if (_session.value.phase != LIVE) return
        // Double taps and repeated asks while one is still pending would just stack up on the
        // host's screen; the pending ask is the answer to every tap until it is resolved, or
        // until it has clearly been lost.
        val pending = _session.value.pendingRequest
        if (pending != null) {
            if (System.currentTimeMillis() - _session.value.pendingSince < GUEST_REQUEST_TIMEOUT_MS) return
            patch(rt) { it.copy(pendingRequest = null, pendingSince = 0) }
        }
        val rid = "c${requestSeq.incrementAndGet()}"
        if (rt.wire?.send(RoomWire.request(rid, kind, payload)) == true) {
            patch(rt) { it.copy(pendingRequest = kind, pendingSince = System.currentTimeMillis()) }
        }
    }

    /** Drop a stale ask after the host stopped answering, so the next tap is not blocked. */
    fun clearPending() {
        val rt = runtime ?: return
        if (rt.role != GUEST) return
        patch(rt) { it.copy(pendingRequest = null, pendingSince = 0) }
    }

    /** Host: answer a guest request so their screen stops waiting. */
    fun resolve(id: String, accepted: Boolean, message: String? = null) {
        val rt = runtime ?: return
        if (rt.role != HOST || rt.leaving) return
        val text = message?.take(160)?.takeIf { it.isNotEmpty() }
        sendHostFrame(rt, RoomWire.resolve(id, accepted, text))
        patch(rt) { it.copy(requests = it.requests.filterNot { request -> request.id == id }) }
    }

    /** Host: remove a guest for the rest of the room's life. */
    fun kick(id: String) {
        val rt = runtime ?: return
        if (rt.role != HOST || rt.leaving || id.isBlank()) return
        sendHostFrame(rt, RoomWire.kick(id))
    }

    /** Leave the room. The instance stays usable for another host/join. */
    fun leave() {
        if (closed) return
        stopCurrentRoom(resetSession = true)
    }

    /** Close the room and this instance. Later calls are no-ops. */
    fun close() {
        if (closed) return
        closed = true
        stopCurrentRoom(resetSession = true)
    }

    // -------------------------------------------------------------- internals

    private fun newRuntime(role: RoomRole, local: Boolean, initialName: String): Runtime {
        val parentJob = scope.coroutineContext[Job]
        val childJob = SupervisorJob(parentJob)
        val runtimeScope = CoroutineScope(scope.coroutineContext + childJob + Dispatchers.IO)
        val rt = Runtime(role, local, initialName, runtimeScope)
        synchronized(runtimeLock) { runtime = rt }
        // An unanswered ask must not stay on the host's tray (or block the guest) forever.
        if (role == HOST) rt.scope.launch { sweepRequests(rt) }
        return rt
    }

    private fun stopCurrentRoom(resetSession: Boolean) {
        attemptSeq.incrementAndGet()
        val rt = synchronized(runtimeLock) {
            runtime.also { runtime = null }
        }
        if (rt != null) {
            rt.leaving = true
            if (rt.role == HOST && rt.local) rt.coordinator?.shutdown()
            rt.wire?.close()
            rt.hostLoop?.close()
            runCatching { rt.server?.close() }

            val graceful = rt.role == HOST
            if (graceful) {
                // The coordinator queued end frames; let the socket writers flush them before the
                // room's scope is cancelled. Use a tiny detached scope so a caller that tears its
                // own scope down at the same moment cannot strand the host's sockets.
                val cleaner = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                cleaner.launch {
                    delay(200)
                    closeRuntimeNow(rt)
                    cleaner.cancel()
                }
            } else {
                closeRuntimeNow(rt)
            }
        }
        if (resetSession) _session.value = RoomSession()
    }

    private fun closeRuntimeNow(rt: Runtime) {
        for (socket in rt.sockets.toList()) {
            runCatching { socket.close() }
        }
        rt.sockets.clear()
        runCatching { rt.wire?.close() }
        runCatching { rt.scope.cancel() }
    }

    private suspend fun acceptGuests(rt: Runtime, coordinator: RoomCoordinator, server: ServerSocket) {
        while (currentCoroutineContext().isActive && !rt.leaving) {
            val socket = try {
                server.accept()
            } catch (e: IOException) {
                if (!rt.leaving) {
                    patch(rt) {
                        it.copy(
                            phase = ERROR,
                            message = "Could not start the room on port ${server.localPort}.",
                        )
                    }
                }
                break
            }
            // Eight guests at most, so this leaves wide room for peers still saying hello and
            // for sockets on their way out, while a flood of connections cannot pile up here.
            if (rt.sockets.size >= MAX_SOCKETS) {
                runCatching { socket.close() }
                continue
            }
            rt.sockets.add(socket)
            runCatching {
                socket.tcpNoDelay = true
                socket.keepAlive = true
            }

            var connection: RoomConnection? = null
            val peer = TcpPeer(
                socket = socket,
                scope = rt.scope,
                onLine = { line -> connection?.receive(line) },
                onClosed = {
                    rt.sockets.remove(socket)
                    connection?.closed()
                },
            )
            connection = coordinator.connect(peer)
            peer.start()
        }
    }

    // ------------------------------------------------------------- relay loops

    private suspend fun hostRelayLoop(rt: Runtime, relayUrl: String) {
        var fatal: String? = null
        while (currentCoroutineContext().isActive && !rt.leaving && !rt.finite) {
            patch(rt) { it.copy(phase = if (rt.retries == 0) CONNECTING else RECONNECTING) }
            rt.sawRoom = false
            fatal = null
            val end = relayAttempt(rt, relayUrl) {
                // Reuse the code this host already published: guests keep the link they were
                // given through a tunnel drop, a cell handoff or an app restart. The key the
                // relay issued for it proves this is the same host coming back.
                val reuse = _session.value.code.takeIf { it.isNotBlank() }
                RoomWire.create(rt.initialName.ifBlank { null }, reuse, rt.hostKey)
            }
            if (rt.leaving || rt.finite || end.finite || !currentCoroutineContext().isActive) return
            if (end.fatal != null) fatal = end.fatal
            if (rt.sawRoom) {
                rt.retries = 0
                rt.retryStartedAt = 0L
            } else {
                if (rt.retryStartedAt == 0L) rt.retryStartedAt = System.currentTimeMillis()
                if (System.currentTimeMillis() - rt.retryStartedAt >= RETRY_WINDOW_MS) {
                    patch(rt) {
                        it.copy(
                            phase = ERROR,
                            message = fatal ?: "Lost the sync server. Your room is closed.",
                        )
                    }
                    return
                }
            }
            rt.retries += 1
            delay(reconnectDelay(rt.retries))
        }
    }

    private suspend fun guestLoop(rt: Runtime, target: JoinTarget, relayUrl: String) {
        val code = target.code.trim().uppercase()
        val host = target.host?.trim()
        var fatal: String? = null
        // A link can carry a LAN hint for a host that is no longer on that network. Try the hint
        // once; if the address is unreachable, fall back to the relay for the same code instead
        // of dead-ending on "not found".
        var useHint = !host.isNullOrBlank()
        var relayTried = false

        while (currentCoroutineContext().isActive && !rt.leaving && !rt.finite) {
            patch(rt) { it.copy(phase = if (rt.retries == 0) CONNECTING else RECONNECTING) }
            rt.sawRoom = false
            fatal = null

            val end = if (useHint) {
                tcpGuestAttempt(rt, host!!, target.port, code)
            } else {
                relayTried = true
                relayAttempt(rt, relayUrl) {
                    val name = rt.settledName.get().ifBlank { rt.initialName }
                    RoomWire.join(code, name.ifBlank { null })
                }
            }
            if (rt.leaving || rt.finite || end.finite || !currentCoroutineContext().isActive) return
            if (useHint && end.unreachable && !relayTried) {
                // The hint is stale or the host is not on this Wi-Fi. Keep trying through the
                // relay; the room code is authoritative there.
                useHint = false
                rt.retries = 0
                patch(rt) { it.copy(local = false, hostAddress = null) }
                continue
            }
            // A dropped connection also drops the ask: never show "waiting" forever.
            patch(rt) { it.copy(pendingRequest = null, pendingSince = 0) }
            if (end.fatal != null) fatal = end.fatal
            if (rt.sawRoom) {
                rt.retries = 0
                rt.retryStartedAt = 0L
            } else {
                if (rt.retryStartedAt == 0L) rt.retryStartedAt = System.currentTimeMillis()
                if (System.currentTimeMillis() - rt.retryStartedAt >= RETRY_WINDOW_MS) {
                    val message = fatal ?: if (useHint) {
                        "Could not stay connected to $host:${target.port}. Check that both phones are " +
                            "on the same Wi-Fi and the host still has the room open."
                    } else {
                        "Lost the room. The host may have closed it."
                    }
                    patch(rt) { it.copy(phase = ERROR, message = message) }
                    return
                }
            }
            rt.retries += 1
            delay(reconnectDelay(rt.retries))
        }
    }

    /** Fast at first, then settle at a few seconds: never give up inside [RETRY_WINDOW_MS]. */
    private fun reconnectDelay(retries: Int): Long =
        (1_200L * retries).coerceIn(1_200L, 8_000L)

    private suspend fun relayAttempt(
        rt: Runtime,
        url: String,
        hello: () -> JsonObject,
    ): AttemptEnd = suspendCancellableCoroutine<AttemptEnd> { cont ->
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        val heartbeat = AtomicReference<Job?>(null)
        lateinit var transport: RelayTransport

        fun finish(result: AttemptEnd) {
            if (!done.compareAndSet(false, true)) return
            heartbeat.get()?.cancel()
            if (rt.wire === transport) rt.wire = null
            if (cont.isActive) cont.resume(result)
        }

        transport = RelayTransport(
            client = client,
            url = url,
            onFrame = { frame -> handleFrame(rt, frame) },
            onOpen = {
                rt.wire = transport
                rt.lastPongAt = System.currentTimeMillis()
                heartbeat.set(rt.scope.launch {
                    while (isActive) {
                        delay(HEARTBEAT_MS)
                        val now = System.currentTimeMillis()
                        if (rt.lastPongAt > 0 && now - rt.lastPongAt > WATCHDOG_MS) {
                            // A half-open socket (cell handoff, tunnel drop) never reports a
                            // failure; no pong for this long means it is dead.
                            finish(AttemptEnd(finite = rt.finite, fatal = null))
                            break
                        }
                        transport.send(RoomWire.ping())
                    }
                })
                transport.send(hello())
            },
            onClosed = { fatal -> finish(AttemptEnd(finite = rt.finite, fatal = fatal)) },
        )

        if (!transport.start()) {
            finish(
                AttemptEnd(
                    finite = false,
                    fatal = "That relay address is not a working WebSocket URL.",
                ),
            )
            return@suspendCancellableCoroutine
        }

        cont.invokeOnCancellation {
            heartbeat.get()?.cancel()
            transport.cancel()
        }
    }

    private suspend fun tcpGuestAttempt(
        rt: Runtime,
        host: String,
        port: Int,
        code: String,
    ): AttemptEnd {
        val socket = try {
            withContext(Dispatchers.IO) {
                Socket().apply {
                    connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
                    tcpNoDelay = true
                    keepAlive = true
                }
            }
        } catch (e: IOException) {
            return AttemptEnd(finite = false, fatal = "Could not reach the host at $host:$port.", unreachable = true)
        }

        if (rt.leaving) {
            runCatching { socket.close() }
            return AttemptEnd(finite = false, fatal = null)
        }

        rt.sockets.add(socket)
        val closed = CompletableDeferred<Unit>()
        var heartbeat: Job? = null
        lateinit var peer: TcpPeer

        peer = TcpPeer(
            socket = socket,
            scope = rt.scope,
            onLine = { line -> RoomWire.decode(line)?.let { frame -> handleFrame(rt, frame) } },
            onClosed = {
                rt.sockets.remove(socket)
                if (!closed.isCompleted) closed.complete(Unit)
            },
        )
        rt.wire = peer
        peer.start()
        rt.lastPongAt = System.currentTimeMillis()

        val name = rt.settledName.get().ifBlank { rt.initialName }
        peer.send(RoomWire.join(code, name.ifBlank { null }))
        heartbeat = rt.scope.launch {
            while (isActive) {
                delay(HEARTBEAT_MS)
                val now = System.currentTimeMillis()
                if (rt.lastPongAt > 0 && now - rt.lastPongAt > WATCHDOG_MS) {
                    runCatching { peer.close() }
                    break
                }
                peer.send(RoomWire.ping())
            }
        }

        try {
            closed.await()
        } finally {
            heartbeat?.cancel()
            runCatching { peer.close() }
            rt.sockets.remove(socket)
            if (rt.wire === peer) rt.wire = null
        }
        return AttemptEnd(finite = rt.finite, fatal = null)
    }

    // ----------------------------------------------------------- frame handling

    private fun handleFrame(rt: Runtime, frame: JsonObject) {
        if (rt.leaving) return
        when (frame.string("t")) {
            "room" -> onRoom(rt, frame)
            "roster" -> onRoster(rt, frame)
            "state" -> if (rt.role == GUEST) onState(rt, frame)
            "guest-req" -> if (rt.role == HOST) onGuestRequest(rt, frame)
            "req-result" -> if (rt.role == GUEST) onResult(rt, frame)
            "kicked" -> onKicked(rt, frame)
            "err" -> onError(rt, frame)
            "pong" -> rt.lastPongAt = System.currentTimeMillis()
            "ping" -> rt.wire?.send(RoomWire.pong())
            else -> Unit
        }
    }

    private fun onRoom(rt: Runtime, frame: JsonObject) {
        rt.sawRoom = true
        val code = frame.string("code")?.uppercase().orEmpty()
        val selfName = frame.string("selfName")
        if (rt.role == GUEST && !selfName.isNullOrBlank()) rt.settledName.set(selfName)
        // Only the relay issues a key, and only to the host. A different code means a new room
        // with a new key, so the stored one is simply replaced.
        if (rt.role == HOST) rt.hostKey = frame.string("hostKey")?.takeIf { it.length in 1..256 }

        patch(rt) {
            it.copy(
                phase = LIVE,
                code = code.ifBlank { it.code },
                message = null,
                reason = null,
            )
        }
        if (rt.role == GUEST) {
            frame.obj("state")?.let { applyState(rt, it) }
        }
    }

    private fun onRoster(rt: Runtime, frame: JsonObject) {
        val hostObj = frame.obj("host") ?: return
        if (hostObj.string("name") == null) return
        val host = hostObj.toParticipant(fallbackId = "host")
        val guests = frame.array("guests").orEmpty()
            .mapNotNull { (it as? JsonObject)?.toParticipant() }
        patch(rt) {
            // A roster means the host is back in the room; clear the wait its drop put up.
            val waitingForHost = it.phase == RECONNECTING && it.reason == "host-away"
            it.copy(
                participants = listOf(host) + guests,
                phase = if (waitingForHost) LIVE else it.phase,
                message = if (waitingForHost) null else it.message,
                reason = if (waitingForHost) null else it.reason,
            )
        }
    }

    private fun onState(rt: Runtime, frame: JsonObject) {
        applyState(rt, frame)
    }

    private fun applyState(rt: Runtime, frame: JsonObject) {
        val snapshot = RoomWire.toSnapshot(frame, System.currentTimeMillis())
        if (snapshot.end) {
            rt.finite = true
            patch(rt) {
                it.copy(
                    phase = ENDED,
                    lastState = snapshot,
                    message = "The host ended the screening.",
                )
            }
            rt.wire?.close()
            return
        }
        patch(rt) {
            // State can only come from a host that is present; a wait for one is over.
            val waitingForHost = it.phase == RECONNECTING && it.reason == "host-away"
            it.copy(
                lastState = snapshot,
                phase = if (waitingForHost) LIVE else it.phase,
                message = if (waitingForHost) null else it.message,
                reason = if (waitingForHost) null else it.reason,
            )
        }
    }

    private fun onGuestRequest(rt: Runtime, frame: JsonObject) {
        val id = frame.anyString("id") ?: return
        val kind = frame.string("kind") ?: return
        val payload = frame.obj("payload")?.let { RoomWire.toMovieRequest(it) }
        val request = GuestRequest(
            id = id,
            kind = kind,
            payload = payload,
            at = frame.long("at") ?: System.currentTimeMillis(),
            name = frame.string("name").orEmpty(),
            receivedAt = System.currentTimeMillis(),
        )
        patch(rt) { session ->
            val duplicate = session.requests.any { existing ->
                existing.id == id ||
                    (
                        existing.kind == request.kind &&
                            existing.payload?.imdbId == request.payload?.imdbId &&
                            System.currentTimeMillis() - existing.receivedAt < DUPLICATE_WINDOW_MS
                        )
            }
            if (duplicate) {
                session
            } else {
                session.copy(requests = (listOf(request) + session.requests).take(MAX_TRAY))
            }
        }
    }

    private fun onResult(rt: Runtime, frame: JsonObject) {
        val result = RequestResult(
            rid = frame.string("rid"),
            ok = frame.bool("ok") ?: false,
            kind = frame.string("kind") ?: "",
            message = frame.string("message"),
            reason = frame.string("reason"),
        )
        patch(rt) { it.copy(lastResult = result, pendingRequest = null, pendingSince = 0) }
    }

    private fun onKicked(rt: Runtime, frame: JsonObject) {
        rt.finite = true
        val message = frame.string("msg") ?: "The host removed you from the room."
        patch(rt) { it.copy(phase = ENDED, message = message, requests = emptyList(), pendingRequest = null, pendingSince = 0) }
        rt.wire?.close()
    }

    private fun onError(rt: Runtime, frame: JsonObject) {
        val reason = frame.string("reason")
        val msg = frame.string("msg")
        // The relay must say something when the host's socket blinks, but the room is still
        // held: ending the session here would throw away a screening that is about to resume.
        if (reason == "host-away" && rt.role == GUEST) {
            patch(rt) {
                it.copy(
                    phase = RECONNECTING,
                    message = msg ?: "The host is reconnecting.",
                    reason = reason,
                    pendingRequest = null,
                    pendingSince = 0,
                    participants = it.participants.map { p ->
                        if (p.id == "host") p.copy(connected = false) else p
                    },
                )
            }
            return
        }
        rt.finite = true
        val fallback = if (rt.role == GUEST) "Could not join that room." else "Could not start the room."
        patch(rt) {
            it.copy(
                phase = ERROR,
                message = msg ?: fallback,
                reason = reason,
            )
        }
        rt.wire?.close()
    }

    private fun sendHostFrame(rt: Runtime, frame: JsonObject) {
        if (rt.leaving) return
        if (rt.local) {
            rt.hostConnection?.receive(RoomWire.encode(frame))
        } else {
            rt.wire?.send(frame)
        }
    }

    private fun patch(rt: Runtime, block: (RoomSession) -> RoomSession) {
        if (closed || runtime !== rt || rt.leaving) return
        _session.update(block)
    }

    /**
     * Host side of the ask timeout: after [GUEST_REQUEST_TIMEOUT_MS] the tray entry goes away and
     * the guest gets a refusal, so their "waiting" row and next tap are released at the same time.
     */
    private suspend fun sweepRequests(rt: Runtime) {
        while (currentCoroutineContext().isActive && !rt.leaving) {
            delay(1_000)
            val now = System.currentTimeMillis()
            val open = _session.value.requests.filter { it.isExpired(now) }
            if (open.isEmpty()) continue
            val ids = open.mapTo(HashSet()) { it.id }
            for (request in open) {
                sendHostFrame(rt, RoomWire.resolve(request.id, false, "The host didn't answer in time."))
            }
            patch(rt) { it.copy(requests = it.requests.filterNot { request -> request.id in ids }) }
        }
    }

    private fun JsonObject.toParticipant(fallbackId: String = ""): Participant = Participant(
        id = string("id") ?: fallbackId,
        name = string("name").orEmpty(),
        joinedAt = long("joinedAt") ?: 0L,
        connected = bool("connected") ?: true,
        self = bool("self") ?: false,
    )

    private class Runtime(
        val role: RoomRole,
        val local: Boolean,
        val initialName: String,
        val scope: CoroutineScope,
    ) {
        val settledName = AtomicReference("")

        @Volatile var leaving = false
        @Volatile var finite = false
        @Volatile var sawRoom = false
        @Volatile var retries = 0
        @Volatile var wire: RoomPeer? = null
        @Volatile var retryStartedAt = 0L
        @Volatile var lastPongAt = 0L

        /** The relay's secret for this host's room; null for a LAN room or before the first room frame. */
        @Volatile var hostKey: String? = null

        var coordinator: RoomCoordinator? = null
        var hostConnection: RoomConnection? = null
        var hostLoop: LoopbackPeer? = null
        var server: ServerSocket? = null
        val sockets = Collections.synchronizedSet(mutableSetOf<Socket>())
    }

    private data class AttemptEnd(val finite: Boolean, val fatal: String?, val unreachable: Boolean = false)

    /** Mirrors `normalizeRelay` in the proven config: default to wss, trim trailing slashes. */
    private fun normalizeRelayUrl(raw: String): String {
        var trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        if (!Regex("^[a-z]+://", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)) {
            trimmed = "wss://$trimmed"
        }
        trimmed = trimmed
            .replaceFirst(Regex("^https://", RegexOption.IGNORE_CASE), "wss://")
            .replaceFirst(Regex("^http://", RegexOption.IGNORE_CASE), "ws://")
            .trimEnd('/')
        if (!Regex("^wss?://\\S+$", RegexOption.IGNORE_CASE).matches(trimmed)) return ""
        return trimmed
    }

    companion object {
        const val DEFAULT_PORT: Int = 8987
        const val DEFAULT_RELAY_URL: String = "wss://tandem.axolet.com/relay"

        /** The relay's address that 0.1.45 and 0.1.46 used while it moved servers; a saved setting that still names it is migrated. */
        const val LEGACY_RELAY_URL: String = "wss://relay.tandem.axolet.com/relay"

        private const val HEARTBEAT_MS = 10_000L
        private const val WATCHDOG_MS = 30_000L

        /** Keep reconnecting for this long before declaring the room gone. */
        private const val RETRY_WINDOW_MS = 120_000L
        private const val CONNECT_TIMEOUT_MS = 5_000
        private const val MAX_TRAY = 12

        /** Sockets a LAN host keeps open at once; a room holds at most eight guests. */
        private const val MAX_SOCKETS = 24

        /** An identical ask from the same guest inside this window is the same ask. */
        private const val DUPLICATE_WINDOW_MS = 30_000L

        private const val RELAY_EXPLAINER =
            "Sessions over the internet need a relay. Add a relay address in Settings, or host " +
                "on the same Wi-Fi."
    }
}
