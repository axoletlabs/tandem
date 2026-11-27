package com.axolet.tandem.ui

import com.axolet.tandem.data.MediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules that decide which library is live, and how the shelf reads it back. */
class LibrarySourceTest {

    @Test
    fun onlyTheAccountSourceWritesToStremio() {
        assertTrue(AppSettings(librarySource = LibrarySource.STREMIO).syncsWithAccount(signedIn = true))
        assertFalse(AppSettings(librarySource = LibrarySource.STREMIO).syncsWithAccount(signedIn = false))
        assertFalse(AppSettings(librarySource = LibrarySource.LOCAL).syncsWithAccount(signedIn = true))
        assertFalse(AppSettings(librarySource = LibrarySource.LOCAL).syncsWithAccount(signedIn = false))
    }

    @Test
    fun theDefaultSourceIsThePhone() {
        assertEquals(LibrarySource.LOCAL, AppSettings().librarySource)
        assertFalse(AppSettings().syncsWithAccount(signedIn = true))
    }

    @Test
    fun aFilmIsWatchedByItsMovieKey() {
        val film = MediaItem(id = "tt1", name = "A Film")
        assertTrue(film.isWatched(setOf("tt1|movie")))
        assertFalse(film.isWatched(setOf("tt1|S1E1")))
        assertFalse(film.isWatched(emptySet()))
    }

    @Test
    fun aSeriesIsWatchedByAnyEpisodeKey() {
        val series = MediaItem(id = "tt2", name = "A Series", type = "series")
        assertTrue(series.isWatched(setOf("tt2|S1E3")))
        // The detail screen marks a series as a whole with the movie-style key before an episode
        // is chosen, so that key has to count too.
        assertTrue(series.isWatched(setOf("tt2|movie")))
        // A prefix match must not leak into a longer id.
        assertFalse(series.isWatched(setOf("tt20|S1E1")))
    }

    @Test
    fun syncPhaseNamesEveryStep() {
        assertEquals("Pulling…", syncPhase(state(SyncStatus(phase = SyncPhase.PULLING))))
        assertEquals("Uploading…", syncPhase(state(SyncStatus(phase = SyncPhase.UPLOADING))))
        assertEquals("Up to date", syncPhase(state(SyncStatus(phase = SyncPhase.DONE, at = 1))))
        assertEquals("Try again", syncPhase(state(SyncStatus(phase = SyncPhase.FAILED))))
        assertEquals("Ready", syncPhase(state(SyncStatus())))
    }

    @Test
    fun syncSummaryOnlyMentionsWhatChanged() {
        val state = state(SyncStatus(phase = SyncPhase.DONE, pulled = 12, pushed = 2, addons = 1, at = 1))
        assertEquals("12 in the library, 2 uploaded, 1 addon added.", syncSummary(state))
        assertEquals("Everything already matched.", syncSummary(state(SyncStatus(phase = SyncPhase.DONE, at = 1))))
    }

    private fun state(sync: SyncStatus) = UiState(sync = sync)
}
