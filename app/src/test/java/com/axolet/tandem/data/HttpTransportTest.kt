package com.axolet.tandem.data

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class HttpTransportTest {
    @Test
    fun aBodyOverTheCeilingIsRefusedAndOneUnderItArrivesWhole() {
        MockWebServer().use { server ->
            val transport = OkHttpTransport(OkHttpClient(), maxBodyBytes = 1_000)
            server.enqueue(MockResponse().setBody("x".repeat(1_000)))
            assertEquals(1_000, runBlocking { transport.execute("GET", server.url("/a.json").toString()) }.body.length)

            server.enqueue(MockResponse().setBody("x".repeat(1_001)))
            try {
                runBlocking { transport.execute("GET", server.url("/b.json").toString()) }
                fail("Expected the oversized body to be refused")
            } catch (expected: HttpTransportException) {
                assertTrue(expected.message.orEmpty().contains("too large"))
            }
        }
    }

    @Test
    fun onlyASecureRequestAnsweredOverPlainHttpIsADowngrade() {
        val secure = "https://addon.example/manifest.json".toHttpUrl()
        assertTrue(isDowngrade(secure, "http://addon.example/manifest.json".toHttpUrl()))
        assertFalse(isDowngrade(secure, "https://cdn.example/manifest.json".toHttpUrl()))
        // An addon on a home server was never encrypted; an upgrade is never a downgrade.
        val plain = "http://192.168.1.5:7000/manifest.json".toHttpUrl()
        assertFalse(isDowngrade(plain, "http://192.168.1.5:7000/manifest.json".toHttpUrl()))
        assertFalse(isDowngrade(plain, "https://addon.example/manifest.json".toHttpUrl()))
    }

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
