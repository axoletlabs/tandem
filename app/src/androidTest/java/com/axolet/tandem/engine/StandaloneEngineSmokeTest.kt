package com.axolet.tandem.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A real-network smoke test for the bundled engine.
 *
 * The default source is Night of the Living Dead (1968), a public-domain film with a live swarm.
 * It exercises the complete path: magnet metadata, missing-file-index resolution, verified-piece
 * waiting and a second byte range (a seek). Run it on the emulator with network access:
 *
 *   ./gradlew connectedDebugAndroidTest \
 *     -Pandroid.testInstrumentationRunnerArguments.class=com.axolet.tandem.engine.StandaloneEngineSmokeTest
 *
 * A different public-domain torrent can be supplied without editing code:
 *
 *   -Pandroid.testInstrumentationRunnerArguments.torrentMagnet='magnet:?xt=urn:btih:...'
 */
@RunWith(AndroidJUnit4::class)
class StandaloneEngineSmokeTest {

    private val filmHash = "50b7dafb7137cbecf045f78e8efbe4ac1a90d139"

    private val filmTrackers = listOf(
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.stealth.si:80/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "udp://tracker.openbittorrent.com:6969/announce",
    )

    private data class RangeResult(
        val code: Int,
        val contentRange: String?,
        val bytes: Int,
    )

    @Test
    fun resolvesARealVideoAndServesRangesAfterASeek() = runBlocking {
        val magnet = InstrumentationRegistry.getArguments().getString("torrentMagnet")
        val hash = magnet?.let(::infoHashOf) ?: filmHash

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val cache = Files.createTempDirectory(context.cacheDir.toPath(), "torrent-smoke-").toFile()
        val engine = StandaloneEngine(cache, port = 0)
        try {
            assertTrue(
                "Engine probe failed: ${engine.status.value.message}",
                engine.probe(),
            )

            val media = withTimeout(180_000) {
                engine.prepare(
                    EngineRequest(
                        infoHash = hash,
                        fileIndex = null,
                        fileName = null,
                        trackers = filmTrackers,
                    ),
                )
            }

            assertTrue("A missing index must resolve to a real file", media.fileIndex >= 0)
            assertTrue(media.url.startsWith("http://"))
            assertTrue(media.url.endsWith("/$hash/${media.fileIndex}"))

            val size = contentLength(media.url)
            assertTrue("The selected file is empty", size > 0)

            val firstEnd = minOf(65_535L, size - 1)
            val first = readRange(media.url, 0, firstEnd)
            assertEquals(206, first.code)
            assertEquals("bytes 0-$firstEnd/$size", first.contentRange)
            assertEquals((firstEnd + 1).toInt(), first.bytes)

            // A seek to the middle forces a new priority window rather than sequential playback.
            val seekStart = (size / 2).coerceAtLeast(1)
            val seekEnd = minOf(seekStart + 65_535, size - 1)
            val second = readRange(media.url, seekStart, seekEnd)
            assertEquals(206, second.code)
            assertEquals("bytes $seekStart-$seekEnd/$size", second.contentRange)
            assertEquals((seekEnd - seekStart + 1).toInt(), second.bytes)

            assertEquals(EnginePhase.READY, engine.status.value.phase)
            val storage = TorrentStorage(cache)
            assertTrue(storage.usage().active > 0L)
            engine.stop()
            assertEquals(0L, storage.usage().active)
        } finally {
            engine.stop()
            engine.close()
            cache.deleteRecursively()
        }
    }

    private fun infoHashOf(magnet: String): String {
        val match = Regex("urn:btih:([a-zA-Z0-9]+)").find(magnet)
        val value = match?.groupValues?.get(1)
            ?: throw IllegalArgumentException("The magnet has no btih info hash")
        return if (value.length == 40) value.lowercase() else hexOfBase32(value)
    }

    private fun hexOfBase32(value: String): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        var buffer = 0
        var bits = 0
        val out = StringBuilder()
        for (character in value.uppercase()) {
            val index = alphabet.indexOf(character)
            require(index >= 0) { "Bad base32 info hash" }
            buffer = (buffer shl 5) or index
            bits += 5
            if (bits >= 8) {
                bits -= 8
                out.append("%02x".format((buffer ushr bits) and 0xff))
            }
        }
        return out.toString()
    }

    private fun contentLength(url: String): Long {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "HEAD"
            connection.connectTimeout = 30_000
            connection.readTimeout = 30_000
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("HEAD $url returned $code")
            return connection.contentLengthLong
        } finally {
            connection.disconnect()
        }
    }

    private fun readRange(url: String, start: Long, endInclusive: Long): RangeResult {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "GET"
            connection.setRequestProperty("Range", "bytes=$start-$endInclusive")
            connection.connectTimeout = 30_000
            connection.readTimeout = 120_000
            val code = connection.responseCode
            val contentRange = connection.getHeaderField("Content-Range")
            var total = 0
            connection.inputStream.use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                }
            }
            return RangeResult(code, contentRange, total)
        } finally {
            connection.disconnect()
        }
    }
}
