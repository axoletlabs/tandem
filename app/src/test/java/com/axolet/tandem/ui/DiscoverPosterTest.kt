package com.axolet.tandem.ui

import com.axolet.tandem.data.MediaItem
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoverPosterTest {
    @Test
    fun detailBlocksPostersFromLoadingUntilDismissal() {
        val loading = UiState(loadingDetail = true)
        val opening = loading.copy(detail = MediaItem("movie", "Movie"))
        val loaded = opening.copy(loadingDetail = false)

        assertTrue(loading.detailOpen)
        assertTrue(opening.detailOpen)
        assertTrue(loaded.detailOpen)
        assertFalse(loaded.copy(detail = null).detailOpen)
        assertFalse(loading.copy(loadingDetail = false).detailOpen)
    }
}
