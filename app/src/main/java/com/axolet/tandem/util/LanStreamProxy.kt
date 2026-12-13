package com.axolet.tandem.util

import java.io.BufferedInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ExecutorService
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Exposes only the selected video on LAN, even when Stremio binds its engine to loopback.
 *
 * Nothing listens until this phone hosts a room on its Wi-Fi. Guests then play a link that
 * carries a secret, and the secret travels only inside the room, so a neighbour on the same
 * Wi-Fi cannot help themselves to whatever the host is watching.
 */
class LanStreamProxy(client: OkHttpClient) : AutoCloseable {
    // HTTPS sources refuse HTTPS->HTTP downgrade redirects before a cleartext hop is sent,
    // while HTTP sources (e.g. a local server or an upgrade redirect) can still upgrade to HTTPS.
    private val httpsClient = client.newBuilder()
        .cache(null)
        .readTimeout(60, TimeUnit.SECONDS)
        .followSslRedirects(false)
        .build()
    private val httpClient = client.newBuilder()
        .cache(null)
        .readTimeout(60, TimeUnit.SECONDS)
        .followSslRedirects(true)
        .build()
    @Volatile private var source: String? = null
    @Volatile private var server: ServerSocket? = null
    @Volatile private var secret: String? = null
    @Volatile private var boundPort = PORT
    private var executor: ExecutorService? = null
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val calls = ConcurrentHashMap.newKeySet<Call>()
    private val slots = Semaphore(20)
    private val random = SecureRandom()

    /**
     * Remembers [url] as the stream guests are served. The listener opens only while
     * [listening] is set, which the caller ties to hosting a room on this phone's Wi-Fi.
     * Returns false when the listener was wanted and could not be opened.
     */
    @Synchronized
    fun setSource(url: String, listening: Boolean = false): Boolean {
        source = url
        return !listening || open()
    }

    /**
     * The link guests on this Wi-Fi should play, or null while nothing is shared: no listener,
     * or no film behind it. A busy 11473 must not fail the film, so the fixed port is bound
     * when possible and any free port otherwise; the link carries whichever was bound.
     */
    fun sharedUrl(hostAddress: String): String? {
        val current = secret ?: return null
        if (server == null || source == null) return null
        return "http://$hostAddress:$boundPort/$current/stream"
    }

    private fun open(): Boolean {
        if (server != null) return true
        val listener = bindListener() ?: return false
        val bytes = ByteArray(SECRET_BYTES)
        random.nextBytes(bytes)
        boundPort = listener.localPort
        secret = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        val workers = Executors.newCachedThreadPool { runnable -> Thread(runnable, "tandem-video-proxy").apply { isDaemon = true } }
        server = listener
        executor = workers
        workers.execute {
            while (!listener.isClosed) {
                val socket = try { listener.accept() } catch (_: IOException) { break }
                if (!slots.tryAcquire()) { socket.close(); continue }
                sockets.add(socket)
                try {
                    workers.execute {
                        try { serve(socket) } catch (_: IOException) { /* client disconnected or upstream failed */ }
                        finally { sockets.remove(socket); runCatching { socket.close() }; slots.release() }
                    }
                } catch (_: java.util.concurrent.RejectedExecutionException) { sockets.remove(socket); socket.close(); slots.release() }
            }
        }
        return true
    }

    private fun bindListener(): ServerSocket? {
        val fixed = runCatching {
            ServerSocket().apply {
                reuseAddress = true
                bind(java.net.InetSocketAddress(InetAddress.getByName("0.0.0.0"), PORT))
            }
        }.getOrNull()
        if (fixed != null) return fixed
        return runCatching {
            ServerSocket().apply {
                reuseAddress = true
                bind(java.net.InetSocketAddress(InetAddress.getByName("0.0.0.0"), 0))
            }
        }.getOrNull()
    }

    /** Only `/<secret>/stream` is served. The comparison does not leak the secret by timing. */
    private fun authorised(path: String): Boolean {
        val current = secret ?: return false
        return MessageDigest.isEqual(
            path.toByteArray(Charsets.UTF_8),
            "/$current/stream".toByteArray(Charsets.UTF_8),
        )
    }

    private fun serve(socket: Socket) {
        socket.soTimeout = IDLE_TIMEOUT_MS
        socket.tcpNoDelay = true
        val input = BufferedInputStream(socket.getInputStream())
        // 256 KB of buffer: a flush per upstream read was two syscalls per 64 KB and defeated
        // the buffering entirely. Media3 reuses this socket for the next range request.
        val output = java.io.BufferedOutputStream(socket.getOutputStream(), 256 * 1024)
        var headerBytes = 0
        var deadline = 0L

        fun readLine(): String? {
            val line = StringBuilder()
            while (true) {
                if (System.nanoTime() > deadline) throw IOException("Request head took too long")
                val value = input.read()
                if (value < 0) return null
                if (++headerBytes > 64 * 1024) throw IOException("Header too large")
                // A request may wait before it starts, but once started it must finish quickly,
                // or a peer on the same Wi-Fi could hold every slot just by going slow: the
                // read timeout catches a peer that falls silent, the deadline one that drips.
                if (headerBytes == 1) {
                    deadline = System.nanoTime() + HEAD_NANOS
                    socket.soTimeout = HEAD_TIMEOUT_MS
                }
                if (value == 10) return line.toString().trimEnd('\r')
                line.append(value.toChar())
            }
        }

        while (!socket.isClosed) {
            headerBytes = 0
            socket.soTimeout = IDLE_TIMEOUT_MS
            deadline = System.nanoTime() + IDLE_NANOS
            val requestLine = readLine() ?: return
            if (requestLine.isEmpty()) continue
            val parts = requestLine.split(' ')
            val method = parts.getOrNull(0)
            val path = parts.getOrNull(1)?.substringBefore('?')
            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readLine() ?: return
                if (line.isEmpty()) break
                val separator = line.indexOf(':')
                if (separator > 0) headers[line.substring(0, separator).lowercase()] = line.substring(separator + 1).trim()
            }
            val keepAlive = !headers["connection"].orEmpty().contains("close", ignoreCase = true)
            if (method !in listOf("GET", "HEAD") || path == null || !authorised(path)) {
                // Always close after a refusal: bytes of a request body left unread would
                // otherwise be taken for the next request line.
                val status = if (path?.endsWith("/stream") == true) "403 Forbidden" else "404 Not Found"
                writeHeadOnly(output, status, keepAlive = false)
                return
            }
            val url = source
            if (url == null) {
                writeHeadOnly(output, "503 Service Unavailable", keepAlive)
                if (!keepAlive) return
                continue
            }
            val request = Request.Builder().url(url).method(method!!, null).header("Accept-Encoding", "identity").header("Cache-Control", "no-cache").apply {
                headers["range"]?.let { header("Range", it) }
                headers["if-range"]?.let { header("If-Range", it) }
            }.build()
            val upstreamClient = if (request.url.isHttps) httpsClient else httpClient
            val call = upstreamClient.newCall(request)
            calls.add(call)
            var reusable = keepAlive
            try {
                call.execute().use { response ->
                    // Without a length the next request cannot be framed, so close instead.
                    if (response.header("Content-Length") == null) reusable = false
                    val head = StringBuilder("HTTP/1.1 ${response.code} ${response.message.ifBlank { "OK" }}\r\n")
                    head.append("Connection: ").append(if (reusable) "keep-alive" else "close").append("\r\n")
                    for (name in listOf("Content-Type", "Content-Length", "Content-Range", "Accept-Ranges", "ETag", "Last-Modified")) {
                        response.header(name)?.let { head.append("$name: $it\r\n") }
                    }
                    head.append("\r\n")
                    output.write(head.toString().toByteArray(Charsets.ISO_8859_1))
                    output.flush()
                    if (method == "GET") response.body?.byteStream()?.use { body ->
                        val buffer = ByteArray(64 * 1024)
                        while (!socket.isClosed) {
                            val count = body.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            // Only flush when upstream went quiet: a full buffer keeps streaming
                            // without a syscall per read, a short one must reach the player now.
                            if (count < buffer.size) output.flush()
                        }
                    }
                }
                output.flush()
            } finally {
                calls.remove(call)
            }
            if (!reusable) return
        }
    }

    private fun writeHeadOnly(output: java.io.OutputStream, status: String, keepAlive: Boolean) {
        val head = "HTTP/1.1 $status\r\nConnection: ${if (keepAlive) "keep-alive" else "close"}\r\nContent-Length: 0\r\n\r\n"
        output.write(head.toByteArray(Charsets.ISO_8859_1))
        output.flush()
    }

    @Synchronized
    override fun close() {
        source = null
        secret = null
        runCatching { server?.close() }
        server = null
        boundPort = PORT
        calls.forEach { it.cancel() }
        sockets.forEach { runCatching { it.close() } }
        executor?.shutdownNow()
        executor = null
    }

    companion object {
        const val PORT = 11473

        /** 144 bits from a secure generator: the secret is the only thing guarding the stream. */
        private const val SECRET_BYTES = 18
        private const val HEAD_TIMEOUT_MS = 5_000
        private const val IDLE_TIMEOUT_MS = 30_000
        private val HEAD_NANOS = TimeUnit.SECONDS.toNanos(5)
        private val IDLE_NANOS = TimeUnit.SECONDS.toNanos(30)
    }
}
