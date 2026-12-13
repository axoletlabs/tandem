package com.axolet.tandem.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Install-time addon handling: URL shapes, the community list, and the account descriptor. */
class AddonInstallTest {

    private val manifest = """
        {
          "id": "org.example.addon",
          "name": "Example",
          "version": "1.2.3",
          "description": "Catalogs and subtitles.",
          "types": ["movie", "series"],
          "resources": ["catalog", "meta", "subtitles"],
          "catalogs": [{"type": "movie", "id": "top", "name": "Top"}]
        }
    """.trimIndent()

    @Test
    fun acceptsTheUrlShapesPeoplePaste() {
        // What addon sites hand out, and what the Stremio "install" button copies.
        val expected = "https://addon.example"
        assertEquals(expected, normalizeAddonUrl("https://addon.example/manifest.json"))
        assertEquals(expected, normalizeAddonUrl("https://addon.example/configure"))
        assertEquals(expected, normalizeAddonUrl("https://addon.example/?key=abc#top"))
        assertEquals(expected, normalizeAddonUrl("stremio://addon.example/manifest.json"))
        assertEquals(expected, normalizeAddonUrl("  https://addon.example/  "))
        // A host copied from an addon page is a link too.
        assertEquals(expected, normalizeAddonUrl("addon.example"))
        assertEquals(expected, normalizeAddonUrl("addon.example/manifest.json"))
    }

    @Test
    fun plainHttpIsForAnAddonOnThisPhoneOrTheUsersOwnNetwork() {
        for (own in listOf("http://192.168.1.5:7000", "http://nas:7000/manifest.json", "http://media.local",
                "http://localhost:11470", "http://127.0.0.1:7000/manifest.json", "http://[::1]:7000")) {
            assertEquals(own, normalizeAddonUrl(own)?.let { it + if (own.endsWith("manifest.json")) "/manifest.json" else "" })
        }
        // On the public internet the same link would carry every request, keys included, in clear.
        for (away in listOf("http://addon.example/manifest.json", "http://8.8.8.8/manifest.json", "http://example.com")) {
            assertNull(normalizeAddonUrl(away))
        }
    }

    @Test
    fun rejectsLinksThatCannotBeAnAddon() {
        assertNull(normalizeAddonUrl(""))
        assertNull(normalizeAddonUrl("not a link"))
        assertNull(normalizeAddonUrl("ftp://addon.example"))
        assertNull(normalizeAddonUrl("https://"))
    }

    @Test
    fun knowsWhichAddonsTheAppCannotDoWithout() {
        assertTrue(isCoreAddon("https://v3-cinemeta.strem.io"))
        assertTrue(isCoreAddon("https://torrentio.strem.fun"))
        assertTrue(isCoreAddon("HTTPS://TORRENTIO.STREM.FUN"))
        assertFalse(isCoreAddon("https://addon.example"))
        assertFalse(isCoreAddon("https://v3-cinemeta.strem.io.example"))
    }

    @Test
    fun communityListKeepsOnlyFilmAndSeriesAddons() {
        val body = """
            [
              {
                "transportUrl": "https://films.example/manifest.json",
                "transportName": "http",
                "manifest": {
                  "id": "films", "name": "Films", "types": ["movie"],
                  "resources": ["catalog"], "catalogs": [{"type": "movie", "id": "a", "name": "A"}]
                }
              },
              {
                "transportUrl": "https://anime-only.example/manifest.json",
                "transportName": "http",
                "manifest": {
                  "id": "anime", "name": "Anime", "types": ["anime"],
                  "resources": ["catalog"], "catalogs": [{"type": "anime", "id": "b", "name": "B"}]
                }
              },
              {
                "transportUrl": "https://films.example/manifest.json",
                "transportName": "http",
                "manifest": {
                  "id": "films", "name": "Films", "types": ["movie"],
                  "resources": ["catalog"], "catalogs": [{"type": "movie", "id": "a", "name": "A"}]
                }
              }
            ]
        """.trimIndent()
        val entries = parseAddonHub(body, installed = setOf("https://films.example"))
        assertEquals(1, entries.size)
        assertEquals("https://films.example", entries.single().transportUrl)
        assertTrue(entries.single().installed)
    }

    @Test
    fun communityListSurfacesAReadableError() {
        try {
            parseAddonHub("<html>not json</html>", emptySet())
            throw AssertionError("expected AddonException")
        } catch (e: AddonException) {
            assertTrue(e.message!!.isNotBlank())
        }
    }

    @Test
    fun descriptorIsTheShapeStremioExpects() {
        val addon = InstalledAddon(
            transportUrl = "https://addon.example",
            manifestJson = manifest,
            resources = listOf("catalog", "meta", "subtitles"),
        )
        val descriptor = addonDescriptors(listOf(addon)).single()
        assertEquals("https://addon.example/manifest.json", descriptor["transportUrl"]!!.jsonPrimitive.content)
        assertEquals("http", descriptor["transportName"]!!.jsonPrimitive.content)
        val carried = descriptor["manifest"] as JsonObject
        // The served manifest is passed through, including fields this app does not model.
        assertEquals("1.2.3", carried["version"]!!.jsonPrimitive.content)
        assertEquals(3, carried["resources"]!!.jsonArray.size)
        assertEquals("Catalogs · Details · Subtitles", addon.capabilities.joinToString(" · "))
        assertEquals("https://addon.example/configure", addon.configureUrl)
    }
}
