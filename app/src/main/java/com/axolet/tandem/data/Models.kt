package com.axolet.tandem.data

import androidx.compose.runtime.Immutable

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
@Immutable
data class MediaItem(
    val id: String,
    val name: String,
    val type: String = "movie",
    val poster: String? = null,
    val background: String? = null,
    val description: String? = null,
    val releaseInfo: String? = null,
    val imdbRating: String? = null,
    val runtime: String? = null,
    val genres: List<String> = emptyList(),
    val cast: List<String> = emptyList(),
    val director: List<String> = emptyList(),
    /** First YouTube trailer ID, also stored in older library and catalog entries. */
    val trailer: String? = null,
    val videos: List<Episode> = emptyList(),
    val alternateTrailers: List<String> = emptyList(),
    val logo: String? = null,
)

@Serializable
@Immutable
data class Episode(
    val id: String,
    val title: String = "",
    val season: Int = 0,
    val episode: Int = 0,
    val overview: String? = null,
    val thumbnail: String? = null,
    val released: String? = null,
)

@Serializable
@Immutable
data class StreamOption(
    val name: String = "Source",
    val title: String = "",
    val description: String? = null,
    val infoHash: String? = null,
    val fileIdx: Int? = null,
    val url: String? = null,
    val sources: List<String> = emptyList(),
    val behaviorHints: JsonObject? = null,
)

@Immutable
data class CatalogRail(
    val key: String,
    val title: String,
    val type: String,
    val items: List<MediaItem> = emptyList(),
    val error: String? = null,
    val loading: Boolean = false,
)

/**
 * One subtitle an addon offers for the current title. [id] is the URL, so the same pick is
 * stable across a re-prepare; [addon] names the source in the track sheet.
 */
@Immutable
data class SubtitleOption(
    val id: String,
    val url: String,
    val lang: String,
    val addon: String = "",
)
