package com.imluckii.watchparty.sync

import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/**
 * A LAN socket that writes one JSON frame per line. All socket I/O runs on [Dispatchers.IO];
 * callers only enqueue frames, so a UI-thread broadcast never touches the network.
 *
 * Closing drains already-queued frames before the socket goes away. That is what lets the
 * host's end-of-room frame leave the phone before the TCP connection drops.
 */
internal class TcpPeer(
    private val socket: Socket,
    private val scope: CoroutineScope,
    private val onLine: (String) -> Unit,
    private val onClosed: () -> Unit,
    private val maxFrameChars: Int = RoomWire.MAX_FRAME_CHARS,
) : RoomPeer {

    private val outbound = Channel<ByteArray>(capacity = 64)
    private val open = AtomicBoolean(true)
    private val closedNotified = AtomicBoolean(false)
    private var writer: Job? = null
    private var reader: Job? = null

    fun start() {
        writer = scope.launch(Dispatchers.IO) {
            try {
                val output = socket.getOutputStream()
                for (bytes in outbound) {
                    output.write(bytes)
                    output.flush()
                }
            } catch (_: IOException) {
                // The peer vanished; reading side will report it.
            } finally {
                try {
                    socket.close()
                } catch (_: IOException) {
                    // Already closed.
                }
            }
        }
        reader = scope.launch(Dispatchers.IO) {
            try {
                val input = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                val framer = LineFramer(maxFrameChars) { line ->
                    if (open.get()) onLine(line)
                }
                val buffer = CharArray(4096)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read > 0) framer.feed(String(buffer, 0, read))
                }
            } catch (_: IOException) {
                // Treated as a normal disconnect; the retry loop owns recovery.
            } finally {
                notifyClosed()
            }
        }
    }

    override fun send(frame: JsonObject): Boolean {
        if (!open.get()) return false
        val bytes = (RoomWire.encode(frame) + "\n").toByteArray(Charsets.UTF_8)
        val queued = outbound.trySend(bytes).isSuccess
        if (!queued) close()
        return queued
    }

    override fun close() {
        if (open.compareAndSet(true, false)) outbound.close()
    }

    override fun isOpen(): Boolean = open.get()

    private fun notifyClosed() {
        if (closedNotified.compareAndSet(false, true)) {
            open.set(false)
            outbound.close()
            onClosed()
        }
    }
}

/**
 * The host client itself when the room runs on this phone. There is no socket: coordinator
 * frames land in a channel that WatchRoom drains on its own coroutine.
 */
internal class LoopbackPeer(
    private val inbox: Channel<JsonObject>,
    private val onClosed: () -> Unit = {},
) : RoomPeer {
    private val open = AtomicBoolean(true)

    override fun send(frame: JsonObject): Boolean {
        if (!open.get()) return false
        return inbox.trySend(frame).isSuccess
    }

    override fun close() {
        if (open.compareAndSet(true, false)) {
            inbox.close()
            onClosed()
        }
    }

    override fun isOpen(): Boolean = open.get()
}

/**
 * Relay socket over OkHttp. One WebSocket text frame per sync frame, exactly as
 * `relayTransport` does. OkHttp's `send` only queues, so it is safe from the main thread.
 */
internal class RelayTransport(
    private val client: OkHttpClient,
    private val url: String,
    private val onFrame: (JsonObject) -> Unit,
    private val onOpen: () -> Unit,
    private val onClosed: (fatal: String?) -> Unit,
) : RoomPeer {

    private val open = AtomicBoolean(false)
    private val finished = AtomicBoolean(false)
    private var socket: WebSocket? = null

    /** Returns false when the URL cannot be opened as a WebSocket. */
    fun start(): Boolean {
        val request = try {
            Request.Builder().url(url).build()
        } catch (_: IllegalArgumentException) {
            return false
        }
        socket = client.newWebSocket(request, listener)
        return true
    }

    override fun send(frame: JsonObject): Boolean {
        if (!open.get()) return false
        return try {
            socket?.send(RoomWire.encode(frame)) == true
        } catch (_: Throwable) {
            false
        }
    }

    override fun close() {
        val ws = socket
        if (open.get()) ws?.close(1000, null) else ws?.cancel()
    }

    override fun isOpen(): Boolean = open.get()

    fun cancel() {
        socket?.cancel()
    }

    private fun finish(fatal: String?) {
        if (finished.compareAndSet(false, true)) {
            open.set(false)
            onClosed(fatal)
        }
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            open.set(true)
            onOpen()
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val frame = RoomWire.decode(text) ?: return
            onFrame(frame)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            finish(null)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            finish(RELAY_FAILURE)
        }
    }

    companion object {
        const val RELAY_FAILURE = "Could not reach the relay. Check the address in Settings."
    }
}
