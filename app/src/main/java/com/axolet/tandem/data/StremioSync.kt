package com.axolet.tandem.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Bridges Tandem's on-device shelf to the Stremio `libraryItem` collection.
 *
 * The Stremio account can own the library: signing in pulls the same records the Stremio apps
 * use, and every local change is written back with `datastorePut`. With the source set to this
 * phone [LibraryStore] is simply the only copy and none of this runs.
 *
 * A record carries three things at once: shelf membership (`removed`), watched state
 * (`flaggedWatched` for a film, the watched bitfield for episodes) and the resume point
 * (`timeOffset` / `duration` / `video_id`). Pull merges them in one pass so a title cannot end up
 * on the shelf with its resume point missing.
 *
 * Two merge modes: [pull] with `keepLocal = false` is the routine pull, where the account wins
 * (an unwatch or a tombstone from another device lands here). `keepLocal = true` is the first
 * sync after signing in or switching back to the account, where anything this phone recorded
 * while signed out must survive and be uploaded, not be erased by the account.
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
    ) {
        val titles: Int get() = library.size
        val watchedTitles: Int get() = watched.mapTo(HashSet()) { it.substringBefore('|') }.size
    }

    /**
     * Pulls the account library and applies it to the local shelf. [keepLocal] keeps marks and
     * resume points this phone made that the account does not have yet; routine pulls let the
     * account be the authority so an unwatch on another device propagates.
     */
    suspend fun pull(account: StremioAccount, keepLocal: Boolean = false): MergeResult = mutex.withLock {
        val records = client.libraryItems(account)
        records.forEach { remote[it.id] = it }

        val localLibrary = withContext(Dispatchers.IO) { store.library() }
        val localWatched = withContext(Dispatchers.IO) { store.watched() }
        val localProgress = withContext(Dispatchers.IO) { store.progress() }
        val episodeIds = withContext(Dispatchers.IO) { store.allEpisodeIds() }
        val localIds = localLibrary.mapTo(HashSet()) { it.id }

        val library = LinkedHashMap<String, MediaItem>()
        // Titles the account added since the last pull land newest-first; a title already here
        // keeps the place it had, so the grid does not reshuffle on every sync.
        records.filter { it.inLibrary && it.id !in localIds }
            .sortedByDescending { addedAtMillis(it) }
            .forEach { library[it.id] = it.toMediaItem() }
        localLibrary.forEach { library[it.id] = it }

        val touched = HashSet<String>()
        val watched = LinkedHashSet<String>()
        if (keepLocal) watched.addAll(localWatched)

        for (record in records) {
            val mediaId = record.id
            touched += mediaId
            val state = record.state
            if (record.removed && !record.temp) {
                library.remove(mediaId)
                watched.removeAll { key -> key.startsWith("$mediaId|") }
                continue
            }

            if (record.inLibrary) {
                val existing = library[mediaId]
                library[mediaId] = (existing ?: record.toMediaItem()).copy(
                    name = record.name.ifBlank { existing?.name ?: mediaId },
                    type = if (record.type == "series") "series" else (existing?.type ?: "movie"),
                    poster = record.poster ?: existing?.poster,
                )
            }

            val titleKey = progressKey(mediaId, null)
            if (record.type == "series") {
                val ids = episodeIds[mediaId].orEmpty()
                if (ids.isNotEmpty() && (!keepLocal || state.watched != null)) {
                    val decoded = state.watched
                        ?.let { serialized -> WatchedBitfield.decode(serialized, ids) }
                        .orEmpty()
                        .mapTo(LinkedHashSet()) { videoId -> watchedKeyForVideoId(mediaId, videoId) }
                    // A first-sign-in pull unions: an episode marked here while signed out must
                    // survive long enough for pushAll to upload it. Routine pulls let the
                    // account's bitfield win, so an unwatch on another device propagates.
                    if (!keepLocal) watched.removeAll { key -> key != titleKey && key.startsWith("$mediaId|") }
                    watched.addAll(decoded)
                }
            }
            if (state.flaggedWatched > 0) {
                watched.add(titleKey)
            } else if (!keepLocal) {
                watched.remove(titleKey)
            }
        }

        // Marks for a title the account has no record of were made on this phone and are pending
        // upload, so they stay. Routine pulls do not resurrect marks the account dropped.
        if (!keepLocal) {
            localWatched.filterTo(watched) { key -> key.substringBefore('|') !in touched }
        }

        val progress = LinkedHashMap<String, ContinueItem>()
        for (record in records) {
            if (record.removed && !record.temp) continue
            val state = record.state
            if (state.timeOffset <= 0 || state.duration <= 0) continue
            val key = watchedKeyForVideoId(record.id, state.videoId)
            val existing = localProgress.firstOrNull { it.key == key }
            val remoteAt = maxOf(
                parseInstantMillis(state.lastWatched) ?: 0L,
                parseInstantMillis(record.mtime) ?: 0L,
            )
            if (keepLocal && existing != null && existing.at >= remoteAt) {
                progress[key] = existing
                continue
            }
            val item = library[record.id] ?: existing?.item ?: record.toMediaItem()
            progress[key] = ContinueItem(
                item = item,
                episode = episodeForVideoId(record.id, state.videoId) ?: existing?.episode,
                positionMs = state.timeOffset,
                durationMs = state.duration,
                at = remoteAt.takeIf { it > 0 } ?: System.currentTimeMillis(),
            )
        }
        // A resume point is one per title in Stremio. Routine pulls drop local points the account
        // no longer has; first-sign-in pulls keep them so they can be uploaded.
        for (entry in localProgress) {
            val id = entry.item.id
            val record = records.firstOrNull { it.id == id }
            val accountPoint = record != null && record.state.timeOffset > 0 &&
                watchedKeyForVideoId(id, record.state.videoId) == entry.key
            if (keepLocal || (id !in touched) || accountPoint) {
                progress.putIfAbsent(entry.key, entry)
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
        val episodes = withContext(Dispatchers.IO) { store.episodeIdsFor(item.id) }
        val record = build(item, inLibrary, progress, clearProgress, removed, watched, episodes)
        remote[item.id] = record
        client.pushLibraryItems(account, listOf(record))
    }

    /**
     * Pushes everything the local shelf knows that the account does not: the first sign-in with
     * marks made while signed out, and any state created while the network was away.
     */
    suspend fun pushAll(
        account: StremioAccount,
        known: (String) -> MediaItem?,
    ): Int = mutex.withLock {
        val library = withContext(Dispatchers.IO) { store.library() }
        val watched = withContext(Dispatchers.IO) { store.watched() }
        val progress = withContext(Dispatchers.IO) { store.progress() }
        val episodes = withContext(Dispatchers.IO) { store.allEpisodeIds() }

        val records = LinkedHashMap<String, StremioLibraryItem>()
        for (item in library) {
            val entry = progress.firstOrNull { it.item.id == item.id && it.key.startsWith("${item.id}|") }
            records[item.id] = build(
                item, true, entry, false, false, watched.forId(item.id), episodes[item.id].orEmpty(),
            )
        }
        for (entry in progress) {
            if (records.containsKey(entry.item.id)) continue
            records[entry.item.id] = build(
                entry.item, null, entry, false, false, watched.forId(entry.item.id),
                episodes[entry.item.id].orEmpty(),
            )
        }
        for (id in watched.map { it.substringBefore('|') }.distinct()) {
            if (records.containsKey(id)) continue
            val item = known(id) ?: continue
            records[id] = build(
                item, null, null, false, false, watched.forId(id), episodes[id].orEmpty(),
            )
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
        val ids = if (item.videos.size >= 2) {
            item.videos.map { it.id }
        } else {
            withContext(Dispatchers.IO) { store.episodeIdsFor(item.id) }
        }
        if (ids.isEmpty()) return emptySet()
        return WatchedBitfield.decode(serialized, ids)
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
        episodeIds: List<String>,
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
        } else {
            state = state.copy(flaggedWatched = 0)
        }
        if (item.type == "series") {
            // The bitfield is aligned to the full episode list. A library copy carries one
            // episode, so the remembered id list is what makes the bits mean anything.
            val videos = if (item.videos.size >= 2) item.videos.map { it.id } else episodeIds
            if (videos.isNotEmpty()) {
                val ids = watchedKeys.mapNotNullTo(LinkedHashSet()) { key -> episodeIdForWatchedKey(item.id, key) }
                WatchedBitfield.encode(videos, ids)?.let { state = state.copy(watched = it) }
            }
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

    private fun addedAtMillis(record: StremioLibraryItem): Long =
        parseInstantMillis(record.ctime) ?: parseInstantMillis(record.mtime) ?: 0L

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
