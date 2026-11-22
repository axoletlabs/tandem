package com.imluckii.watchparty.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DiskCacheTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun writesAndReadsWithTimestamps() {
        var now = 1_000L
        val cache = DiskCache(temp.root, clock = { now })
        cache.write("https://addon.example/a.json", """{"ok":true}""")

        val entry = cache.read("https://addon.example/a.json")!!
        assertEquals("""{"ok":true}""", entry.body)
        assertEquals(1_000L, entry.fetchedAt)
        assertTrue(entry.isFresh(5_000, 6_000))
        assertFalse(entry.isFresh(5_000, 6_001))
    }

    @Test
    fun separatesKeysAndSurvivesMissingEntries() {
        val cache = DiskCache(temp.root, clock = { 5L })
        cache.write("https://a.example/1", "one")
        cache.write("https://a.example/2", "two")

        assertEquals("one", cache.read("https://a.example/1")!!.body)
        assertEquals("two", cache.read("https://a.example/2")!!.body)
        assertNull(cache.read("https://a.example/3"))
    }

    @Test
    fun deletesCorruptEntriesInsteadOfReturningGarbage() {
        val root = temp.newFolder("cache")
        val cache = DiskCache(root, clock = { 5L })
        cache.write("key", "body")
        val file = root.listFiles()!!.single()
        file.writeText("not-a-valid-header")

        assertNull(cache.read("key"))
        assertFalse(file.exists())
    }

    @Test
    fun writesAtomicallyWithoutLeavingTemporaryFiles() {
        val root = temp.newFolder("cache")
        val cache = DiskCache(root, clock = { 5L })
        repeat(10) { index -> cache.write("key-$index", "body-$index") }

        val names = root.listFiles()!!.map(File::getName)
        assertEquals(10, names.count { it.endsWith(".cache") })
        assertTrue(names.none { it.endsWith(".tmp") })
    }

    @Test
    fun clearRemovesTheCacheDirectory() {
        val root = temp.newFolder("cache")
        val cache = DiskCache(root, clock = { 5L })
        cache.write("key", "body")
        cache.clear()
        assertFalse(root.exists())
    }
}
