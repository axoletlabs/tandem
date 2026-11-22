package com.imluckii.watchparty.engine

import java.io.IOException

/** A failure that the UI can show verbatim. */
class EngineException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** One entry from a torrent's file list, with the torrent-wide index preserved. */
internal data class TorrentFileEntry(
    val index: Int,
    val name: String,
    val path: String,
    val length: Long,
    val isPad: Boolean = false,
)

/**
 * Picks the file a player should open. An explicit addon index always wins; a missing index is
 * resolved to the largest plausible video instead of silently becoming file 0.
 */
internal object FileSelection {

    private val VIDEO_EXTENSIONS = setOf(
        "mkv", "mp4", "m4v", "avi", "mov", "webm", "ts", "m2ts", "mts",
        "mpg", "mpeg", "wmv", "flv", "ogv", "divx", "vob",
    )

    fun pick(
        files: List<TorrentFileEntry>,
        requested: Int? = null,
        requestedName: String? = null,
        guessed: Int? = null,
    ): Int? {
        if (files.isEmpty()) return null

        requested?.let { index ->
            files.firstOrNull { it.index == index && it.length > 0 && !it.isPad }?.let {
                return it.index
            }
        }
        guessed?.let { index ->
            files.firstOrNull { it.index == index && it.length > 0 && !it.isPad }?.let {
                return it.index
            }
        }

        val cleanedName = requestedName?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanedName != null) {
            val needle = cleanedName.lowercase()
            val exact = files.filter {
                it.length > 0 && !it.isPad && (
                    it.name.equals(cleanedName, ignoreCase = true) ||
                        it.path.equals(cleanedName, ignoreCase = true) ||
                        baseName(it.path).equals(cleanedName, ignoreCase = true)
                    )
            }
            exact.maxByOrNull { it.length }?.let { return it.index }

            if (needle.length >= 3) {
                files.filter {
                    it.length > 0 && !it.isPad &&
                        (it.name.lowercase().contains(needle) || it.path.lowercase().contains(needle))
                }.maxByOrNull { it.length }?.let { return it.index }
            }
        }

        val candidates = files.filter { it.length > 0 && !it.isPad }
        if (candidates.isEmpty()) return null

        val videos = candidates.filter { isVideo(it.path) || isVideo(it.name) }
        val preferred = videos.filterNot { looksLikeSample(it.path) }
        val pool = when {
            preferred.isNotEmpty() -> preferred
            videos.isNotEmpty() -> videos
            else -> candidates
        }
        return pool.maxByOrNull { it.length }?.index
    }

    fun isVideo(name: String): Boolean {
        val extension = name.substringAfterLast('.', "").lowercase()
        return extension in VIDEO_EXTENSIONS
    }

    private fun looksLikeSample(path: String): Boolean {
        val lower = path.lowercase()
        return lower.contains("sample") || lower.contains("trailer")
    }

    private fun baseName(path: String): String =
        path.substringAfterLast('/').substringAfterLast('\\')
}
