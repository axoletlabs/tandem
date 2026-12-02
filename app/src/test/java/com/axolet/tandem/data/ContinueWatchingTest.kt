package com.axolet.tandem.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ContinueWatchingTest {
    private val series = MediaItem("tt1", "Series", "series")
    private val first = ContinueItem(series, Episode("tt1:1:1", season = 1, episode = 1), 40_000, 100_000, at = 1)
    private val latest = ContinueItem(series, Episode("tt1:2:1", season = 2, episode = 1), 30_000, 100_000, at = 3)
    private val movie = ContinueItem(MediaItem("tt2", "Movie"), positionMs = 20_000, durationMs = 100_000, at = 2)

    @Test
    fun newestEpisodeWinsEvenForExistingUnsortedProgress() {
        val snapshot = continueWatchingSnapshot(listOf(first, latest, movie), emptySet(), railLimit = 12)

        assertEquals(listOf(latest, movie), snapshot.rail)
        assertEquals(latest, snapshot.entriesByTitle[series.id])
    }

    @Test
    fun removingTheSeriesCardDoesNotRevealAnOlderEpisode() {
        val snapshot = continueWatchingSnapshot(listOf(first, movie, latest), setOf(latest.key), railLimit = 12)

        assertEquals(listOf(movie), snapshot.rail)
        assertFalse(series.id in snapshot.entriesByTitle)
    }

    @Test
    fun detailsCanContinueATitleBeyondTheRailLimit() {
        val snapshot = continueWatchingSnapshot(listOf(first, latest, movie), emptySet(), railLimit = 1)

        assertEquals(listOf(latest), snapshot.rail)
        assertEquals(movie, snapshot.entriesByTitle[movie.item.id])
    }
}
