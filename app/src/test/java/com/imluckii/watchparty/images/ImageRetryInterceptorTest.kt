package com.imluckii.watchparty.images

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test

class ImageRetryInterceptorTest {
    @Test fun droppedConnectionRecoversOnOneRetry() = withServer { server ->
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        server.enqueue(MockResponse().setBody("poster bytes"))
        client().newBuilder().retryOnConnectionFailure(false).build()
            .newCall(Request.Builder().url(server.url("/poster").newBuilder().host("127.0.0.1").build()).build()).execute().use {
                assertEquals(200, it.code)
            }
        assertEquals(2, server.requestCount)
    }
    @Test fun temporaryCdnFailureRecoversOnOneRetry() = withServer { server ->
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setBody("poster bytes"))
        client().newCall(Request.Builder().url(server.url("/poster/medium/tt33764258/img")).build()).execute().use {
            assertEquals(200, it.code)
            assertEquals("poster bytes", it.body!!.string())
        }
        assertEquals(2, server.requestCount)
    }

    @Test fun repeatedFailureStopsAfterTwoAttempts() = withServer { server ->
        repeat(2) { server.enqueue(MockResponse().setResponseCode(502)) }
        client().newCall(Request.Builder().url(server.url("/poster")).build()).execute().use { assertEquals(502, it.code) }
        assertEquals(2, server.requestCount)
    }

    @Test fun missingArtworkAndLongRetryAfterDoNotRetry() = withServer { server ->
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "60"))
        repeat(2) { index ->
            client().newCall(Request.Builder().url(server.url("/poster")).build()).execute().use {
                assertEquals(if (index == 0) 404 else 429, it.code)
            }
        }
        assertEquals(2, server.requestCount)
    }

    private fun client() = OkHttpClient.Builder().addInterceptor(ImageRetryInterceptor()).build()
    private fun withServer(test: (MockWebServer) -> Unit) {
        val server = MockWebServer()
        server.start()
        try { test(server) } finally { server.shutdown() }
    }
}
