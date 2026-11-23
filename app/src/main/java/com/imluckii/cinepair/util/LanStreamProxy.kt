package com.imluckii.cinepair.util

import java.io.BufferedInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ExecutorService
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request

/** Exposes only the selected video on LAN, even when Stremio binds its engine to loopback. */
class LanStreamProxy(client: OkHttpClient) : AutoCloseable {
    private val client = client.newBuilder().cache(null).readTimeout(60, TimeUnit.SECONDS).build()
    @Volatile private var source: String? = null
    @Volatile private var server: ServerSocket? = null
    @Volatile private var boundPort = PORT
    private var executor: ExecutorService? = null
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val calls = ConcurrentHashMap.newKeySet<Call>()
    private val slots = Semaphore(20)

    /** The port guests should use; it may differ from [PORT] if that one was taken. */
    val port: Int get() = boundPort

    /**
     * A busy 11473 must not fail the film. Bind the fixed port when possible, otherwise any
     * free port, and let the room frame carry whichever port was actually bound.
     */
    @Synchronized
    fun setSource(url: String): Boolean {
        source = url
        if (server != null) return true
        val listener = bindListener() ?: return false
        boundPort = listener.localPort
        val workers = Executors.newCachedThreadPool { runnable -> Thread(runnable, "watchparty-video-proxy").apply { isDaemon = true } }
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

    private fun serve(socket: Socket) {
        socket.soTimeout = 30_000
        socket.tcpNoDelay = true
        val input = BufferedInputStream(socket.getInputStream())
        // 256 KB of buffer: a flush per upstream read was two syscalls per 64 KB and defeated
        // the buffering entirely. Media3 reuses this socket for the next range request.
        val output = java.io.BufferedOutputStream(socket.getOutputStream(), 256 * 1024)
        var headerBytes = 0

        fun readLine(): String? {
            val line = StringBuilder()
            while (true) {
                val value = input.read()
                if (value < 0) return null
                if (++headerBytes > 64 * 1024) throw IOException("Header too large")
                if (value == 10) return line.toString().trimEnd('\r')
                line.append(value.toChar())
            }
        }

        while (!socket.isClosed) {
            headerBytes = 0
            val requestLine = readLine() ?: return
            if (requestLine.isEmpty()) continue
            val parts = requestLine.split(' ')
            val method = parts.getOrNull(0)
            val path = parts.getOrNull(1)
            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readLine() ?: return
                if (line.isEmpty()) break
                val separator = line.indexOf(':')
                if (separator > 0) headers[line.substring(0, separator).lowercase()] = line.substring(separator + 1).trim()
            }
            val keepAlive = !headers["connection"].orEmpty().contains("close", ignoreCase = true)
            if (method !in listOf("GET", "HEAD") || path != "/stream") {
                writeHeadOnly(output, "404 Not Found", keepAlive)
                if (!keepAlive) return
                continue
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
            val call = client.newCall(request)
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
        runCatching { server?.close() }
        server = null
        boundPort = PORT
        calls.forEach { it.cancel() }
        sockets.forEach { runCatching { it.close() } }
        executor?.shutdownNow()
        executor = null
    }

    companion object { const val PORT = 11473 }
}
