package com.axolet.tandem.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StremioLibraryTest {

    private val episodes = (1..9).map { "tt2934286:1:$it" }

    @Test
    fun decodesTheOfficialWatchedBitfieldVector() {
        // From stremio-watched-bitfield/src/lib.rs: episodes 1-5 watched, anchor 1:5.
        val watched = WatchedBitfield.decode("tt2934286:1:5:5:eJyTZwAAAEAAIA==", episodes)
        assertEquals(
            setOf(
                "tt2934286:1:1",
                "tt2934286:1:2",
                "tt2934286:1:3",
                "tt2934286:1:4",
                "tt2934286:1:5",
            ),
            watched,
        )
    }

    @Test
    fun encodedBitfieldRoundTripsAndAnchorsOnTheLastWatchedEpisode() {
        val marked = setOf("tt2934286:1:2", "tt2934286:1:4")
        val serialized = WatchedBitfield.encode(episodes, marked)!!
        assertTrue(serialized.startsWith("tt2934286:1:4:4:"))
        assertEquals(marked, WatchedBitfield.decode(serialized, episodes))
    }

    @Test
    fun decodeToleratesAMismatchedOrMissingAnchor() {
        assertEquals(emptySet<String>(), WatchedBitfield.decode("tt2934286:1:5:5:eJyTZwAAAEAAIA==", emptyList()))
        assertTrue(WatchedBitfield.decode("tt999:1:1:1:eJwTAAAAEQAR", episodes).isEmpty())
        assertTrue(WatchedBitfield.decode(null, episodes).isEmpty())
        assertNull(WatchedBitfield.encode(emptyList(), emptySet()))
    }

    @Test
    fun aRecordIsOnlyUnfoldedAsFarAsItCanBeRead() {
        // The anchor describes a single byte of flags. The payload behind it unfolds into
        // 64 MB of zeros, none of which the lookups can reach.
        val zeros = ByteArray(1024 * 1024)
        val compressed = java.io.ByteArrayOutputStream().also { sink ->
            java.util.zip.DeflaterOutputStream(sink, java.util.zip.Deflater(1)).use { stream ->
                repeat(64) { stream.write(zeros) }
            }
        }.toByteArray()
        val bomb = java.util.Base64.getEncoder().encodeToString(compressed)

        assertEquals(emptySet<String>(), WatchedBitfield.decode("tt2934286:1:5:5:$bomb", episodes))
        assertEquals(emptySet<String>(), WatchedBitfield.decode("tt2934286:1:5:2147483647:$bomb", episodes))
    }

    @Test
    fun watchedKeysFollowTheRoomKeyFormat() {
        assertEquals("tt123|S1E2", watchedKeyForVideoId("tt123", "tt123:1:2"))
        assertEquals("tt123|movie", watchedKeyForVideoId("tt123", "tt123"))
        assertEquals("tt123|movie", watchedKeyForVideoId("tt123", null))
    }

    @Test
    fun pullsTheLibraryItemShapeTheServerStores() {
        val item = AddonProtocol.json.decodeFromString(
            StremioLibraryItem.serializer(),
            """
            {
              "_id": "tt123",
              "name": "A Film",
              "type": "movie",
              "poster": "https://images.metahub.space/poster/medium/tt123/img",
              "removed": false,
              "temp": false,
              "_ctime": "2026-01-01T00:00:00Z",
              "_mtime": "2026-01-02T00:00:00Z",
              "state": {
                "lastWatched": "2026-01-02T00:00:00Z",
                "timeOffset": 600000,
                "duration": 5400000,
                "video_id": "tt123",
                "flaggedWatched": 0
              }
            }
            """.trimIndent(),
        )
        assertEquals("tt123", item.id)
        assertEquals(600_000, item.state.timeOffset)
        assertEquals("tt123", item.state.videoId)
        assertTrue(item.inLibrary)
    }

    @Test
    fun episodeResumePointsReopenTheRightEpisode() {
        val episode = episodeForVideoId("tt123", "tt123:2:5")!!
        assertEquals("tt123:2:5", episode.id)
        assertEquals(2, episode.season)
        assertEquals(5, episode.episode)
        assertNull(episodeForVideoId("tt123", "tt123"))
    }

    @Test
    fun parsesStremioTimestamps() {
        assertEquals(0L, parseInstantMillis("1970-01-01T00:00:00Z"))
        assertNull(parseInstantMillis("not a date"))
    }
}
