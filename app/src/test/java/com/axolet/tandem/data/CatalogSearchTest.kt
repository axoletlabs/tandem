package com.axolet.tandem.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogSearchTest {
    @Test
    fun franchiseMatchesIgnorePunctuationAndRankAheadOfIncidentalMatches() {
        val film = MediaItem("tt1", "Mission: Impossible")
        val sequel = MediaItem("tt2", "Mission: Impossible - Fallout")
        val incidental = MediaItem("tt3", "The Bachelor Party: Mission Impossible")

        val results = CatalogSearch("Mission Impossible").rank(listOf(incidental, sequel, film, sequel))

        assertEquals(listOf(film, sequel, incidental), results)
    }

    @Test
    fun localTitleMatchingSupportsAbbreviatedPunctuationAndIndicScripts() {
        assertTrue(CatalogSearch("kgf").matches(MediaItem("tt1", "K.G.F: Chapter 1")))
        assertTrue(CatalogSearch("बाहु").matches(MediaItem("tt2", "बाहुबली")))
        assertTrue(CatalogSearch("amelie").matches(MediaItem("tt3", "Amélie")))
        assertEquals("Ponniyin Selvan", cleanSearchInput("  Ponniyin   Selvan  "))
    }

    @Test
    fun catalogRankingKeepsFranchiseSequelsAheadOfLowerRankedExactMatches() {
        val films = listOf("Mission: Impossible", "Mission: Impossible II", "Mission: Impossible III", "Mission: Impossible - Fallout")
            .mapIndexed { index, title -> MediaItem("tt$index", title) }
        val incidental = MediaItem("tt10", "Mission Impossible")
        val television = MediaItem("tt11", "Mission: Impossible", "series")

        val results = CatalogSearch("Mission Impossible").rankCatalogs(listOf(films + incidental, listOf(television)))

        assertEquals(films.take(3), results.take(3))
        assertTrue(results.indexOf(television) > 2)
    }
}
