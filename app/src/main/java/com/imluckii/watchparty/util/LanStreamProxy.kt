package com.imluckii.watchparty.util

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
    private var executor: ExecutorService? = null
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val calls = ConcurrentHashMap.newKeySet<Call>()
    private val slots = Semaphore(20)

    @Synchronized
    fun setSource(url: String) {
        source = url
        if (server != null) return
        val listener = ServerSocket().apply { reuseAddress = true; bind(java.net.InetSocketAddress(InetAddress.getByName("0.0.0.0"), PORT)) }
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
    }

    private fun serve(socket: Socket) {
        socket.soTimeout = 10_000
        val input = BufferedInputStream(socket.getInputStream())
        val output = socket.getOutputStream().buffered()
        var headerBytes = 0
        fun readLine(): String {
            val line = StringBuilder()
            while (true) {
                val value = input.read()
                if (value < 0) throw IOException("Connection closed")
                if (++headerBytes > 16 * 1024) throw IOException("Header too large")
                if (value == 10) return line.toString().trimEnd('\r')
                line.append(value.toChar())
            }
        }
        val requestLine = readLine().split(' ')
        val method = requestLine.getOrNull(0)
        val path = requestLine.getOrNull(1)
        if (method !in listOf("GET", "HEAD") || path != "/stream") {
            output.write("HTTP/1.1 404 Not Found\r\nConnection: close\r\nContent-Length: 0\r\n\r\n".toByteArray()); output.flush(); return
        }
        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = readLine()
            if (line.isEmpty()) break
            val separator = line.indexOf(':')
            if (separator > 0) headers[line.substring(0, separator).lowercase()] = line.substring(separator + 1).trim()
        }
        val url = source ?: throw IOException("No video selected")
        val request = Request.Builder().url(url).method(method!!, null).header("Accept-Encoding", "identity").header("Cache-Control", "no-cache").apply {
            headers["range"]?.let { header("Range", it) }
            headers["if-range"]?.let { header("If-Range", it) }
        }.build()
        val call = client.newCall(request)
        calls.add(call)
        try {
            call.execute().use { response ->
                val head = StringBuilder("HTTP/1.1 ${response.code} ${response.message.ifBlank { "OK" }}\r\nConnection: close\r\n")
                for (name in listOf("Content-Type", "Content-Length", "Content-Range", "Accept-Ranges", "ETag", "Last-Modified")) response.header(name)?.let { head.append("$name: $it\r\n") }
                head.append("\r\n")
                output.write(head.toString().toByteArray(Charsets.ISO_8859_1))
                output.flush()
                if (method == "GET") response.body?.byteStream()?.use { body ->
                    val buffer = ByteArray(64 * 1024)
                    while (!socket.isClosed) {
                        val count = body.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        output.flush()
                    }
                }
            }
        } finally { calls.remove(call) }
    }

    @Synchronized
    override fun close() {
        source = null
        runCatching { server?.close() }
        server = null
        calls.forEach { it.cancel() }
        sockets.forEach { runCatching { it.close() } }
        executor?.shutdownNow()
        executor = null
    }

    companion object { const val PORT = 11473 }
}
