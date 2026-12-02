package com.axolet.tandem.data

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class HttpTransportTest {
    @Test
    fun requestTimeoutAlsoAppliesWhileReadingTheBody() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("{}").setBodyDelay(2, TimeUnit.SECONDS))
            val transport = OkHttpTransport(OkHttpClient())

            try {
                runBlocking {
                    transport.execute("GET", server.url("/catalog/movie/top.json").toString(), timeoutMs = 500)
                }
                fail("Expected the request to time out while reading the body")
            } catch (expected: HttpTransportException) {
                assertTrue(expected.message.orEmpty().contains("timed out"))
            }
        }
    }
}
