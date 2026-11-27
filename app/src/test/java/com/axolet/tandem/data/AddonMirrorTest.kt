package com.axolet.tandem.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Mirrors the account's addon set. Removing an addon in any Stremio app must remove it here,
 * while an addon installed here but not yet uploaded must survive the pull that precedes the push.
 */
class AddonMirrorTest {

    private fun manifest(name: String) = """
        {
          "id": "org.example.$name",
          "name": "$name",
          "version": "1.0.0",
          "types": ["movie"],
          "resources": ["catalog"],
          "catalogs": [{"type": "movie", "id": "top", "name": "Top"}]
        }
    """.trimIndent()

    private fun descriptor(url: String, name: String): JsonObject = buildJsonObject {
        put("transportUrl", "$url/manifest.json")
        put("transportName", "http")
        val body = AddonProtocol.json.parseToJsonElement(manifest(name)) as JsonObject
        put("manifest", body)
    }

    private fun local(url: String, name: String) = InstalledAddon(
        transportUrl = url,
        manifestJson = manifest(name),
        resources = listOf("catalog"),
    )

    @Test
    fun anAddonRemovedInTheAccountIsRemovedHere() {
        val current = listOf(local("https://films.example", "Films"), local("https://subtitles.example", "Subs"))
        val remote = listOf(descriptor("https://films.example", "Films"))
        val result = mergeAddonLists(
            current = current,
            remote = remote,
            gone = emptySet(),
            uploaded = setOf("https://films.example", "https://subtitles.example"),
            now = 0L,
        )
        assertEquals(listOf("https://films.example"), result.addons.map { it.transportUrl })
        assertEquals(1, result.removed)
        assertEquals(0, result.added)
    }

    @Test
    fun aFreshLocalAddonSurvivesUntilItIsUploaded() {
        val current = listOf(local("https://films.example", "Films"), local("https://new.example", "New"))
        val remote = listOf(descriptor("https://films.example", "Films"))
        val result = mergeAddonLists(
            current = current,
            remote = remote,
            gone = emptySet(),
            uploaded = setOf("https://films.example"),
            now = 0L,
        )
        assertEquals(listOf("https://films.example", "https://new.example"), result.addons.map { it.transportUrl })
        assertEquals(0, result.removed)
    }

    @Test
    fun theAccountOrderWinsAndNewAddonsAreAdded() {
        val current = listOf(local("https://a.example", "A"), local("https://b.example", "B"))
        val remote = listOf(descriptor("https://b.example", "B"), descriptor("https://c.example", "C"), descriptor("https://a.example", "A"))
        val result = mergeAddonLists(
            current = current,
            remote = remote,
            gone = emptySet(),
            uploaded = setOf("https://a.example", "https://b.example"),
            now = 0L,
        )
        assertEquals(listOf("https://b.example", "https://c.example", "https://a.example"), result.addons.map { it.transportUrl })
        assertEquals(1, result.added)
        assertEquals(setOf("https://b.example", "https://c.example", "https://a.example"), result.onAccount)
    }

    @Test
    fun anAddonRemovedHereIsNotTakenBackFromTheAccount() {
        val current = emptyList<InstalledAddon>()
        val remote = listOf(descriptor("https://films.example", "Films"))
        val result = mergeAddonLists(
            current = current,
            remote = remote,
            gone = setOf("https://films.example"),
            uploaded = emptySet(),
            now = 0L,
        )
        assertTrue(result.addons.isEmpty())
        assertEquals(0, result.added)
    }

    @Test
    fun anUnreadableRemoteManifestDoesNotEnterTheSet() {
        val broken = buildJsonObject {
            put("transportUrl", "https://broken.example/manifest.json")
            put("manifest", buildJsonObject { put("id", "broken") })
        }
        val result = mergeAddonLists(
            current = emptyList(),
            remote = listOf(broken),
            gone = emptySet(),
            uploaded = emptySet(),
            now = 0L,
        )
        assertTrue(result.addons.isEmpty())
        assertEquals(0, result.added)
    }
}
