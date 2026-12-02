package com.axolet.tandem.data

import java.text.Normalizer
import java.util.Locale

private val whitespace = Regex("\\s+")
private val titleSeparators = Regex("[^\\p{L}\\p{M}\\p{N}]+")
private val apostrophes = Regex("['’]")
private val latinAccent = Regex("([a-z])\\p{M}+")

internal fun cleanSearchInput(query: String): String =
    query.trim().replace(whitespace, " ")

private fun searchTitle(text: String): String {
    val decomposed = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
    // Keep vowel signs and other combining marks in scripts that use them to spell words.
    val folded = Normalizer.normalize(decomposed.replace(latinAccent, "$1"), Normalizer.Form.NFC)
    return folded.replace(apostrophes, "").replace(titleSeparators, " ").trim()
}

internal class CatalogSearch(query: String) {
    private val needle = searchTitle(query)
    private val compactNeedle = needle.replace(" ", "")
    private val tokens = needle.split(' ')

    fun matches(item: MediaItem): Boolean = relevance(item.name) < PROVIDER_MATCH

    fun rank(items: List<MediaItem>): List<MediaItem> =
        items.distinctBy { it.type to it.id }
            .map { it to relevance(it.name) }
            .sortedBy { it.second }
            .map { it.first }

    fun rankCatalogs(catalogs: List<List<MediaItem>>): List<MediaItem> {
        val hits = catalogs.flatMap { items ->
            items.mapIndexed { position, item -> CatalogHit(item, position, relevance(item.name)) }
        }
        val prefixCounts = hits.asSequence()
            .filter { it.position < 8 && it.relevance <= 2 }
            .groupBy { it.item.type }
            .mapValues { (_, matches) -> matches.distinctBy { it.item.id }.size }
            .entries.sortedByDescending { it.value }
        val lead = prefixCounts.firstOrNull()
        val runnerUp = prefixCounts.getOrNull(1)?.value ?: 0
        val dominantType = lead?.takeIf { it.value >= 4 && it.value - runnerUp >= 3 }?.key
        // Keep the addon's position meaningful, especially for aliases and franchise sequels.
        // Several leading prefix matches within one type indicate a cohesive run of titles.
        return hits.sortedBy { hit ->
            val typePenalty = if (dominantType != null && hit.item.type != dominantType) 6 else 0
            hit.position + RELEVANCE_PENALTIES[hit.relevance] + typePenalty
        }.map { it.item }.distinctBy { it.type to it.id }
    }

    private data class CatalogHit(val item: MediaItem, val position: Int, val relevance: Int)

    private fun relevance(title: String): Int {
        if (needle.isEmpty()) return PROVIDER_MATCH
        val name = searchTitle(title)
        val compactName = name.replace(" ", "")
        val compactMatch = compactNeedle.length >= 3
        val words = name.split(' ')
        return when {
            name == needle || (compactMatch && compactName == compactNeedle) -> 0
            name.startsWith(needle) -> 1
            compactMatch && compactName.startsWith(compactNeedle) -> 2
            name.contains(needle) -> 3
            tokens.size > 1 && tokens.all { token -> words.any { it.startsWith(token) } } -> 4
            // Providers can match aliases and transliterations absent from the display title.
            else -> PROVIDER_MATCH
        }
    }

    private companion object {
        const val PROVIDER_MATCH = 5
        val RELEVANCE_PENALTIES = listOf(0, 2, 2, 5, 6, 7)
    }
}
