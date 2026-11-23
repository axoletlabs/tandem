package com.imluckii.cinepair.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * One resume point. [episode] is null for a film, and [key] names the exact thing that was
 * playing so the Home rail can reopen the right episode.
 */
@Serializable
@androidx.compose.runtime.Immutable
data class ContinueItem(
    val item: MediaItem,
    val episode: Episode? = null,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val at: Long = 0,
) {
    val key: String get() = progressKey(item.id, episode)
    val fraction: Float
        get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
}

/** "Watched" keys are per episode on a series and per film otherwise. */
fun progressKey(mediaId: String, episode: Episode?): String =
    if (episode == null || episode.season <= 0) "$mediaId|movie"
    else "$mediaId|S${episode.season}E${episode.episode}"

/**
 * Local library, watched marks and resume points, stored as JSON in SharedPreferences.
 *
 * Phase A keeps this on the phone only; Phase B mirrors it through the Stremio account. The store
 * is deliberately small and synchronous (a few kilobytes) so the UI can ask for a rail without a
 * spinner, while the actual write happens on the caller's IO coroutine.
 */
class LibraryStore(context: Context) {
    private val preferences = context.getSharedPreferences("cinepair.library", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    fun library(): List<MediaItem> = readList(KEY_LIBRARY, emptyList())

    fun isInLibrary(id: String): Boolean = library().any { it.id == id }

    fun toggleLibrary(item: MediaItem): List<MediaItem> {
        val current = library()
        val next = if (current.any { it.id == item.id }) {
            current.filterNot { it.id == item.id }
        } else {
            (listOf(item.copy(videos = item.videos.take(1))) + current).take(MAX_LIBRARY)
        }
        writeList(KEY_LIBRARY, next)
        return next
    }

    fun watched(): Set<String> = readList<String>(KEY_WATCHED, emptyList()).toSet()

    /** All watched keys for one title, e.g. every episode of a series. */
    fun watchedKeysFor(id: String): Set<String> =
        watched().filterTo(LinkedHashSet()) { it.startsWith("$id|") }

    /**
     * Replaces the whole local mirror after a Stremio account pull. The library, watched set and
     * resume points always travel together: a half-applied sync would leave a show marked
     * watched with no way to reach it.
     */
    fun replaceAll(
        library: List<MediaItem>,
        watched: Set<String>,
        progress: List<ContinueItem>,
    ) {
        writeList(KEY_LIBRARY, library.distinctBy { it.id }.take(MAX_LIBRARY))
        writeList(KEY_WATCHED, watched.take(MAX_WATCHED).toList())
        writeList(KEY_PROGRESS, progress.take(MAX_CONTINUE))
    }

    /** Drops a library row (a remote tombstone) while leaving watched marks alone. */
    fun removeFromLibrary(id: String): List<MediaItem> {
        val next = library().filterNot { it.id == id }
        writeList(KEY_LIBRARY, next)
        return next
    }

    /**
     * Minimal metadata for anything ever opened, so a watched mark or resume point created
     * before signing in can still be pushed as a real Stremio record (which needs a name).
     */
    fun remember(item: MediaItem) {
        if (item.id.isBlank()) return
        val next = (listOf(item.copy(videos = item.videos.take(1), cast = emptyList(), director = emptyList(), genres = emptyList())) +
            known().filterNot { it.id == item.id }).take(MAX_KNOWN)
        writeList(KEY_KNOWN, next)
    }

    fun known(): List<MediaItem> = readList(KEY_KNOWN, emptyList())

    fun knownItem(id: String): MediaItem? = known().firstOrNull { it.id == id }

    fun toggleWatched(key: String): Set<String> {
        val current = watched().toMutableSet()
        if (!current.add(key)) current.remove(key)
        writeList(KEY_WATCHED, current.toList().take(MAX_WATCHED))
        return current
    }

    fun markWatched(key: String): Set<String> {
        val current = watched().toMutableSet()
        if (!current.add(key)) return current
        writeList(KEY_WATCHED, current.toList().take(MAX_WATCHED))
        return current
    }

    /** Adds marks discovered on the Stremio account without unmarking anything local. */
    fun addWatched(keys: Collection<String>): Set<String> {
        if (keys.isEmpty()) return watched()
        val current = watched().toMutableSet()
        val added = keys.filter { current.add(it) }
        if (added.isEmpty()) return current
        writeList(KEY_WATCHED, current.toList().take(MAX_WATCHED))
        return current
    }

    fun progress(): List<ContinueItem> = readList(KEY_PROGRESS, emptyList())

    fun entryFor(mediaId: String, episode: Episode?): ContinueItem? {
        val key = progressKey(mediaId, episode)
        return progress().firstOrNull { it.key == key }
    }

    /** The source that last started successfully for this title/episode, if any. */
    fun lastSource(key: String): String? = sourceMemory()[key]

    fun rememberSource(key: String, sourceKey: String?) {
        if (key.isBlank() || sourceKey.isNullOrBlank()) return
        val current = sourceMemory()
        if (current[key] == sourceKey) return
        val next = (current + (key to sourceKey)).entries
            .toList()
            .takeLast(MAX_SOURCE_MEMORY)
            .associate { it.key to it.value }
        runCatching {
            preferences.edit()
                .putString(KEY_SOURCES, json.encodeToString(next))
                .apply()
        }
    }

    private fun sourceMemory(): Map<String, String> {
        val raw = preferences.getString(KEY_SOURCES, null) ?: return emptyMap()
        return runCatching { json.decodeFromString<Map<String, String>>(raw) }.getOrDefault(emptyMap())
    }

    fun saveProgress(
        item: MediaItem,
        episode: Episode?,
        positionMs: Long,
        durationMs: Long,
    ): List<ContinueItem> {
        val key = progressKey(item.id, episode)
        val rest = progress().filterNot { it.key == key }
        val finished = durationMs > 0 && positionMs >= durationMs - FINISH_GRACE_MS
        val keep = !finished && positionMs >= MIN_RESUME_MS
        val next = if (!keep) {
            rest
        } else {
            (listOf(
                ContinueItem(
                    item = item.copy(videos = item.videos.take(1)),
                    episode = episode,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    at = System.currentTimeMillis(),
                ),
            ) + rest).take(MAX_CONTINUE)
        }
        writeList(KEY_PROGRESS, next)
        return next
    }

    fun removeProgress(key: String): List<ContinueItem> {
        val next = progress().filterNot { it.key == key }
        writeList(KEY_PROGRESS, next)
        return next
    }

    fun continueWatching(): List<ContinueItem> =
        progress().filter { it.fraction < 0.95f }.sortedByDescending { it.at }.take(MAX_RAIL)

    private inline fun <reified T> readList(key: String, fallback: List<T>): List<T> {
        val raw = preferences.getString(key, null) ?: return fallback
        return runCatching {
            json.decodeFromString<List<T>>(raw)
        }.getOrDefault(fallback)
    }

    private inline fun <reified T> writeList(key: String, value: List<T>) {
        runCatching {
            preferences.edit().putString(key, json.encodeToString(value)).apply()
        }
    }

    private companion object {
        const val KEY_LIBRARY = "library"
        const val KEY_WATCHED = "watched"
        const val KEY_PROGRESS = "progress"
        const val KEY_KNOWN = "known"
        const val KEY_SOURCES = "sources"
        const val MAX_LIBRARY = 120
        const val MAX_WATCHED = 4000
        const val MAX_CONTINUE = 40
        const val MAX_RAIL = 12
        const val MAX_KNOWN = 400
        const val MAX_SOURCE_MEMORY = 200

        /** Below this a "resume" would just replay the opening titles. */
        const val MIN_RESUME_MS = 15_000L

        /** Within this of the end the title counts as finished, not as a resume point. */
        const val FINISH_GRACE_MS = 20_000L
    }
}
