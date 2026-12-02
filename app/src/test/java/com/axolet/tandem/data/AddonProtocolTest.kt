package com.axolet.tandem.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AddonProtocolTest {
    @Test fun liveCinemetaPosterShapeKeepsHttpsAndFullImdbId() {
        val item = AddonProtocol.parseCatalog(
            """{"metas":[{"id":"tt33764258","name":"The Odyssey","type":"movie","poster":"https://images.metahub.space/poster/small/tt33764258/img"}]}""",
            "movie",
        ).single()
        assertEquals("tt33764258", item.id)
        assertEquals("https://images.metahub.space/poster/small/tt33764258/img", item.poster)
    }

    @Test
    fun parsesManifestResourcesCatalogsAndPrefixes() {
        val manifest = AddonProtocol.parseManifest(
            "https://addon.example/",
            """
            {
              "id": "org.example.addon",
              "name": "Example",
              "version": "1.2.3",
              "types": ["movie", "series"],
              "idPrefixes": ["tt"],
              "resources": [
                "catalog",
                {"name": "meta", "types": ["movie"], "idPrefixes": ["tt"]},
                {"name": "stream", "types": ["movie", "series"]}
              ],
              "catalogs": [
                {
                  "type": "movie",
                  "id": "top",
                  "name": "Popular",
                  "extra": [
                    {"name": "search"},
                    {"name": "skip", "isRequired": true}
                  ]
                },
                {
                  "type": "movie",
                  "id": "year",
                  "name": "New",
                  "extra": [
                    {"name": "genre", "isRequired": true, "options": ["2026", "2025"]},
                    {"name": "skip"}
                  ]
                }
              ]
            }
            """.trimIndent(),
        )

        assertEquals("org.example.addon", manifest.id)
        assertEquals("https://addon.example", manifest.baseUrl)
        assertTrue(manifest.supports("catalog", "movie"))
        assertTrue(manifest.supports("stream", "series", "tt123"))
        assertTrue(manifest.supports("meta", "movie", "tt123"))
        assertFalse(manifest.supports("meta", "series", "tt123"))
        assertFalse(manifest.supports("stream", "movie", "kitsu:1"))

        val catalog = manifest.catalog("movie", "top")!!
        assertEquals("Popular", catalog.name)
        assertTrue(catalog.supportsSearch)
        assertTrue(catalog.requiresExtras)
        assertEquals(setOf("search", "skip"), catalog.extraSupported)
        assertEquals(setOf("skip"), catalog.extraRequired)

        val year = manifest.catalog("movie", "year")!!
        assertEquals(setOf("genre", "skip"), year.extraSupported)
        assertEquals(setOf("genre"), year.extraRequired)
        assertEquals(listOf("2026", "2025"), year.extraOptions["genre"])
    }

    @Test
    fun buildsCatalogUrlsWithEncodedSearchAndExtras() {
        val catalog = AddonCatalog(
            type = "movie",
            id = "top",
            name = "Popular",
            extraSupported = setOf("search", "skip"),
        )
        val url = AddonProtocol.catalogUrl(
            "https://addon.example/",
            catalog,
            linkedMapOf("search" to "spider man & friends", "skip" to "20"),
        )
        assertEquals(
            "https://addon.example/catalog/movie/top/search=spider%20man%20%26%20friends&skip=20.json",
            url,
        )
        assertEquals(
            "https://addon.example/catalog/movie/top.json",
            AddonProtocol.catalogUrl("https://addon.example", catalog),
        )
        assertEquals(
            "https://addon.example/meta/movie/tt0133093.json",
            AddonProtocol.metaUrl("https://addon.example/", "movie", "tt0133093"),
        )
        assertEquals(
            "https://addon.example/stream/series/tt123:1:2.json",
            AddonProtocol.streamUrl("https://addon.example", "series", "tt123:1:2"),
        )
    }

    @Test
    fun parsesCatalogIntoMediaItemsWithMediumPosters() {
        val items = AddonProtocol.parseCatalog(
            """
            {
              "metas": [
                {
                  "id": "tt0133093",
                  "type": "movie",
                  "name": "The Matrix",
                  "poster": "https://images.example/poster/small/abc.jpg",
                  "background": "https://images.example/background/small/def.jpg",
                  "releaseInfo": "1999",
                  "imdbRating": "8.7",
                  "runtime": "136 min",
                  "genres": ["Action", "Sci-Fi"],
                  "description": "A hacker learns the truth."
                },
                {
                  "id": "tt0133093",
                  "type": "movie",
                  "name": "The Matrix duplicate",
                  "poster": "https://images.example/poster/small/abc.jpg"
                },
                {
                  "id": "tt0903747",
                  "type": "series",
                  "name": "Breaking Bad"
                }
              ]
            }
            """.trimIndent(),
            fallbackType = "movie",
        )

        assertEquals(2, items.size)
        val matrix = items.first()
        assertEquals("tt0133093", matrix.id)
        assertEquals("movie", matrix.type)
        assertEquals("https://images.example/poster/small/abc.jpg", matrix.poster)
        assertEquals("https://images.example/background/small/def.jpg", matrix.background)
        assertEquals("8.7", matrix.imdbRating)
        assertEquals(listOf("Action", "Sci-Fi"), matrix.genres)
        assertEquals("series", items[1].type)
    }

    @Test
    fun parsesMetaAndSortsRealEpisodes() {
        val item = AddonProtocol.parseMeta(
            """
            {
              "meta": {
                "id": "tt0903747",
                "type": "series",
                "name": "Breaking Bad",
                "poster": "https://images.example/poster/medium/bb.jpg",
                  "logo": "https://images.example/logo/medium/bb.png",
                "cast": ["Bryan Cranston", "Aaron Paul"],
                "director": ["Vince Gilligan"],
                "videos": [
                  {"id": "tt0903747:2:1", "season": 2, "number": 1, "name": "Seven Thirty-Seven", "released": "2009-03-08"},
                  {"id": "tt0903747:0:1", "season": 0, "number": 1, "name": "Special"},
                  {"id": "tt0903747:1:2", "season": 1, "number": 2, "name": "Cat's in the Bag...", "overview": "Walt and Jesse clean up."},
                  {"id": "tt0903747:1:1", "season": 1, "episode": 1}
                ]
              }
            }
            """.trimIndent(),
            "series",
        )!!

        assertEquals("https://images.example/poster/medium/bb.jpg", item.poster)
        assertEquals("https://images.example/logo/medium/bb.png", item.logo)
        assertEquals(listOf("Bryan Cranston", "Aaron Paul"), item.cast)
        assertEquals(listOf("Vince Gilligan"), item.director)
        assertEquals(3, item.videos.size)
        assertEquals(listOf(1, 1, 2), item.videos.map { it.season })
        assertEquals(listOf(1, 2, 1), item.videos.map { it.episode })
        assertEquals("tt0903747:1:1", item.videos[0].id)
        assertEquals("Episode 1", item.videos[0].title)
        assertEquals("tt0903747:1:2", item.videos[1].id)
        assertEquals("Walt and Jesse clean up.", item.videos[1].overview)
    }

    @Test
    fun keepsDistinctTrailerIdsInPlaybackOrder() {
        val item = AddonProtocol.parseMeta(
            """
            {
              "meta": {
                "id": "tt1375666",
                "name": "Inception",
                "trailers": [
                  {"source": "yt:cdx31ak4KbQ", "type": "Trailer"},
                  {"source": "x1234567890", "type": "Clip"},
                  {"source": "not-a-youtube-id"},
                  {"source": "JE9z-gy4De4", "type": "Trailer"}
                ],
                "trailerStreams": [
                  {"ytId": "cdx31ak4KbQ"},
                  {"ytId": "Jvurpf91omw"}
                ]
              }
            }
            """.trimIndent(),
            "movie",
        )!!

        assertEquals("cdx31ak4KbQ", item.trailer)
        assertEquals(listOf("JE9z-gy4De4", "Jvurpf91omw"), item.alternateTrailers)
    }

    @Test
    fun parsesStreamsValidatesHashesAndDeduplicates() {
        val streams = AddonProtocol.parseStreams(
            """
            {
              "streams": [
                {
                  "name": "Torrentio\n1080p",
                  "title": "Movie 1080p\nSeeds 20",
                  "infoHash": "ABCDEF0123456789ABCDEF0123456789ABCDEF01",
                  "fileIdx": 2,
                  "sources": ["tracker:udp://tracker.example:1337/announce"],
                  "behaviorHints": {"filename": "Movie.1080p.mkv"}
                },
                {
                  "name": "Duplicate",
                  "infoHash": "abcdef0123456789abcdef0123456789abcdef01",
                  "fileIdx": 2
                },
                {
                  "name": "External",
                  "url": "https://video.example/watch/1",
                  "description": "Direct link"
                },
                {
                  "name": "Bad hash",
                  "infoHash": "not-a-hash"
                },
                {
                  "name": "-1 means guess",
                  "infoHash": "1111111111111111111111111111111111111111",
                  "fileIdx": -1
                }
              ]
            }
            """.trimIndent(),
        )

        assertEquals(3, streams.size)
        val first = streams[0]
        assertEquals("Torrentio\n1080p", first.name)
        assertEquals("abcdef0123456789abcdef0123456789abcdef01", first.infoHash)
        assertEquals(2, first.fileIdx)
        assertEquals(listOf("tracker:udp://tracker.example:1337/announce"), first.sources)
        assertEquals("Movie.1080p.mkv", first.behaviorHints?.get("filename")?.toString()?.trim('"'))
        assertEquals("https://video.example/watch/1", streams[1].url)
        assertEquals("Direct link", streams[1].description)
        assertNull(streams[2].fileIdx)
        assertNull(streams[2].url)
    }

    @Test
    fun rejectsUnreadablePayloads() {
        try {
            AddonProtocol.parseCatalog("not json", "movie")
            fail("Expected AddonException")
        } catch (expected: AddonException) {
            assertTrue(expected.message!!.isNotBlank())
        }
    }

    @Test
    fun decodesEntitiesInCinemetaDisplayText() {
        val movie = AddonProtocol.parseMeta("""{"meta":{"id":"tt0063350","name":"A &amp; B","description":"&quot;Hello&quot; &#x1F3AC;","cast":["Judith O&apos;Dea","Fran&#231;ois"]}}""", "movie")!!
        assertEquals("A & B", movie.name)
        assertEquals("\"Hello\" 🎬", movie.description)
        assertEquals(listOf("Judith O'Dea", "François"), movie.cast)
    }
}
