package com.imluckii.cinepair.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Bridges Cinepair's on-device mirror to the Stremio `libraryItem` collection.
 *
 * The Stremio account owns the library: signing in pulls the same records the Stremio apps use,
 * and every local change is written back with `datastorePut`. There is no Cinepair account and no
 * second library. Without an account [LibraryStore] is simply the only copy.
 *
 * A record carries three things at once: shelf membership (`removed`), watched state
 * (`flaggedWatched` for a film, the watched bitfield for episodes) and the resume point
 * (`timeOffset` / `duration` / `video_id`). Pull merges them in one pass so a title cannot end up
 * on the shelf with its resume point missing.
 */
internal class StremioSync(
    private val client: StremioAccountClient,
    private val store: LibraryStore,
) {
    private val mutex = Mutex()

    /** Last record seen for each id; pushes patch it instead of dropping fields we never read. */
    private val remote = HashMap<String, StremioLibraryItem>()

    data class MergeResult(
        val library: List<MediaItem>,
        val watched: Set<String>,
        val progress: List<ContinueItem>,
    )

    /** Pulls the account library and applies it to the local mirror. */
    suspend fun pull(account: StremioAccount): MergeResult = mutex.withLock {
        val records = client.libraryItems(account)
        records.forEach { remote[it.id] = it }

        val library = withContext(Dispatchers.IO) { store.library() }
            .associateBy { it.id }
            .toMutableMap()
        val watched = withContext(Dispatchers.IO) { store.watched() }
            .toMutableSet()
        val progress = withContext(Dispatchers.IO) { store.progress() }
            .associateBy { it.key }
            .toMutableMap()

        for (record in records) {
            val mediaId = record.id
            if (record.removed && !record.temp) {
                library.remove(mediaId)
                watched.removeAll { it.startsWith("$mediaId|") }
                progress.keys.filter { it.startsWith("$mediaId|") }.forEach { progress.remove(it) }
                continue
            }

            if (record.inLibrary) {
                val existing = library[mediaId]
                library[mediaId] = (existing ?: record.toMediaItem()).copy(
                    name = record.name.ifBlank { existing?.name ?: mediaId },
                    type = if (record.type == "series") "series" else (existing?.type ?: "movie"),
                    poster = record.poster ?: existing?.poster,
                )
                if (record.state.flaggedWatched > 0) watched.add("$mediaId|movie")
            }

            val state = record.state
            val key = watchedKeyForVideoId(mediaId, state.videoId)
            val remoteAt = parseInstantMillis(state.lastWatched)
            val existing = progress[key]
            if (state.timeOffset > 0 && state.duration > 0) {
                if (existing == null || existing.at < (remoteAt ?: 0L)) {
                    val episode = episodeForVideoId(mediaId, state.videoId) ?: existing?.episode
                    val item = existing?.item
                        ?: library[mediaId]
                        ?: MediaItem(
                            id = mediaId,
                            name = record.name.ifBlank { mediaId },
                            type = if (record.type == "series") "series" else "movie",
                            poster = record.poster,
                        )
                    progress[key] = ContinueItem(
                        item = item,
                        episode = episode,
                        positionMs = state.timeOffset,
                        durationMs = state.duration,
                        at = remoteAt ?: System.currentTimeMillis(),
                    )
                }
            } else if (state.timeOffset == 0L && record.state.flaggedWatched > 0) {
                progress.remove(key)
            }
        }

        val merged = MergeResult(
            library = library.values.toList(),
            watched = watched,
            progress = progress.values.toList(),
        )
        withContext(Dispatchers.IO) {
            store.replaceAll(merged.library, merged.watched, merged.progress)
        }
        merged
    }

    /**
     * Writes one title back. [inLibrary] null means "leave membership alone", [progress] null
     * means "leave the resume point alone"; [clearProgress] explicitly removes it.
     */
    suspend fun pushItem(
        account: StremioAccount,
        item: MediaItem,
        inLibrary: Boolean? = null,
        progress: ContinueItem? = null,
        clearProgress: Boolean = false,
        removed: Boolean = false,
    ) = mutex.withLock {
        if (item.id.isBlank()) return@withLock
        val watched = withContext(Dispatchers.IO) { store.watchedKeysFor(item.id) }
        val record = build(item, inLibrary, progress, clearProgress, removed, watched)
        remote[item.id] = record
        client.pushLibraryItems(account, listOf(record))
    }

    /**
     * Pushes everything the local mirror knows that the account does not: the first sign-in with
     * marks made in 0.1.7, and any state created while the network was away.
     */
    suspend fun pushAll(
        account: StremioAccount,
        known: (String) -> MediaItem?,
    ): Int = mutex.withLock {
        val library = withContext(Dispatchers.IO) { store.library() }
        val watched = withContext(Dispatchers.IO) { store.watched() }
        val progress = withContext(Dispatchers.IO) { store.progress() }

        val records = LinkedHashMap<String, StremioLibraryItem>()
        for (item in library) {
            val entry = progress.firstOrNull { it.item.id == item.id && it.key.startsWith("${item.id}|") }
            records[item.id] = build(item, true, entry, false, false, watched.forId(item.id))
        }
        for (entry in progress) {
            if (records.containsKey(entry.item.id)) continue
            records[entry.item.id] = build(
                entry.item, null, entry, false, false, watched.forId(entry.item.id),
            )
        }
        for (id in watched.map { it.substringBefore('|') }.distinct()) {
            if (records.containsKey(id)) continue
            val item = known(id) ?: continue
            records[id] = build(item, null, null, false, false, watched.forId(id))
        }

        val changed = records.values.filter { record -> !same(record, remote[record.id]) }
        if (changed.isNotEmpty()) client.pushLibraryItems(account, changed)
        changed.forEach { remote[it.id] = it }
        changed.size
    }

    /**
     * Episodes the account already marks watched for [item], decoded against its own video list.
     * Stremio stores watched episodes as a bitfield; the list is the only way to align it.
     */
    suspend fun watchedFromRemote(item: MediaItem): Set<String> {
        val record = mutex.withLock { remote[item.id] } ?: return emptySet()
        val serialized = record.state.watched ?: return emptySet()
        val videos = item.videos
        if (videos.isEmpty()) return emptySet()
        return WatchedBitfield.decode(serialized, videos.map { it.id })
            .mapTo(LinkedHashSet()) { watchedKeyForVideoId(item.id, it) }
    }

    /** The next sign-in must not resurrect this account's records. */
    suspend fun forget() = mutex.withLock {
        remote.clear()
    }

    private fun build(
        item: MediaItem,
        inLibrary: Boolean?,
        progress: ContinueItem?,
        clearProgress: Boolean,
        removed: Boolean,
        watchedKeys: Set<String>,
    ): StremioLibraryItem {
        val base = remote[item.id]
        val now = StremioLibraryItem.now()
        var state = base?.state ?: StremioLibraryState()
        if (progress != null) {
            state = state.copy(
                timeOffset = progress.positionMs.coerceAtLeast(0),
                duration = progress.durationMs.coerceAtLeast(0),
                videoId = progress.episode?.id,
                timeWatched = maxOf(state.timeWatched, progress.positionMs.coerceAtLeast(0)),
                lastWatched = java.time.Instant
                    .ofEpochMilli(if (progress.at > 0) progress.at else System.currentTimeMillis())
                    .toString(),
            )
        }
        if (clearProgress) {
            state = state.copy(timeOffset = 0, videoId = null)
        }
        if ("${item.id}|movie" in watchedKeys) {
            state = state.copy(
                flaggedWatched = maxOf(1, state.flaggedWatched),
                timesWatched = maxOf(1, state.timesWatched),
            )
        } else if (item.type != "series") {
            state = state.copy(flaggedWatched = 0)
        }
        if (item.type == "series" && item.videos.isNotEmpty()) {
            val ids = watchedKeys.mapNotNullTo(LinkedHashSet()) { key -> episodeIdForWatchedKey(item.id, key) }
            WatchedBitfield.encode(item.videos.map { it.id }, ids)?.let { state = state.copy(watched = it) }
        }

        val isRemoved = removed || inLibrary == false
        val onShelf = when {
            isRemoved -> false
            inLibrary == true -> true
            else -> base?.inLibrary ?: false
        }
        val temp = when {
            isRemoved -> false
            inLibrary == true -> false
            inLibrary == false -> false
            else -> base?.temp ?: !onShelf
        }
        return StremioLibraryItem(
            id = item.id,
            name = item.name.ifBlank { base?.name ?: item.id },
            type = if (item.type == "series") "series" else "movie",
            poster = item.poster ?: base?.poster,
            posterShape = base?.posterShape ?: "poster",
            removed = isRemoved,
            temp = temp,
            ctime = base?.ctime ?: now,
            mtime = now,
            state = state,
            behaviorHints = base?.behaviorHints,
        )
    }

    private fun episodeIdForWatchedKey(mediaId: String, key: String): String? {
        val suffix = key.substringAfter("$mediaId|", "")
        if (!suffix.startsWith("S")) return null
        val season = suffix.substringAfter('S').substringBefore('E').toIntOrNull() ?: return null
        val episode = suffix.substringAfter('E').toIntOrNull() ?: return null
        return "$mediaId:$season:$episode"
    }

    private fun Set<String>.forId(id: String): Set<String> =
        filterTo(LinkedHashSet()) { it.startsWith("$id|") }

    private fun same(candidate: StremioLibraryItem, current: StremioLibraryItem?): Boolean {
        if (current == null) return false
        return candidate.copy(mtime = "", ctime = null) == current.copy(mtime = "", ctime = null)
    }
}
