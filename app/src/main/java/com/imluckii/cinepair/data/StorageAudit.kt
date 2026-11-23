package com.imluckii.cinepair.data

import android.content.Context
import java.io.File
import okhttp3.Cache

/** One on-disk bucket the app owns; [id] is what Clear passes back. */
data class StorageBucket(
    val id: String,
    val label: String,
    val detail: String,
    val bytes: Long,
)

/**
 * Sizes and clearing for every cache Cinepair owns.
 *
 * The 2 GB report came from the built-in engine, which kept its torrent folder for the whole
 * process; artwork, addon JSON and the HTTP cache add up to tens of megabytes at most. Each
 * bucket is measured and cleared separately so Settings can show the real split.
 */
class StorageAudit(
    private val context: Context,
    private val httpCache: Cache?,
) {

    fun scan(): List<StorageBucket> = listOf(
        bucket(ENGINE, "Torrent downloads", "Kept so a restart or rejoin does not download again, up to about 4 GB, oldest dropped first", "standalone"),
        bucket(IMAGES, "Artwork", "Posters and stills from the image CDNs", "image_cache"),
        bucket(CATALOGS, "Catalogs", "Saved addon responses and details", "addons"),
        bucket(HTTP, "Network cache", "Temporary HTTP responses", "http"),
        bucket(UPDATES, "App updates", "Downloaded update APKs", "updates"),
    )

    fun clear(id: String) {
        when (id) {
            ENGINE -> delete(File(cacheDir(), "standalone"))
            IMAGES -> delete(File(cacheDir(), "image_cache"))
            CATALOGS -> delete(File(cacheDir(), "addons"))
            HTTP -> {
                runCatching { httpCache?.evictAll() }
                delete(File(cacheDir(), "http"))
            }
            UPDATES -> delete(File(cacheDir(), "updates"))
        }
    }

    private fun bucket(id: String, label: String, detail: String, folder: String) =
        StorageBucket(id, label, detail, size(File(cacheDir(), folder)))

    private fun cacheDir(): File = context.cacheDir

    private fun size(root: File): Long {
        if (!root.exists()) return 0L
        return runCatching {
            root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }.getOrDefault(0L)
    }

    private fun delete(root: File) {
        if (!root.exists()) return
        runCatching { root.deleteRecursively() }
    }

    companion object {
        const val ENGINE = "engine"
        const val IMAGES = "images"
        const val CATALOGS = "catalogs"
        const val HTTP = "http"
        const val UPDATES = "updates"

        fun format(bytes: Long): String = when {
            bytes >= 1_000_000_000L -> "%.1f GB".format(bytes / 1_000_000_000.0)
            bytes >= 1_000_000L -> "%.1f MB".format(bytes / 1_000_000.0)
            bytes >= 1_000L -> "%.0f KB".format(bytes / 1_000.0)
            else -> "$bytes B"
        }
    }
}
