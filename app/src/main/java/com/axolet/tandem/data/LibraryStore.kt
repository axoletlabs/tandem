package com.axolet.tandem.data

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

internal data class ContinueWatchingSnapshot(
    val rail: List<ContinueItem> = emptyList(),
    val inProgressIds: Set<String> = emptySet(),
    val entriesByTitle: Map<String, ContinueItem> = emptyMap(),
)

internal fun continueWatchingSnapshot(
    progress: List<ContinueItem>,
    dismissed: Set<String>,
    railLimit: Int,
): ContinueWatchingSnapshot {
    val unfinished = progress.filter { it.fraction < 0.95f }
    val entries = unfinished.sortedByDescending { it.at }
        .distinctBy { it.item.id }
        .filterNot { it.key in dismissed }
    return ContinueWatchingSnapshot(
        rail = entries.take(railLimit),
        inProgressIds = unfinished.mapTo(HashSet()) { it.item.id },
        entriesByTitle = entries.associateBy { it.item.id },
    )
}

/**
 * Local library, watched marks and resume points, stored as JSON in SharedPreferences.
 *
 * The shelf is the on-device source of truth: a signed-in account mirrors it through
 * [StremioSync], and a phone-only library simply never syncs. The store is deliberately small
 * and synchronous (a few kilobytes) so the UI can ask for a rail without a spinner, while the
 * actual write happens on the caller's IO coroutine.
 */
class LibraryStore(context: Context) {
    private val preferences = context.getSharedPreferences("tandem.library", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    fun library(): List<MediaItem> = readList(KEY_LIBRARY, emptyList())

    fun isInLibrary(id: String): Boolean = library().any { it.id == id }

    /** Changes shelf membership independently of watched marks and resume points. */
    fun changeLibraryMembership(item: MediaItem, inLibrary: Boolean?): List<MediaItem> {
        val current = library()
        val saved = current.any { it.id == item.id }
        val shouldSave = inLibrary ?: !saved
        if (saved == shouldSave) return current
        val next = if (shouldSave) {
            (listOf(item.copy(videos = item.videos.take(1))) + current).take(MAX_LIBRARY)
        } else {
            current.filterNot { it.id == item.id }
        }
        writeList(KEY_LIBRARY, next)
        return next
    }

    /**
     * The full ordered episode id list for a series the user has opened. Stremio stores watched
     * episodes as a bitfield whose bits line up with this list, so a push built from a one-episode
     * library copy would be meaningless. Persisting ids (not episodes) keeps the cost tiny.
     */
    fun rememberEpisodes(id: String, videos: List<Episode>) {
        val ids = videos.map { it.id }.filter { it.isNotBlank() }
        if (id.isBlank() || ids.size < 2) return
        val current = episodeIds()
        if (current[id] == ids) return
        val next = (current.toMutableMap().apply { this[id] = ids }).entries
            .toList()
            .takeLast(MAX_EPISODE_SERIES)
            .associate { it.key to it.value }
        writeJson(KEY_EPISODES, next)
    }

    fun episodeIdsFor(id: String): List<String> = episodeIds()[id].orEmpty()

    /** Every remembered episode list, read once when a full sync needs them all. */
    fun allEpisodeIds(): Map<String, List<String>> = episodeIds()

    private fun episodeIds(): Map<String, List<String>> {
        val raw = preferences.getString(KEY_EPISODES, null) ?: return emptyMap()
        return runCatching {
            json.decodeFromString<Map<String, List<String>>>(raw)
        }.getOrDefault(emptyMap())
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
        writeList(KEY_PROGRESS, progress.sortedByDescending { it.at }.take(MAX_CONTINUE))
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
        if (keep) {
            val dismissed = dismissedContinueWatching()
            if (key in dismissed) writeDismissedContinueWatching(dismissed - key)
        }
        return next
    }

    fun finishProgress(key: String) {
        val progress = progress()
        val title = key.substringBeforeLast('|')
        val next = progress.filterNot { it.key == key }
        val newest = progress.filter { it.item.id == title && it.fraction < 0.95f }.maxByOrNull { it.at }
        if (newest?.key == key) {
            // Keep individual episode offsets, but finishing the latest episode ends this card.
            val olderKeys = next.asSequence().filter { it.item.id == title }.map { it.key }
            writeDismissedContinueWatching(dismissedContinueWatching() + olderKeys)
        }
        writeList(KEY_PROGRESS, next)
    }

    /** Hides this card on this device while keeping its resume point and account state. */
    fun dismissContinueWatching(key: String) {
        val dismissed = dismissedContinueWatching()
        if (key !in dismissed) writeDismissedContinueWatching(dismissed + key)
    }

    internal fun continueWatching(): ContinueWatchingSnapshot =
        continueWatchingSnapshot(progress(), dismissedContinueWatching(), MAX_RAIL)

    private fun dismissedContinueWatching(): Set<String> =
        preferences.getStringSet(KEY_DISMISSED, emptySet()).orEmpty()

    private fun writeDismissedContinueWatching(keys: Set<String>) {
        preferences.edit().putStringSet(KEY_DISMISSED, keys).apply()
    }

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

    private inline fun <reified T> writeJson(key: String, value: T) {
        runCatching {
            preferences.edit().putString(key, json.encodeToString(value)).apply()
        }
    }

    private companion object {
        const val KEY_LIBRARY = "library"
        const val KEY_WATCHED = "watched"
        const val KEY_PROGRESS = "progress"
        const val KEY_DISMISSED = "dismissed_continue_watching"
        const val KEY_KNOWN = "known"
        const val KEY_SOURCES = "sources"
        const val KEY_EPISODES = "episodes"

        /**
         * A Stremio shelf can hold thousands of titles, and silently cutting it at a small number
         * made the account look shorter than it is. A thousand keeps the whole realistic library.
         */
        const val MAX_LIBRARY = 1000
        const val MAX_WATCHED = 6000
        const val MAX_CONTINUE = 60
        const val MAX_RAIL = 12
        const val MAX_KNOWN = 600
        const val MAX_SOURCE_MEMORY = 200
        const val MAX_EPISODE_SERIES = 60

        /** Below this a "resume" would just replay the opening titles. */
        const val MIN_RESUME_MS = 15_000L

        /** Within this of the end the title counts as finished, not as a resume point. */
        const val FINISH_GRACE_MS = 20_000L
    }
}
