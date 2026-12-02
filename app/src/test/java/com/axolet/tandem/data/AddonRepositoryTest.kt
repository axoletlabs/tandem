package com.axolet.tandem.data

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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

    /** The app keeps the installed descriptors locally so it can resolve resource URLs. */
    private fun storedDefaultSet(): List<InstalledAddon> = listOf(
        InstalledAddon(
            transportUrl = "https://v3-cinemeta.strem.io",
            manifestJson = cinemetaManifest,
            resources = listOf("catalog", "meta"),
        ),
        InstalledAddon(
            transportUrl = "https://torrentio.strem.fun",
            manifestJson = torrentioManifest,
            resources = listOf("stream"),
        ),
    )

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
    fun coldHomePublishesKnownCatalogsWhileTheManifestRefreshIsPending() = runBlocking {
        val allowManifest = CompletableDeferred<Unit>()
        val firstTitles = CompletableDeferred<List<CatalogRail>>()
        val slowCatalog = CompletableDeferred<Unit>()
        val filledSlots = CompletableDeferred<List<CatalogRail>>()
        val transport = FakeHttpTransport { call ->
            when {
                call.url.endsWith("/manifest.json") -> {
                    allowManifest.await()
                    jsonResponse(cinemetaManifest)
                }
                call.url.contains("/catalog/") -> {
                    if (call.url.contains("/year/")) slowCatalog.await()
                    jsonResponse(catalogResponse(catalogType(call.url)))
                }
                else -> throw IOException("unexpected request ${call.url}")
            }
        }
        val repository = AddonRepository(temp.root, transport, clock = { start }, installed = ::storedDefaultSet)

        withTimeout(5_000) {
            val home = async {
                repository.home { rows ->
                    if (rows.any { it.items.isNotEmpty() }) firstTitles.complete(rows)
                    if (rows.all { !it.loading }) filledSlots.complete(rows)
                }
            }
            val first = firstTitles.await()
            assertEquals(6, first.size)
            assertTrue(first.dropLast(2).any { it.items.isNotEmpty() })
            assertEquals(listOf("new-movies", "new-series"), first.takeLast(2).map { it.key })
            assertTrue(first.takeLast(2).all { it.loading })
            assertFalse(home.isCompleted)
            slowCatalog.complete(Unit)
            val filled = filledSlots.await()
            assertEquals(first.map { it.key }, filled.map { it.key })
            assertTrue(filled.all { it.items.size == 1 })
            allowManifest.complete(Unit)
            assertEquals(6, home.await().size)
            assertEquals(6, transport.callsTo("/catalog/").size)
        }
    }

    @Test
    fun coldHomeUsesThePreviouslyRefreshedCatalogParameters() = runBlocking {
        val now = java.time.Instant.parse("2027-01-01T00:00:00Z").toEpochMilli()
        val updated = cinemetaManifest.replace(
            "\"2026\", \"2025\"",
            "\"2027\", \"2026\", \"2025\"",
        )
        val online = FakeHttpTransport { call ->
            when {
                call.url.endsWith("/manifest.json") -> jsonResponse(updated)
                call.url.contains("genre=2027") -> jsonResponse(
                    catalogResponse(catalogType(call.url)).replace("\"2026\"", "\"2027\""),
                )
                call.url.contains("/catalog/") -> jsonResponse(catalogResponse(catalogType(call.url)))
                else -> throw IOException("unexpected request ${call.url}")
            }
        }
        val installed = ::storedDefaultSet
        AddonRepository(temp.root, online, clock = { now }, installed = installed).home()

        val offline = FakeHttpTransport { throw IOException("offline") }
        val reloaded = AddonRepository(temp.root, offline, clock = { now }, installed = installed)
        val shownYears = mutableListOf<String?>()
        reloaded.home { rows ->
            shownYears += rows.filter { it.key.startsWith("new-") }.map { it.items.single().releaseInfo }
        }

        assertEquals(listOf("2027", "2027"), shownYears)
        assertTrue(offline.urls().isEmpty())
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
    fun refreshingStreamsRechecksARecentlyEmptyResponse() = runBlocking {
        val streamPath = "/stream/movie/tt0133093.json"
        var response = """{"streams":[]}"""
        val transport = FakeHttpTransport { call ->
            when {
                call.url.endsWith("/manifest.json") -> jsonResponse(torrentioManifest)
                call.url.endsWith(streamPath) -> jsonResponse(response)
                else -> throw IOException("unexpected request ${call.url}")
            }
        }
        val repository = AddonRepository(temp.root, transport, clock = { start })

        assertTrue(repository.streams("movie", "tt0133093").isEmpty())
        response = """{"streams":[{"url":"https://example.com/video.mp4"}]}"""
        assertTrue(repository.streams("movie", "tt0133093").isEmpty())
        val refreshed = repository.streams("movie", "tt0133093", refresh = true)

        assertEquals("https://example.com/video.mp4", refreshed.single().url)
        assertEquals(2, transport.callsTo(streamPath).size)
    }

    @Test
    fun metaUsesTheInstalledDescriptorWithoutRefreshingTheManifest() {
        val transport = FakeHttpTransport { call ->
            when {
                call.url.endsWith("/meta/movie/tt0133093.json") -> jsonResponse(
                    """
                    {"meta":{"id":"tt0133093","type":"movie","name":"The Matrix",
                    "poster":"https://images.example/poster/small/a.jpg","runtime":"136 min"}}
                    """.trimIndent(),
                )

                else -> throw IOException("unexpected request ${call.url}")
            }
        }
        val repository = AddonRepository(temp.root, transport, clock = { start }, installed = ::storedDefaultSet)

        val item = kotlinx.coroutines.runBlocking { repository.meta("movie", "tt0133093") }

        assertEquals("The Matrix", item.name)
        assertEquals("136 min", item.runtime)
        assertEquals(listOf("https://v3-cinemeta.strem.io/meta/movie/tt0133093.json"), transport.urls())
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
    fun searchPublishesTheFastCatalogAndDoesNotBurySeriesOrAliasMatches() = runBlocking {
        val releaseMovies = CompletableDeferred<Unit>()
        val firstResults = CompletableDeferred<List<MediaItem>>()
        val transport = FakeHttpTransport { call ->
            if (catalogType(call.url) == "series") {
                jsonResponse("""{"metas":[{"id":"tt1","type":"series","name":"Scam 1992: The Harshad Mehta Story"}]}""")
            } else {
                releaseMovies.await()
                jsonResponse("""{"metas":[
                    {"id":"tt2","name":"Breaking the Scam"},
                    {"id":"tt3","name":"The Big Bull"}
                ]}""")
            }
        }
        val repository = AddonRepository(temp.root, transport, clock = { start }, installed = ::storedDefaultSet)

        withTimeout(5_000) {
            val search = async { repository.search("Scam 1992") { firstResults.complete(it) } }
            assertEquals(listOf("tt1"), firstResults.await().map { it.id })
            assertFalse(search.isCompleted)
            releaseMovies.complete(Unit)
            assertEquals(listOf("tt1", "tt2", "tt3"), search.await().map { it.id })
        }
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

        val now = start + 11 * 60 * 1000L // Catalog TTL expired, manifest still fresh.
        val offline = FakeHttpTransport { throw IOException("offline") }
        val second = AddonRepository(cacheRoot, offline, clock = { now }, installed = ::storedDefaultSet)

        val rails = kotlinx.coroutines.runBlocking { second.home() }

        assertEquals(6, rails.size)
        assertTrue(rails.all { it.items.size == 1 })
        assertTrue(rails.all { it.error?.contains("Showing saved results") == true })
        assertTrue(offline.urls().isNotEmpty())
    }

    @Test
    fun unreachableAddonsProduceRailsWithErrorsInsteadOfFakeCatalogRows() {
        val transport = FakeHttpTransport { throw IOException("offline") }
        val repository = AddonRepository(
            temp.newFolder("addons"),
            transport,
            clock = { start },
            installed = ::storedDefaultSet,
        )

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

    @Test
    fun aCommunityCatalogBecomesItsOwnDiscoverRail() {
        val transport = FakeHttpTransport { call ->
            when {
                call.url.startsWith("https://v3-cinemeta.strem.io/manifest.json") ->
                    jsonResponse(cinemetaManifest)

                call.url.startsWith("https://films.example/manifest.json") -> jsonResponse(
                    """
                    {
                      "id": "films.example", "name": "Films Co", "types": ["movie"],
                      "resources": ["catalog", "subtitles"],
                      "catalogs": [{"type": "movie", "id": "hidden-gems", "name": "Hidden Gems"}]
                    }
                    """.trimIndent(),
                )

                call.url.contains("/catalog/movie/hidden-gems.json") -> jsonResponse(
                    """{"metas":[{"id":"tt0080684","name":"The Empire Strikes Back","type":"movie"}]}""",
                )

                call.url.contains("/catalog/") -> jsonResponse(catalogResponse(catalogType(call.url)))
                else -> throw IOException("unexpected request ${call.url}")
            }
        }
        val installed = storedDefaultSet() + InstalledAddon(
            transportUrl = "https://films.example",
            manifestJson = """
                {
                  "id": "films.example", "name": "Films Co", "types": ["movie"],
                  "resources": ["catalog", "subtitles"],
                  "catalogs": [{"type": "movie", "id": "hidden-gems", "name": "Hidden Gems"}]
                }
            """.trimIndent(),
            resources = listOf("catalog", "subtitles"),
        )
        val repository = AddonRepository(
            temp.newFolder("addons"),
            transport,
            clock = { start },
            installed = { installed },
        )

        val rails = kotlinx.coroutines.runBlocking { repository.home() }
        val custom = rails.firstOrNull { it.title.contains("Hidden Gems") }

        assertNotNull("the addon catalog should be a rail", custom)
        assertEquals(listOf("The Empire Strikes Back"), custom!!.items.map { it.name })
        // Planned Cinemeta rails keep their place in front of addon rails.
        assertEquals("popular-movies", rails.first().key)
    }

    @Test
    fun disabledAddonsAreNeverCalled() {
        val transport = FakeHttpTransport { call ->
            if (call.url.contains("torrentio")) throw IOException("a disabled addon was called")
            throw IOException("offline")
        }
        val repository = AddonRepository(
            temp.newFolder("addons"),
            transport,
            clock = { start },
            installed = {
                listOf(
                    InstalledAddon(
                        transportUrl = "https://torrentio.strem.fun",
                        manifestJson = torrentioManifest,
                        enabled = false,
                        resources = listOf("stream"),
                    ),
                )
            },
        )

        try {
            kotlinx.coroutines.runBlocking { repository.streams("movie", "tt0133093") }
            fail("Expected AddonException")
        } catch (expected: AddonException) {
            assertTrue(expected.message!!.contains("No addon"))
        }
        assertTrue("a disabled addon must not be called", transport.calls.isEmpty())
    }

    @Test
    fun subtitleAddonsAreAskedForTheExactIdAndFailuresStaySilent() {
        val transport = FakeHttpTransport { call ->
            when {
                call.url.startsWith("https://subs.example/manifest.json") -> jsonResponse(
                    """
                    {
                      "id": "subs.example", "name": "Subs Co", "types": ["movie"],
                      "resources": ["subtitles"],
                      "idPrefixes": ["tt"]
                    }
                    """.trimIndent(),
                )

                call.url.endsWith("/subtitles/movie/tt0133093.json") -> jsonResponse(
                    """
                    {"subtitles":[
                      {"id":"1","url":"https://subs.example/1.srt","lang":"English"},
                      {"id":"2","url":"https://subs.example/2.vtt","lang":"French"}
                    ]}
                    """.trimIndent(),
                )

                else -> throw IOException("unexpected request ${call.url}")
            }
        }
        val repository = AddonRepository(
            temp.newFolder("addons"),
            transport,
            clock = { start },
            installed = {
                listOf(
                    InstalledAddon(
                        transportUrl = "https://subs.example",
                        manifestJson = """
                            {"id":"subs.example","name":"Subs Co","types":["movie"],
                             "resources":["subtitles"],"idPrefixes":["tt"]}
                        """.trimIndent(),
                        resources = listOf("subtitles"),
                    ),
                )
            },
        )

        val subtitles = kotlinx.coroutines.runBlocking { repository.subtitles("movie", "tt0133093") }

        assertEquals(listOf("English", "French"), subtitles.map { it.lang })
        assertTrue(subtitles.all { it.addon == "Subs Co" })
    }

    @Test
    fun subtitleParsingSkipsInlineDataAndDedupesUrls() {
        val parsed = AddonProtocol.parseSubtitles(
            """
            {"subtitles":[
              {"id":"a","url":"https://subs.example/a.srt","lang":"English"},
              {"id":"a2","url":"https://subs.example/a.srt","lang":"English"},
              {"id":"b","data":"raw cue text","lang":"Inline"},
              {"id":"c","url":"ftp://subs.example/c.srt","lang":"Wrong scheme"}
            ]}
            """.trimIndent(),
        )

        assertEquals(1, parsed.size)
        assertEquals("https://subs.example/a.srt", parsed.single().id)
        assertEquals("application/x-subrip", AddonProtocol.subtitleMimeType("https://subs.example/a.srt?x=1"))
        assertEquals("text/vtt", AddonProtocol.subtitleMimeType("https://subs.example/a.VTT"))
    }

    @Test
    fun homePaintsSavedRailsBeforeTheNetworkAnswers() {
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
        val warm = AddonRepository(cacheRoot, online, clock = { start }, installed = ::storedDefaultSet)
        assertEquals(6, kotlinx.coroutines.runBlocking { warm.home() }.size)

        // Half an hour later the catalog TTL has expired and the network is gone: the six saved
        // rails must still paint the screen before the failing fetch replaces them.
        val offline = FakeHttpTransport { throw IOException("offline") }
        val repository = AddonRepository(
            cacheRoot,
            offline,
            clock = { start + 30 * 60 * 1000L },
            installed = ::storedDefaultSet,
        )
        val painted = mutableListOf<List<CatalogRail>>()
        val rails = kotlinx.coroutines.runBlocking {
            repository.home { snapshot -> painted += snapshot }
        }

        assertEquals(6, rails.size)
        assertTrue(painted.size >= 2)
        assertEquals(rails.map { it.key }, painted.first().map { it.key })
        assertTrue(painted.first().all { it.items.size == 1 && it.error == null })
        assertTrue(rails.all { it.items.size == 1 && it.error?.contains("Showing saved results") == true })
    }

    @Test
    fun aRedirectingHostIsRememberedForTheNextRequest() {
        val original = "https://v3-cinemeta.strem.io/meta/movie/tt0133093.json"
        val moved = "https://cinemeta-catalogs.strem.io/meta/movie/tt0133093.json"
        val body = """
            {"meta":{"id":"tt0133093","type":"movie","name":"The Matrix","runtime":"136 min"}}
        """.trimIndent()
        val transport = FakeHttpTransport { call ->
            when {
                call.url.startsWith("https://v3-cinemeta.strem.io/manifest.json") ->
                    jsonResponse(cinemetaManifest)

                call.url == original -> HttpResult(200, body, "application/json", finalUrl = moved)
                call.url == moved -> jsonResponse(body)
                else -> throw IOException("unexpected request ${call.url}")
            }
        }
        var now = start
        val repository = AddonRepository(
            temp.newFolder("addons"),
            transport,
            clock = { now },
            installed = ::storedDefaultSet,
        )

        kotlinx.coroutines.runBlocking { repository.meta("movie", "tt0133093") }
        now = start + 31 * 60 * 1000L // Past the meta TTL, so the second call really goes out.
        kotlinx.coroutines.runBlocking { repository.meta("movie", "tt0133093") }

        assertEquals(
            listOf(original, moved),
            transport.callsTo("/meta/movie/tt0133093.json").map { it.url },
        )
    }
}
