package com.imluckii.watchparty.data

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AddonRepositoryTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val start = 1_767_225_600_000L // 2026-01-01T00:00:00Z

    private val cinemetaManifest = """
        {
          "id": "com.linvo.cinemeta",
          "name": "Cinemeta",
          "types": ["movie", "series"],
          "resources": ["catalog", "meta"],
          "catalogs": [
            {
              "type": "movie", "id": "top", "name": "Popular",
              "extra": [{"name": "genre"}, {"name": "search"}, {"name": "skip"}]
            },
            {
              "type": "series", "id": "top", "name": "Popular",
              "extra": [{"name": "genre"}, {"name": "search"}, {"name": "skip"}]
            },
            {"type": "movie", "id": "imdbRating", "name": "Featured", "extra": [{"name": "skip"}]},
            {"type": "series", "id": "imdbRating", "name": "Featured", "extra": [{"name": "skip"}]},
            {
              "type": "movie", "id": "year", "name": "New",
              "extra": [{"name": "genre", "isRequired": true, "options": ["2026", "2025"]}, {"name": "skip"}]
            },
            {
              "type": "series", "id": "year", "name": "New",
              "extra": [{"name": "genre", "isRequired": true, "options": ["2026", "2025"]}, {"name": "skip"}]
            }
          ]
        }
    """.trimIndent()

    private val torrentioManifest = """
        {
          "id": "com.stremio.torrentio.addon",
          "name": "Torrentio",
          "types": ["movie", "series"],
          "idPrefixes": ["tt"],
          "resources": [
            {"name": "stream", "types": ["movie", "series"], "idPrefixes": ["tt"]}
          ]
        }
    """.trimIndent()

    private fun catalogResponse(type: String): String {
        val id = if (type == "series") "tt0903747" else "tt0133093"
        return """
            {"metas":[{"id":"$id","type":"$type","name":"A $type title",
            "poster":"https://images.example/poster/small/x.jpg","releaseInfo":"2026"}]}
        """.trimIndent()
    }

    private fun catalogType(url: String): String =
        if (url.contains("/catalog/series/")) "series" else "movie"

    @Test
    fun homeUsesCinemetaOnlyAndSendsTheRequiredYear() {
        val transport = FakeHttpTransport { call ->
            when {
                call.url.startsWith("https://v3-cinemeta.strem.io/manifest.json") ->
                    jsonResponse(cinemetaManifest)

                call.url.contains("/catalog/") ->
                    jsonResponse(catalogResponse(catalogType(call.url)))

                else -> throw IOException("unexpected request ${call.url}")
            }
        }
        val repository = AddonRepository(temp.root, transport, clock = { start })

        val rails = kotlinx.coroutines.runBlocking { repository.home() }

        assertEquals(6, rails.size)
        assertEquals(
            listOf(
                "popular-movies",
                "popular-series",
                "top-rated-movies",
                "top-rated-series",
                "new-movies",
                "new-series",
            ),
            rails.map { it.key },
        )
        assertTrue(rails.all { it.items.size == 1 && it.error == null })

        val urls = transport.urls()
        assertTrue(transport.callsTo("/catalog/movie/year/genre=2026.json").isNotEmpty())
        assertTrue(transport.callsTo("/catalog/series/year/genre=2026.json").isNotEmpty())
        assertFalse("home must not wait for Torrentio", urls.any { it.contains("torrentio") })
    }

    @Test
    fun streamsLoadOnlyTheStreamAddon() {
        val transport = FakeHttpTransport { call ->
            when {
                call.url.startsWith("https://torrentio.strem.fun/manifest.json") ->
                    jsonResponse(torrentioManifest)

                call.url.endsWith("/stream/movie/tt0133093.json") -> jsonResponse(
                    """
                    {"streams":[
                      {"name":"Torrentio 1080p","infoHash":"ABCDEF0123456789ABCDEF0123456789ABCDEF01","fileIdx":2,
                       "title":"Seeds 12","sources":["tracker:udp://tracker.example:1337/announce"]}
                    ]}
                    """.trimIndent(),
                )

                else -> throw IOException("unexpected request ${call.url}")
            }
        }
        val repository = AddonRepository(temp.root, transport, clock = { start })

        val streams = kotlinx.coroutines.runBlocking { repository.streams("movie", "tt0133093") }

        assertEquals(1, streams.size)
        assertEquals("abcdef0123456789abcdef0123456789abcdef01", streams.single().infoHash)
        assertEquals(2, streams.single().fileIdx)
        assertEquals(
            listOf("tracker:udp://tracker.example:1337/announce"),
            streams.single().sources,
        )
        assertFalse(transport.urls().any { it.contains("cinemeta") })

        try {
            kotlinx.coroutines.runBlocking { repository.streams("movie", "kitsu:1") }
            fail("Expected a capability error")
        } catch (expected: AddonException) {
            assertTrue(expected.message!!.contains("No addon"))
        }
    }

    @Test
    fun metaLoadsOnlyTheMetaAddon() {
        val transport = FakeHttpTransport { call ->
            when {
                call.url.startsWith("https://v3-cinemeta.strem.io/manifest.json") ->
                    jsonResponse(cinemetaManifest)

                call.url.endsWith("/meta/movie/tt0133093.json") -> jsonResponse(
                    """
                    {"meta":{"id":"tt0133093","type":"movie","name":"The Matrix",
                    "poster":"https://images.example/poster/small/a.jpg","runtime":"136 min"}}
                    """.trimIndent(),
                )

                else -> throw IOException("unexpected request ${call.url}")
            }
        }
        val repository = AddonRepository(temp.root, transport, clock = { start })

        val item = kotlinx.coroutines.runBlocking { repository.meta("movie", "tt0133093") }

        assertEquals("The Matrix", item.name)
        assertEquals("136 min", item.runtime)
        assertFalse(transport.urls().any { it.contains("torrentio") })
    }

    @Test
    fun searchMergesSearchCapableCatalogsAndRanksExactMatchesFirst() {
        val transport = FakeHttpTransport { call ->
            when {
                call.url.startsWith("https://v3-cinemeta.strem.io/manifest.json") ->
                    jsonResponse(cinemetaManifest)

                call.url.contains("search=matrix") -> jsonResponse(
                    """
                    {"metas":[
                      {"id":"tt1","type":"movie","name":"The Matrix"},
                      {"id":"tt2","type":"movie","name":"Matrix"},
                      {"id":"tt3","type":"movie","name":"Matrix Reloaded"}
                    ]}
                    """.trimIndent(),
                )

                else -> throw IOException("unexpected request ${call.url}")
            }
        }
        val repository = AddonRepository(temp.root, transport, clock = { start })

        val results = kotlinx.coroutines.runBlocking { repository.search("matrix") }

        assertEquals(listOf("Matrix", "Matrix Reloaded", "The Matrix"), results.map { it.name })
        assertEquals(2, transport.callsTo("search=matrix").size)

        transport.calls.clear()
        assertEquals(
            emptyList<MediaItem>(),
            kotlinx.coroutines.runBlocking { repository.search("   ") },
        )
        assertTrue(transport.calls.isEmpty())
    }

    @Test
    fun staleCatalogsAreServedWithAnExplicitExplanation() {
        val cacheRoot = temp.newFolder("addons")
        val online = FakeHttpTransport { call ->
            when {
                call.url.startsWith("https://v3-cinemeta.strem.io/manifest.json") ->
                    jsonResponse(cinemetaManifest)

                call.url.contains("/catalog/") ->
                    jsonResponse(catalogResponse(catalogType(call.url)))

                else -> throw IOException("unexpected request ${call.url}")
            }
        }
        val first = AddonRepository(cacheRoot, online, clock = { start })
        assertEquals(6, kotlinx.coroutines.runBlocking { first.home() }.size)

        var now = start + 11 * 60 * 1000L // Catalog TTL expired, manifest still fresh.
        val offline = FakeHttpTransport { throw IOException("offline") }
        val second = AddonRepository(cacheRoot, offline, clock = { now })

        val rails = kotlinx.coroutines.runBlocking { second.home() }

        assertEquals(6, rails.size)
        assertTrue(rails.all { it.items.size == 1 })
        assertTrue(rails.all { it.error?.contains("Showing saved results") == true })
        assertTrue(offline.urls().isNotEmpty())
    }

    @Test
    fun unreachableAddonsProduceRailsWithErrorsInsteadOfFakeCatalogRows() {
        val transport = FakeHttpTransport { throw IOException("offline") }
        val repository = AddonRepository(temp.newFolder("addons"), transport, clock = { start })

        val rails = kotlinx.coroutines.runBlocking { repository.home() }

        assertEquals(6, rails.size)
        assertTrue(rails.all { it.items.isEmpty() })
        assertTrue(rails.all { !it.error.isNullOrBlank() })
    }

    @Test
    fun failedMetaReportsTheRealAddonFailure() {
        val transport = FakeHttpTransport { call ->
            when {
                call.url.endsWith("manifest.json") -> jsonResponse(cinemetaManifest)
                else -> throw HttpStatusException(404, "")
            }
        }
        val repository = AddonRepository(temp.newFolder("addons"), transport, clock = { start })

        try {
            kotlinx.coroutines.runBlocking { repository.meta("movie", "tt404") }
            fail("Expected AddonException")
        } catch (expected: AddonException) {
            assertNotNull(expected.message)
            assertTrue(expected.message!!.contains("no longer available"))
        }
    }
}
