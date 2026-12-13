package com.axolet.tandem.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChangelogBannerPagesTest {

    private val banners = listOf("banner-1.png", "banner-2.png", "banner-3.png")

    @Test
    fun `a page past the shrunk list reads as no banner instead of throwing`() {
        val afterFailure = withoutBanner(banners, "banner-3.png")
        assertEquals(2, afterFailure.size)
        assertNull(bannerAt(afterFailure, 2))
        assertEquals("banner-2.png", bannerAt(afterFailure, 1))
    }

    @Test
    fun `removing a banner keeps the remaining order and drops duplicates`() {
        assertEquals(listOf("banner-1.png", "banner-3.png"), withoutBanner(banners, "banner-2.png"))
        assertEquals(listOf("banner-2.png"), withoutBanner(listOf("banner-1.png", "banner-2.png", "banner-1.png"), "banner-1.png"))
        assertEquals(emptyList<String>(), withoutBanner(listOf("banner-1.png"), "banner-1.png"))
    }

    @Test
    fun `the current page is clamped when the list shrinks, including to one image`() {
        assertEquals(0, clampedBannerPage(2, 1))
        assertEquals(1, clampedBannerPage(2, 2))
        assertEquals(0, clampedBannerPage(0, 3))
        assertEquals(0, clampedBannerPage(5, 0))
        assertEquals(0, clampedBannerPage(-1, 3))
    }
}
