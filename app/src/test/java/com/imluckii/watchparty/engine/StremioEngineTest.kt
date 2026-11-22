package com.imluckii.watchparty.engine

import com.imluckii.watchparty.data.FakeHttpTransport
import com.imluckii.watchparty.data.HttpStatusException
import com.imluckii.watchparty.data.jsonResponse
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class StremioEngineTest {

    private val hash = "08ada5a7a6183aae1e09d831df6748d566095a10"
    private val base = "http://127.0.0.1:11470"
    private val settings = """{"baseUrl":"$base","serverVersion":"1.0"}"""

    private fun stats(files: String, extra: String = ""): String = """
        {
          "infoHash": "$hash",
          "name": "Sintel",
          "files": [$files],
          "guessedFileIdx": 1,
          "peers": 3,
          "downloadSpeed": 1024,
          "streamProgress": 0.5,
          "streamName": "Sintel.mp4"
          $extra
        }
    """.trimIndent()

    private fun transport(
        createBody: String,
        globalStats: String = "{}",
    ) = FakeHttpTransport { call ->
        when {
            call.url == "$base/settings" -> jsonResponse(settings)
            call.url == "$base/$hash/create" -> jsonResponse(createBody)
            call.url == "$base/$hash/stats.json" -> jsonResponse(globalStats)
            call.url == "$base/stats.json" -> jsonResponse("{}")
            call.url.endsWith("/stats.json") -> jsonResponse("{}")
            else -> throw IOException("unexpected request ${call.url}")
        }
    }

    @Test
    fun resolvesAMissingFileIndexToARealVideo() = runBlocking {
        val body = stats(
            """
            {"name":"sample.mkv","path":"Sintel/sample.mkv","length":5000,"offset":0},
            {"name":"Sintel.mp4","path":"Sintel/Sintel.mp4","length":1000,"offset":5000}
            """.trimIndent(),
        )
        val engine = StremioEngine(transport(body), base)
        try {
            assertTrue(engine.probe())

            val media = engine.prepare(EngineRequest(hash, fileIndex = 7))

            assertEquals(hash, media.infoHash)
            assertEquals(1, media.fileIndex)
            assertEquals("$base/$hash/1", media.url)
            assertEquals(EnginePhase.READY, engine.status.value.phase)
            assertEquals("Sintel.mp4", engine.status.value.message)
        } finally {
            engine.stop()
            engine.close()
        }
    }

    @Test
    fun honoursAnExplicitPlayableIndex() = runBlocking {
        val body = stats(
            """
            {"name":"sample.mkv","path":"Sintel/sample.mkv","length":5000,"offset":0},
            {"name":"Sintel.mp4","path":"Sintel/Sintel.mp4","length":1000,"offset":5000}
            """.trimIndent(),
        )
        val engine = StremioEngine(transport(body), base)
        try {
            val media = engine.prepare(EngineRequest(hash, fileIndex = 0))
            assertEquals(0, media.fileIndex)
        } finally {
            engine.stop()
            engine.close()
        }
    }

    @Test
    fun usesTheServerGuessWhenTheFileListIsMissing() = runBlocking {
        val body = """{"infoHash":"$hash","guessedFileIdx":2,"files":[],"peers":1}"""
        val fake = transport(body, globalStats = body)
        val engine = StremioEngine(
            fake,
            base,
            metadataWaitMs = 25,
            statsPollMs = 1,
        )
        try {
            val media = engine.prepare(EngineRequest(hash))
            assertEquals(2, media.fileIndex)
            assertEquals("$base/$hash/2", media.url)
        } finally {
            engine.stop()
            engine.close()
        }
    }

    @Test
    fun refusesToInventAnIndexWhenTheServerReportsNothing() = runBlocking {
        val fake = transport("{}", globalStats = "{}")
        val engine = StremioEngine(
            fake,
            base,
            metadataWaitMs = 25,
            statsPollMs = 1,
        )
        try {
            engine.prepare(EngineRequest(hash))
            fail("Expected EngineException")
        } catch (expected: EngineException) {
            assertTrue(expected.message!!.contains("which file"))
            assertEquals(EnginePhase.ERROR, engine.status.value.phase)
        } finally {
            engine.stop()
            engine.close()
        }
    }

    @Test
    fun neverFallsBackWhenTheStremioEngineIsMissing() = runBlocking {
        val fake = FakeHttpTransport { call ->
            if (call.url.endsWith("/settings")) throw HttpStatusException(404, "")
            throw IOException("offline")
        }
        val engine = StremioEngine(fake, base, metadataWaitMs = 25, statsPollMs = 1)
        try {
            assertFalse(engine.probe())

            engine.prepare(EngineRequest(hash))
            fail("Expected EngineException")
        } catch (expected: EngineException) {
            assertTrue(expected.message!!.contains("STREMIO"))
            assertEquals(EnginePhase.ERROR, engine.status.value.phase)
            assertTrue(fake.callsTo("/create").isEmpty())
        } finally {
            engine.stop()
            engine.close()
        }
    }
}
