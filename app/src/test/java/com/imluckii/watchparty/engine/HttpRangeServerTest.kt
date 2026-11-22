package com.imluckii.watchparty.engine

import java.io.OutputStream
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpRangeServerTest {

    private val client = OkHttpClient()

    private fun startServer(): HttpRangeServer {
        val server = HttpRangeServer(0)
        server.start { request ->
            when (request.path) {
                "/video" -> serveBytes(request, 10)
                "/empty" -> HttpRangeServer.Response(
                    code = 200,
                    headers = mapOf("Content-Type" to "video/mp4"),
                    contentLength = 0,
                )
                else -> HttpRangeServer.Response(404)
            }
        }
        return server
    }

    private fun serveBytes(request: HttpRangeServer.Request, size: Long): HttpRangeServer.Response {
        val content = "0123456789"
        return when (val parsed = HttpRange.parse(request.header("Range"), size)) {
            is RangeRequest.Full -> HttpRangeServer.Response(
                code = 200,
                headers = mapOf("Content-Type" to "text/plain"),
                contentLength = size,
                body = { out: OutputStream -> out.write(content.toByteArray()) },
            )

            is RangeRequest.Partial -> HttpRangeServer.Response(
                code = 206,
                headers = mapOf(
                    "Content-Type" to "text/plain",
                    "Content-Range" to HttpRange.contentRange(parsed.range, size),
                ),
                contentLength = parsed.range.length,
                body = { out: OutputStream ->
                    out.write(
                        content.toByteArray(),
                        parsed.range.start.toInt(),
                        parsed.range.length.toInt(),
                    )
                },
            )

            is RangeRequest.Unsatisfiable, RangeRequest.Malformed -> HttpRangeServer.Response(
                code = 416,
                headers = mapOf(
                    "Content-Range" to HttpRange.unsatisfiedContentRange(size),
                    "Content-Type" to "text/plain",
                ),
            )
        }
    }

    @Test
    fun servesFullAndPartialResponses() {
        val server = startServer()
        try {
            val base = "http://127.0.0.1:${server.boundPort}/video"

            client.newCall(Request.Builder().url(base).build()).execute().use { response ->
                assertEquals(200, response.code)
                assertEquals("bytes", response.header("Accept-Ranges"))
                assertEquals(10L, response.body!!.contentLength())
                assertEquals("0123456789", response.body!!.string())
            }

            client.newCall(
                Request.Builder().url(base).header("Range", "bytes=2-5").build(),
            ).execute().use { response ->
                assertEquals(206, response.code)
                assertEquals("bytes 2-5/10", response.header("Content-Range"))
                assertEquals("2345", response.body!!.string())
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun headReportsLengthWithoutABody() {
        val server = startServer()
        try {
            val base = "http://127.0.0.1:${server.boundPort}/video"
            client.newCall(Request.Builder().url(base).head().build()).execute().use { response ->
                assertEquals(200, response.code)
                assertEquals(10L, response.header("Content-Length")!!.toLong())
                assertTrue(response.body!!.string().isEmpty())
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun rejectsUnsatisfiableRangesAndWrongMethods() {
        val server = startServer()
        try {
            val base = "http://127.0.0.1:${server.boundPort}/video"
            client.newCall(
                Request.Builder().url(base).header("Range", "bytes=20-30").build(),
            ).execute().use { response ->
                assertEquals(416, response.code)
                assertEquals("bytes */10", response.header("Content-Range"))
            }

            client.newCall(
                Request.Builder().url(base).post("".toRequestBody()).build(),
            ).execute().use { response ->
                assertEquals(405, response.code)
            }

            client.newCall(
                Request.Builder().url("http://127.0.0.1:${server.boundPort}/missing").build(),
            ).execute().use { response ->
                assertEquals(404, response.code)
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun servesEmptyFilesAndStopsCleanly() {
        val server = startServer()
        val port = server.boundPort
        assertTrue(port > 0)
        try {
            client.newCall(
                Request.Builder().url("http://127.0.0.1:$port/empty").build(),
            ).execute().use { response ->
                assertEquals(200, response.code)
                assertEquals(0L, response.header("Content-Length")!!.toLong())
            }
        } finally {
            server.stop()
        }
        assertTrue(server.boundPort < 0)
    }
}
