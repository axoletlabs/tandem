package com.axolet.tandem.data

import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * One record from the Stremio `libraryItem` collection, mirroring
 * `stremio-core/src/types/library/library_item.rs`. The server stores these verbatim, so the
 * field names (`_id`, `_mtime`, `video_id`) are part of the wire contract.
 */
@Serializable
data class StremioLibraryItem(
    @SerialName("_id") val id: String,
    val name: String = "",
    val type: String = "movie",
    val poster: String? = null,
    val posterShape: String = "poster",
    val removed: Boolean = false,
    val temp: Boolean = false,
    @SerialName("_ctime") val ctime: String? = null,
    @SerialName("_mtime") val mtime: String,
    val state: StremioLibraryState = StremioLibraryState(),
    val behaviorHints: JsonObject? = null,
) {
    /** Library rows only: a removed or temp record carries state, not a shelf entry. */
    val inLibrary: Boolean get() = !removed && !temp

    fun toMediaItem(): MediaItem = MediaItem(
        id = id,
        name = name.ifBlank { id },
        type = if (type == "series") "series" else "movie",
        poster = poster,
    )

    companion object {
        fun now(): String = java.time.Instant.now().toString()
    }
}

@Serializable
data class StremioLibraryState(
    val lastWatched: String? = null,
    val timeWatched: Long = 0,
    val timeOffset: Long = 0,
    val overallTimeWatched: Long = 0,
    val timesWatched: Int = 0,
    /** 1 for a film marked watched; series use [watched] instead. */
    val flaggedWatched: Int = 0,
    val duration: Long = 0,
    @SerialName("video_id") val videoId: String? = null,
    /** Serialized watched bitfield, see [WatchedBitfield]. */
    val watched: String? = null,
    @SerialName("last_vid_released") val lastVidReleased: String? = null,
    val noNotif: Boolean = false,
)

/**
 * Stremio's watched-episode bitfield, ported from `stremio-watched-bitfield`.
 *
 * Layout: `{anchorVideoId}:{bitLength}:{base64(zlib(bits))}`. Bit `i` is LSB-first within byte
 * `i / 8`; the anchor is the last set bit, which lets another client with a longer or shorter
 * episode list shift the buffer onto its own list.
 */
internal object WatchedBitfield {

    fun encode(videoIds: List<String>, watchedVideoIds: Set<String>): String? {
        if (videoIds.isEmpty()) return null
        val bits = BooleanArray(videoIds.size)
        var lastIndex = -1
        videoIds.forEachIndexed { index, id ->
            if (id in watchedVideoIds) {
                bits[index] = true
                lastIndex = index
            }
        }
        val length = if (lastIndex < 0) 1 else lastIndex + 1
        val bytes = ByteArray((length + 7) / 8)
        for (index in 0 until length) {
            if (!bits[index]) continue
            val byte = index / 8
            bytes[byte] = (bytes[byte].toInt() or (1 shl (index % 8))).toByte()
        }
        val packed = Base64.getEncoder().encodeToString(deflate(bytes))
        val anchor = videoIds.getOrNull(if (lastIndex < 0) 0 else lastIndex) ?: "undefined"
        return "$anchor:$length:$packed"
    }

    /** Video ids [videoIds] whose bit is set in [serialized]; empty when it cannot be aligned. */
    fun decode(serialized: String?, videoIds: List<String>): Set<String> {
        if (serialized.isNullOrBlank() || videoIds.isEmpty()) return emptySet()
        val parts = serialized.split(':')
        if (parts.size < 3) return emptySet()
        val packed = parts.last()
        val anchorLength = parts[parts.size - 2].toIntOrNull() ?: return emptySet()
        val anchorId = parts.dropLast(2).joinToString(":")
        val anchorIndex = videoIds.indexOf(anchorId)
        if (anchorIndex < 0) return emptySet()
        val offset = anchorLength - anchorIndex - 1
        val bitLength = anchorLength
        // The record comes from the account, and a few kilobytes of compressed data can unfold
        // into hundreds of megabytes. Only the bytes the lookups below can reach are needed, so
        // inflation stops at the last of them.
        val highest = minOf(bitLength - 1L, offset.toLong() + videoIds.size - 1)
        if (highest < 0) return emptySet()
        val neededBytes = highest / 8 + 1
        // Hard ceiling so a forged anchorLength (up to Int.MAX_VALUE) cannot force a 256 MB
        // allocation; 1 MiB covers over eight million episodes.
        if (neededBytes > MAX_INFLATE_BYTES) return emptySet()
        val bytes = runCatching { inflate(Base64.getDecoder().decode(packed), neededBytes) }.getOrNull()
            ?: return emptySet()
        val watched = LinkedHashSet<String>()
        for (index in videoIds.indices) {
            val previous = index + offset
            if (previous < 0 || previous >= bitLength) continue
            val byte = bytes.getOrNull(previous / 8) ?: continue
            if ((byte.toInt() shr (previous % 8)) and 1 != 0) watched.add(videoIds[index])
        }
        return watched
    }

    private fun deflate(bytes: ByteArray): ByteArray {
        val deflater = Deflater(6)
        return try {
            deflater.setInput(bytes)
            deflater.finish()
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(256)
            while (!deflater.finished()) {
                val written = deflater.deflate(buffer)
                if (written <= 0) break
                out.write(buffer, 0, written)
            }
            out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun inflate(bytes: ByteArray, limit: Long): ByteArray {
        val inflater = Inflater()
        return try {
            inflater.setInput(bytes)
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(256)
            while (!inflater.finished() && out.size().toLong() < limit) {
                val written = inflater.inflate(buffer)
                if (written <= 0) break
                out.write(buffer, 0, written)
            }
            out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    private const val MAX_INFLATE_BYTES = 1024L * 1024L
}

/** `tt123:1:2` -> `tt123|S1E2`; a film id stays `tt123|movie`. */
internal fun watchedKeyForVideoId(mediaId: String, videoId: String?): String {
    val parts = videoId?.split(':').orEmpty()
    if (parts.size < 3) return "$mediaId|movie"
    val season = parts[parts.size - 2].toIntOrNull() ?: return "$mediaId|movie"
    val episode = parts.last().toIntOrNull() ?: return "$mediaId|movie"
    if (season <= 0 || episode <= 0) return "$mediaId|movie"
    return "$mediaId|S${season}E$episode"
}

/** The episode named by a Cinemeta-style video id, so a pulled resume point can reopen it. */
internal fun episodeForVideoId(mediaId: String, videoId: String?): Episode? {
    val parts = videoId?.split(':').orEmpty()
    if (parts.size < 3) return null
    val season = parts[parts.size - 2].toIntOrNull() ?: return null
    val episode = parts.last().toIntOrNull() ?: return null
    if (season <= 0 || episode <= 0) return null
    return Episode(
        id = videoId!!,
        title = "Episode $episode",
        season = season,
        episode = episode,
    )
}

/** Stremio timestamps are RFC 3339; an unreadable one simply loses the recency comparison. */
internal fun parseInstantMillis(value: String?): Long? {
    if (value.isNullOrBlank()) return null
    return runCatching { java.time.Instant.parse(value).toEpochMilli() }.getOrNull()
}
