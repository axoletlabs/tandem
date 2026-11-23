package com.imluckii.cinepair.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseInfoTest {

    private fun parse(name: String, title: String, description: String? = null) =
        ReleaseInfoParser.parse(name, title, description)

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
