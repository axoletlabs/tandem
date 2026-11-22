package com.imluckii.watchparty.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FileSelectionTest {

    private val files = listOf(
        TorrentFileEntry(0, "readme.txt", "Movie/readme.txt", 1_000),
        TorrentFileEntry(1, "Movie.sample.mkv", "Movie/Movie.sample.mkv", 5_000),
        TorrentFileEntry(2, "Movie.mkv", "Movie/Movie.mkv", 100_000),
        TorrentFileEntry(3, "Movie.en.srt", "Movie/Movie.en.srt", 2_000),
        TorrentFileEntry(4, "pad", "Movie/pad", 0, isPad = true),
    )

    @Test
    fun missingIndexPicksTheLargestRealVideoAndSkipsSamples() {
        assertEquals(2, FileSelection.pick(files))
    }

    @Test
    fun explicitAddonIndexWins() {
        assertEquals(1, FileSelection.pick(files, requested = 1))
        assertEquals(3, FileSelection.pick(files, requested = 3))
    }

    @Test
    fun unknownExplicitIndexFallsBackToARealFile() {
        assertEquals(2, FileSelection.pick(files, requested = 99))
    }

    @Test
    fun requestedNameMatchesBeforeSizeHeuristics() {
        assertEquals(3, FileSelection.pick(files, requestedName = "Movie.en.srt"))
        assertEquals(1, FileSelection.pick(files, requestedName = "sample"))
    }

    @Test
    fun guessedIndexIsUsedWhenTheRequestHasNoIndex() {
        assertEquals(1, FileSelection.pick(files, guessed = 1))
        assertEquals(2, FileSelection.pick(files, guessed = 42))
    }

    @Test
    fun noVideoFallsBackToTheLargestNonPadFile() {
        val archives = listOf(
            TorrentFileEntry(0, "a.bin", "a.bin", 10),
            TorrentFileEntry(1, "b.bin", "b.bin", 20),
        )
        assertEquals(1, FileSelection.pick(archives))
    }

    @Test
    fun emptyOrPadOnlyTorrentsSelectNothing() {
        assertNull(FileSelection.pick(emptyList()))
        assertNull(FileSelection.pick(listOf(TorrentFileEntry(0, "pad", "pad", 4, isPad = true))))
    }

    @Test
    fun recognisesVideoExtensions() {
        assertEquals(true, FileSelection.isVideo("Movie.MKV"))
        assertEquals(true, FileSelection.isVideo("episode.m2ts"))
        assertEquals(false, FileSelection.isVideo("subtitles.srt"))
        assertEquals(false, FileSelection.isVideo("no-extension"))
    }
}
