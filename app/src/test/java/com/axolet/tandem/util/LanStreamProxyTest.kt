package com.axolet.tandem.util

import java.net.Socket
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class LanStreamProxyTest {
    @Test fun sharesTheSelectedVideoOnlyWithTheRoom() {
        val upstream = MockWebServer()
        upstream.start()
        val client = OkHttpClient()
        val proxy = LanStreamProxy(client)
        try {
            upstream.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 5-8/10").setHeader("Accept-Ranges", "bytes").setBody("5678"))
            val stream = upstream.url("/selected/video").toString()
            val shape = Regex("^http://192\\.168\\.1\\.20:(\\d{1,5})/([A-Za-z0-9_-]{22,30})/stream$")

            // Nothing listens until a room on this phone asks to share the stream.
            assertNull(proxy.sharedUrl("192.168.1.20"))
            proxy.setSource(stream)
            assertNull(proxy.sharedUrl("192.168.1.20"))
            assertEquals(0, upstream.requestCount)

            assertTrue(proxy.setSource(stream, listening = true))
            val shared = requireNotNull(proxy.sharedUrl("192.168.1.20"))
            val match = requireNotNull(shape.matchEntire(shared)) { shared }
            // The link is stable while the room lives and carries the same secret for any address.
            assertEquals(shared, proxy.sharedUrl("192.168.1.20"))
            val port = match.groupValues[1]

            client.newCall(Request.Builder().url(requireNotNull(proxy.sharedUrl("127.0.0.1"))).header("Range", "bytes=5-8").build()).execute().use { response ->
                assertEquals(206, response.code)
                assertEquals("bytes 5-8/10", response.header("Content-Range"))
                assertEquals("5678", response.body!!.string())
            }
            val request = upstream.takeRequest()
            assertEquals("/selected/video", request.path)
            assertEquals("bytes=5-8", request.getHeader("Range"))

            // Someone on the same Wi-Fi who did not join the room has no secret.
            for (path in listOf("/stream", "/not-the-secret/stream", "//stream")) {
                client.newCall(Request.Builder().url("http://127.0.0.1:$port$path").build()).execute().use { response ->
                    assertEquals("GET $path", 403, response.code)
                }
            }
            client.newCall(Request.Builder().url("http://127.0.0.1:$port/settings").build()).execute().use { assertEquals(404, it.code) }
            assertEquals("only the invited request reached the upstream", 1, upstream.requestCount)

            // Leaving the room takes the listener with it, and the next room gets a new secret.
            proxy.close()
            assertNull(proxy.sharedUrl("192.168.1.20"))
            assertTrue(runCatching { client.newCall(Request.Builder().url(shared.replace("192.168.1.20", "127.0.0.1")).build()).execute() }.isFailure)
            assertTrue(proxy.setSource(stream, listening = true))
            assertNotEquals(shared, proxy.sharedUrl("192.168.1.20"))
        } finally { proxy.close(); upstream.shutdown() }
    }

    @Test fun aRequestThatNeverFinishesLosesItsSlot() {
        val upstream = MockWebServer()
        upstream.start()
        val proxy = LanStreamProxy(OkHttpClient())
        try {
            assertTrue(proxy.setSource(upstream.url("/selected/video").toString(), listening = true))
            val port = requireNotNull(Regex(":(\\d+)/").find(requireNotNull(proxy.sharedUrl("127.0.0.1")))).groupValues[1]
            // One byte of a request line, then silence. The idle read timeout is half a minute,
            // so only the limit on a started request can end this within a few seconds.
            val began = System.nanoTime()
            Socket("127.0.0.1", port.toInt()).use { socket ->
                socket.soTimeout = 15_000
                socket.getOutputStream().write('G'.code)
                val first = socket.getInputStream().read()
                assertTrue("the stalled connection was closed, read $first", first < 0)
            }
            val waited = (System.nanoTime() - began) / 1_000_000
            assertTrue("took ${waited}ms", waited in 1..12_000)
        } finally { proxy.close(); upstream.shutdown() }
    }
}
