package com.axolet.tandem.data

import android.content.Context
import com.axolet.tandem.engine.TorrentStorage
import java.io.File
import okhttp3.Cache

data class StorageBucket(
    val id: String,
    val label: String,
    val detail: String,
    val bytes: Long,
    val protectedBytes: Long = 0,
) {
    val clearableBytes: Long get() = (bytes - protectedBytes).coerceAtLeast(0)
}

class StorageAudit(
    context: Context,
    private val httpCache: Cache,
    private val clearArtwork: () -> Unit,
) {
    private val root = context.cacheDir
    private val torrents = TorrentStorage(File(root, "standalone"))

    data class Snapshot(val buckets: List<StorageBucket>, val freeBytes: Long)

    fun maintain() {
        torrents.maintain()
        DiskCache(File(root, "addons")).trim()
    }

    fun scan(protectUpdate: Boolean): Snapshot {
        val playback = torrents.usage()
        val updates = size("updates")
        val buckets = listOf(
            StorageBucket(
                ENGINE,
                "Built-in player",
                if (playback.active > 0) "${format(playback.active)} in use" else "Video clears after playback",
                playback.active + playback.reclaimable,
                protectedBytes = playback.active,
            ),
            StorageBucket(IMAGES, "Artwork", "", size("image_cache")),
            StorageBucket(CATALOGS, "Catalogs", "", size("addons")),
            StorageBucket(HTTP, "Network cache", "", size("http")),
            StorageBucket(
                UPDATES, "App update", if (protectUpdate) "In progress" else "", updates,
                protectedBytes = if (protectUpdate) updates else 0,
            ),
        )
        return Snapshot(buckets, root.usableSpace)
    }

    fun clear(id: String): Boolean = when (id) {
        ENGINE -> torrents.clearUnused()
        IMAGES -> runCatching(clearArtwork).isSuccess
        CATALOGS -> File(root, "addons").deleteRecursively()
        HTTP -> runCatching { httpCache.evictAll() }.isSuccess
        else -> false
    }

    private fun size(folder: String): Long =
        File(root, folder).walkTopDown().filter { it.isFile }.sumOf { it.length() }

    companion object {
        const val ENGINE = "engine"
        const val IMAGES = "images"
        const val CATALOGS = "catalogs"
        const val HTTP = "http"
        const val UPDATES = "updates"
        const val ALL = "all"

        fun format(bytes: Long): String = when {
            bytes >= 1_000_000_000L -> "%.1f GB".format(bytes / 1_000_000_000.0)
            bytes >= 1_000_000L -> "%.1f MB".format(bytes / 1_000_000.0)
            bytes >= 1_000L -> "%.0f KB".format(bytes / 1_000.0)
            else -> "$bytes B"
        }
    }
}
