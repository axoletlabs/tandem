package com.imluckii.watchparty.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StremioProtocolTest {

    @Test
    fun parsesStatsWithTheKnownFieldAliases() {
        val stats = StremioProtocol.parseStats(
            """
            {
              "infoHash": "ABCDEF0123456789ABCDEF0123456789ABCDEF01",
              "name": "Sintel",
              "files": [
                {"name":"Sintel.mp4","path":"Sintel/Sintel.mp4","length":100,"offset":0},
                {"name":"poster.jpg","path":"Sintel/poster.jpg","length":10,"offset":100,"index":1}
              ],
              "guessedFileIdx": 1,
              "peers": 7,
              "downloadSpeed": 2048,
              "streamProgress": 0.25,
              "streamLen": 100,
              "streamName": "Sintel.mp4"
            }
            """.trimIndent(),
        )

        assertEquals("abcdef0123456789abcdef0123456789abcdef01", stats.infoHash)
        assertEquals("Sintel", stats.name)
        assertEquals(2, stats.files.size)
        assertEquals(1, stats.files[1].index)
        assertEquals(100L, stats.files[1].offset)
        assertEquals(1, stats.guessedFileIndex)
        assertEquals(7, stats.peers)
        assertEquals(2_048L, stats.downloadSpeed)
        assertEquals(0.25f, stats.streamProgress!!, 0.0001f)
        assertEquals(100L, stats.streamLength)
        assertNull(stats.error)
    }

    @Test
    fun acceptsObjectKeyedFilesAndPercentProgress() {
        val stats = StremioProtocol.parseStats(
            """
            {
              "files": {
                "0": {"name":"a.mkv","path":"a.mkv","size":50},
                "3": {"name":"b.mp4","path":"b.mp4","size":80}
              },
              "downloadProgress": 42
            }
            """.trimIndent(),
        )

        assertEquals(listOf(0, 3), stats.files.map { it.index })
        assertEquals(listOf(50L, 80L), stats.files.map { it.length })
        assertEquals(0.42f, stats.streamProgress!!, 0.0001f)
    }

    @Test
    fun surfacesServerErrorsFromStringsAndObjects() {
        assertEquals(
            "torrent failed",
            StremioProtocol.parseStats("""{"error":"torrent failed"}""").error,
        )
        assertEquals(
            "metadata timeout",
            StremioProtocol.parseStats("""{"error":{"message":"metadata timeout"}}""").error,
        )
    }

    @Test
    fun detectsSettingsAndRejectsJunk() {
        assertTrue(StremioProtocol.looksLikeSettings("""{"baseUrl":"http://127.0.0.1:11470"}"""))
        assertTrue(StremioProtocol.looksLikeSettings("""{"serverVersion":"4.20.0"}"""))
        assertFalse(StremioProtocol.looksLikeSettings("""{"unrelated":true}"""))
        assertFalse(StremioProtocol.looksLikeSettings("not json"))
        assertFalse(StremioProtocol.looksLikeStats("[]"))
        assertTrue(StremioProtocol.looksLikeStats("""{"infoHash":"x"}"""))
    }

    @Test(expected = EngineException::class)
    fun rejectsUnreadableStats() {
        StremioProtocol.parseStats("<html>nope</html>")
    }
}
