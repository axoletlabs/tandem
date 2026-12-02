package com.axolet.tandem.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseInfoTest {

    private fun parse(name: String, title: String, description: String? = null, fileName: String? = null) =
        ReleaseInfoParser.parse(name, title, description, fileName)

    @Test
    fun `comet filename fills the title when the stream has none`() {
        val info = parse(
            name = "[TORRENT🔴] Comet 1080p",
            title = "",
            description = "📄 The.Bourne.Identity.2002.1080p.BluRay.x264\n📹 x264\n⭐ 1080p\n👤 142 💾 744.0 MB 🔎 Comet|Torrentio",
            fileName = "The.Bourne.Identity.2002.1080p.BluRay.x264-GROUP",
        )
        assertEquals("The Bourne Identity", info.title)
        assertEquals("2002", info.year)
        assertEquals("1080p", info.quality)
        assertEquals("BluRay", info.source)
        assertEquals("H.264", info.codec)
        assertEquals("Comet", info.provider)
        assertEquals(142, info.seeders)
        assertEquals("744.0 MB", info.size)
    }

    @Test
    fun `description supplies the release name when title and filename are empty`() {
        val info = parse(
            name = "Comet 720p",
            title = "",
            description = "📄 Big.Buck.Bunny.2008.720p\n👤 12 💾 700 MB",
        )
        assertEquals("Big Buck Bunny", info.title)
        assertEquals("2008", info.year)
        assertEquals("720p", info.quality)
        assertEquals(12, info.seeders)
        assertEquals("700 MB", info.size)
    }

    @Test
    fun `reads quality, vision and audio out of a remux name`() {
        val info = parse(
            name = "Torrentio\n4k HDR",
            title = "The Odyssey 2026 2160p UHD Blu-ray Remux HDR HEVC DTS-HD MA 5 1-CiNEPHiLES",
            description = "1123 82.2 GB 1337x",
        )
        assertEquals("4K", info.quality)
        assertEquals("HDR", info.vision)
        assertEquals("DTS-HD 5.1", info.audio)
        assertEquals("HEVC", info.codec)
        assertEquals("BluRay", info.source)
        assertEquals("82.2 GB", info.size)
        assertEquals(1123, info.seeders)
        assertEquals("Torrentio", info.provider)
    }

    @Test
    fun `keeps dolby vision apart from plain hdr`() {
        val info = parse(
            name = "Torrentio\n4k DV | HDR10+",
            title = "The.Odyssey.2026.2160p.Hybrid.UHD.BluRay.REMUX.DV.HDR10+.MULTI.DTS.MA.H265-BTM",
            description = "695 91.2 GB EXT",
        )
        assertEquals("4K", info.quality)
        assertEquals("DV HDR10+", info.vision)
        assertEquals("HEVC", info.codec)
        assertTrue(info.languages.contains("Multi"))
        assertEquals(695, info.seeders)
    }

    @Test
    fun `title stops before the release attributes`() {
        val info = parse(
            name = "Torrentio\n1080p",
            title = "The Odyssey 2026 1080p WEB-DL AAC 5.1 x264-GROUP",
        )
        assertEquals("The Odyssey", info.title)
        assertEquals("2026", info.year)
        assertEquals("1080p", info.quality)
        assertEquals("WEB", info.source)
    }

    @Test
    fun `a name without attributes still yields a title`() {
        val info = parse(name = "Torrentio", title = "Big Buck Bunny")
        assertEquals("Big Buck Bunny", info.title)
        assertNull(info.quality)
        assertTrue(info.languages.isEmpty())
    }

    @Test
    fun `detail drops the title and the attributes already shown as chips`() {
        val info = parse(
            name = "Torrentio\n1080p",
            title = "The Odyssey 2026 1080p WEB-DL AAC 5.1 x264-GROUP",
            description = "800 8.1 GB 1337x · //",
        )
        assertEquals("GROUP", info.detail)
        assertTrue(!info.detail.contains("2026"))
        assertTrue(!info.detail.contains("1080p"))
    }
}
