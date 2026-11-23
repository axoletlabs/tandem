package com.imluckii.cinepair.data

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * Decides which source a person is most likely to want first, and which one an automatic start
 * should use.
 *
 * Addon order is not a quality order: Torrentio happens to list the biggest remux first, which is
 * also the slowest thing to buffer. A direct (debrid) URL needs no torrent at all, so it wins; then
 * a cached torrent, then peer count, then a resolution that starts quickly. The last source that
 * actually worked for this title is tried first, because it is the one already on disk.
 */
internal object SourceRanking {

    /** A stable identity for "remember the last good pick". */
    fun key(source: StreamOption): String? = when {
        !source.infoHash.isNullOrBlank() -> "${source.infoHash}/${source.fileIdx ?: -1}"
        !source.url.isNullOrBlank() -> "url:${source.url}"
        else -> null
    }

    fun rank(sources: List<StreamOption>, preferred: String? = null): List<StreamOption> {
        if (sources.size < 2) return sources
        val parsed = sources.associateWith {
            ReleaseInfoParser.parse(it.name, it.title, it.description)
        }
        return sources.sortedWith(
            compareByDescending<StreamOption> { preferred != null && key(it) == preferred }
                .thenByDescending { !it.url.isNullOrBlank() }
                .thenByDescending { cached(it) }
                .thenByDescending { parsed[it]?.seeders ?: 0 }
                .thenByDescending { qualityScore(parsed[it]?.quality) }
                .thenBy { sizeBytes(parsed[it]?.size) },
        )
    }

    private fun cached(source: StreamOption): Boolean {
        val value = source.behaviorHints?.get("cached") as? JsonPrimitive ?: return false
        return value.booleanOrNull == true
    }

    private fun qualityScore(quality: String?): Int = when (quality) {
        "1080p" -> 5
        "720p" -> 4
        null -> 3
        "480p" -> 2
        "4K" -> 1
        "CAM" -> 0
        else -> 3
    }

    /** Smaller files start sooner; an unknown size is neither a reason to pick nor to skip. */
    private fun sizeBytes(size: String?): Long {
        val match = SIZE.find(size ?: return Long.MAX_VALUE) ?: return Long.MAX_VALUE
        val amount = match.groupValues[1].toDoubleOrNull() ?: return Long.MAX_VALUE
        val multiplier = if (match.groupValues[2].startsWith("G", true)) 1_000_000_000.0 else 1_000_000.0
        return (amount * multiplier).toLong()
    }

    private val SIZE = Regex("""(\d+(?:\.\d+)?)\s*(GB|MB)""", RegexOption.IGNORE_CASE)
}
