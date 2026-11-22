package com.imluckii.watchparty.util

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class LanStreamProxyTest {
    @Test fun forwardsSeekRangeAndOnlyExposesSelectedVideo() {
        val upstream = MockWebServer()
        upstream.start()
        val client = OkHttpClient()
        val proxy = LanStreamProxy(client)
        try {
            upstream.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 5-8/10").setHeader("Accept-Ranges", "bytes").setBody("5678"))
            proxy.setSource(upstream.url("/selected/video").toString())
            client.newCall(Request.Builder().url("http://127.0.0.1:${LanStreamProxy.PORT}/stream").header("Range", "bytes=5-8").build()).execute().use { response ->
                assertEquals(206, response.code)
                assertEquals("bytes 5-8/10", response.header("Content-Range"))
                assertEquals("5678", response.body!!.string())
            }
            val request = upstream.takeRequest()
            assertEquals("/selected/video", request.path)
            assertEquals("bytes=5-8", request.getHeader("Range"))
            client.newCall(Request.Builder().url("http://127.0.0.1:${LanStreamProxy.PORT}/settings").build()).execute().use { assertEquals(404, it.code) }
        } finally { proxy.close(); upstream.shutdown() }
    }
}
