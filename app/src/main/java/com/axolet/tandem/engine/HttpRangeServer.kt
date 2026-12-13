package com.axolet.tandem.engine

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.Collections
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicInteger

/**
 * A tiny HTTP/1.1 server for the standalone engine. It supports exactly what a media player
 * needs: GET/HEAD, one byte range, Content-Length and Content-Range. Every response closes the
 * connection, which keeps the implementation small and makes cancellation trivial.
 *
 * The handler is responsible for blocking until the requested bytes are verified; this server
 * simply hands it a socket. The socket set below is also how [stop] unblocks in-flight reads.
 */
internal class HttpRangeServer(private val requestedPort: Int = DEFAULT_PORT) {

    data class Request(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
    ) {
        fun header(name: String): String? = headers[name.lowercase()]
    }

    class Response(
        val code: Int,
        val headers: Map<String, String> = emptyMap(),
        val contentLength: Long = 0,
        val body: ((OutputStream) -> Unit)? = null,
    )

    fun interface Handler {
        fun handle(request: Request): Response
    }

    private val sockets: MutableSet<Socket> = Collections.synchronizedSet(HashSet<Socket>())
    private val limiter = Semaphore(MAX_CONNECTIONS)
    private val threadIds = AtomicInteger()

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var pool: ExecutorService? = null

    @Volatile
    private var acceptor: Thread? = null

    @Volatile
    private var running = false

    val boundPort: Int
        get() = serverSocket?.localPort ?: -1

    fun start(handler: Handler) {
        check(!running) { "The range server is already running" }
        val socket = bind()
        serverSocket = socket
        pool = Executors.newCachedThreadPool { task ->
            Thread(task, "wp-range-${threadIds.incrementAndGet()}").apply { isDaemon = true }
        }
        running = true
        acceptor = Thread({ acceptLoop(socket, handler) }, "wp-range-accept").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Bind the requested port, or any free one if it is taken. The player reaches this server on
     * 127.0.0.1 and learns the port from the media URL, so the number is an implementation
     * detail. On the phone a play died with "port 11472: EADDRINUSE" after an engine switch left
     * the previous socket listening; a film must not fail because of a port collision.
     *
     * The listener is loopback only. Only this app's own player ever needs it, and on the
     * wildcard address it handed the file being watched to anyone on the same Wi-Fi.
     */
    private fun bind(): ServerSocket {
        val socket = ServerSocket()
        try {
            socket.reuseAddress = true
            socket.bind(InetSocketAddress("127.0.0.1", requestedPort), BACKLOG)
            return socket
        } catch (e: IOException) {
            runCatching { socket.close() }
            if (requestedPort == 0) throw EngineException(LOCAL_PORT_MESSAGE + e.message, e)
            val fallback = ServerSocket()
            try {
                fallback.reuseAddress = true
                fallback.bind(InetSocketAddress("127.0.0.1", 0), BACKLOG)
            } catch (e2: IOException) {
                runCatching { fallback.close() }
                throw EngineException(LOCAL_PORT_MESSAGE + e.message, e)
            }
            android.util.Log.w(
                "TandemPlayback",
                "port $requestedPort busy (${e.message}), streaming on ${fallback.localPort}",
            )
            return fallback
        }
    }

    fun stop() {
        running = false
        runCatching { serverSocket?.close() }
        serverSocket = null
        synchronized(sockets) {
            sockets.forEach { closeQuietly(it) }
            sockets.clear()
        }
        pool?.shutdownNow()
        pool = null
        acceptor?.interrupt()
        acceptor = null
    }

    private fun acceptLoop(socket: ServerSocket, handler: Handler) {
        while (running) {
            val client = try {
                socket.accept()
            } catch (e: IOException) {
                break
            }
            if (!client.inetAddress.isLoopbackAddress) {
                closeQuietly(client)
                continue
            }
            if (!limiter.tryAcquire()) {
                runCatching {
                    client.getOutputStream().use { out ->
                        val text = "Too many connections".toByteArray()
                        out.write(
                            (
                                "HTTP/1.1 503 Service Unavailable\r\n" +
                                    "Content-Length: ${text.size}\r\n" +
                                    "Connection: close\r\n\r\n"
                                ).toByteArray(),
                        )
                        out.write(text)
                        out.flush()
                    }
                }
                closeQuietly(client)
                continue
            }
            sockets.add(client)
            val executor = pool
            if (executor == null) {
                limiter.release()
                sockets.remove(client)
                closeQuietly(client)
                continue
            }
            try {
                executor.execute {
                    try {
                        serve(client, handler)
                    } catch (e: Exception) {
                        // Client went away, or the handler failed for this one request. Either
                        // way the socket closes below; a throw out of here would kill the process.
                    } finally {
                        sockets.remove(client)
                        limiter.release()
                        closeQuietly(client)
                    }
                }
            } catch (e: Exception) {
                sockets.remove(client)
                limiter.release()
                closeQuietly(client)
            }
        }
    }

    private fun serve(client: Socket, handler: Handler) {
        client.soTimeout = REQUEST_TIMEOUT_MS
        client.tcpNoDelay = true
        val input = BufferedInputStream(client.getInputStream())
        val output = BufferedOutputStream(client.getOutputStream())

        val requestLine = readLine(input, MAX_LINE) ?: return
        val parts = requestLine.split(' ').filter { it.isNotEmpty() }
        if (parts.size < 2) {
            write(output, Response(400), headOnly = false)
            return
        }
        val method = parts[0].uppercase()
        if (method != "GET" && method != "HEAD") {
            write(output, Response(405, mapOf("Content-Type" to "text/plain")), headOnly = false)
            return
        }

        val headers = HashMap<String, String>()
        while (true) {
            val line = readLine(input, MAX_LINE) ?: break
            if (line.isEmpty()) break
            if (headers.size >= MAX_HEADERS) break
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            headers[line.substring(0, colon).trim().lowercase()] =
                line.substring(colon + 1).trim()
        }

        val path = try {
            requestPath(parts[1])
        } catch (e: Exception) {
            write(output, Response(400), headOnly = method == "HEAD")
            return
        }

        val response = try {
            handler.handle(Request(method, path, headers))
        } catch (e: Exception) {
            Response(500, mapOf("Content-Type" to "text/plain"))
        }
        write(output, response, headOnly = method == "HEAD")
    }

    private fun write(output: OutputStream, response: Response, headOnly: Boolean) {
        val reason = REASONS[response.code] ?: "Unknown"
        val builder = StringBuilder()
            .append("HTTP/1.1 ").append(response.code).append(' ').append(reason).append("\r\n")
        builder.append("Server: Tandem\r\n")
        builder.append("Accept-Ranges: bytes\r\n")
        builder.append("Connection: close\r\n")
        builder.append("Cache-Control: no-store\r\n")
        for ((name, value) in response.headers) {
            val safeName = name.replace("\r", "").replace("\n", "")
            val safeValue = value.replace("\r", "").replace("\n", "")
            if (safeName.equals("Content-Length", ignoreCase = true)) continue
            if (safeName.equals("Connection", ignoreCase = true)) continue
            builder.append(safeName).append(": ").append(safeValue).append("\r\n")
        }
        builder.append("Content-Length: ").append(response.contentLength).append("\r\n")
        builder.append("\r\n")
        output.write(builder.toString().toByteArray())
        if (!headOnly && response.body != null && response.contentLength > 0) {
            response.body.invoke(output)
        }
        output.flush()
    }

    private fun requestPath(target: String): String {
        var raw = target
        if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) {
            raw = java.net.URI(raw).rawPath.orEmpty()
        }
        raw = raw.substringBefore('?').substringBefore('#')
        if (raw.isEmpty()) raw = "/"
        if (!raw.startsWith('/')) throw IllegalArgumentException("Not an origin path")
        val decoded = URLDecoder.decode(raw, "UTF-8")
        if (decoded.indexOf('\u0000') >= 0) throw IllegalArgumentException("Bad path")
        return decoded
    }

    private fun readLine(input: InputStream, max: Int): String? {
        val buffer = ByteArrayOutputStream(128)
        var readAny = false
        while (true) {
            val value = input.read()
            if (value < 0) {
                return if (readAny) buffer.toString("UTF-8") else null
            }
            readAny = true
            if (value == '\n'.code) {
                val bytes = buffer.toByteArray()
                val length = if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) {
                    bytes.size - 1
                } else {
                    bytes.size
                }
                return String(bytes, 0, length, Charsets.UTF_8)
            }
            if (buffer.size() >= max) throw IOException("Header line too long")
            buffer.write(value)
        }
    }

    private fun closeQuietly(socket: Socket) {
        runCatching { socket.close() }
    }

    companion object {
        private const val LOCAL_PORT_MESSAGE = "Can't open the local streaming port: "

        const val DEFAULT_PORT = 11472
        private const val BACKLOG = 32
        private const val MAX_CONNECTIONS = 32
        private const val MAX_LINE = 8 * 1024
        private const val MAX_HEADERS = 64
        private const val REQUEST_TIMEOUT_MS = 15_000

        private val REASONS = mapOf(
            200 to "OK",
            206 to "Partial Content",
            400 to "Bad Request",
            403 to "Forbidden",
            404 to "Not Found",
            405 to "Method Not Allowed",
            416 to "Range Not Satisfiable",
            500 to "Internal Server Error",
            503 to "Service Unavailable",
        )
    }
}
