package com.imluckii.watchparty.engine

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal data class StremioFile(
    val index: Int,
    val name: String,
    val path: String,
    val length: Long,
    val offset: Long,
)

/**
 * The subset of `EngineStats` from Stremio's streaming server that the app acts on. The server
 * has used a few names for the same fields over the years, so parsing accepts the known aliases
 * and ignores everything else.
 */
internal data class StremioStats(
    val infoHash: String?,
    val name: String?,
    val files: List<StremioFile>,
    val guessedFileIndex: Int?,
    val peers: Int,
    val downloadSpeed: Long,
    val streamProgress: Float?,
    val streamLength: Long?,
    val streamName: String?,
    val error: String?,
)

internal object StremioProtocol {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
    }

    fun looksLikeSettings(body: String): Boolean {
        val root = objectOrNull(body) ?: return false
        return root.containsKey("baseUrl") ||
            root.containsKey("values") ||
            root.containsKey("options") ||
            root.containsKey("serverVersion")
    }

    fun looksLikeStats(body: String): Boolean = objectOrNull(body) != null

    fun parseStats(body: String): StremioStats {
        val root = objectOrNull(body)
            ?: throw EngineException("The Stremio engine returned unreadable torrent details.")
        val stats = (root["result"] as? JsonObject) ?: root
        val error = stats.text("error")
            ?: (stats["error"] as? JsonObject)?.text("message")
        val files = parseFiles(stats["files"])
        return StremioStats(
            infoHash = (stats.text("infoHash") ?: stats.text("info_hash"))
                ?.trim()
                ?.lowercase(),
            name = stats.text("name") ?: stats.text("torrentName"),
            files = files,
            guessedFileIndex = stats.int("guessedFileIdx")
                ?: stats.int("guessedFileIndex")
                ?: stats.int("fileIdx"),
            peers = stats.int("peers") ?: stats.int("numPeers") ?: 0,
            downloadSpeed = stats.long("downloadSpeed")
                ?: stats.long("downloadRate")
                ?: stats.long("speed")
                ?: 0L,
            streamProgress = stats.float("streamProgress") ?: stats.float("downloadProgress"),
            streamLength = stats.long("streamLen") ?: stats.long("streamLength"),
            streamName = stats.text("streamName"),
            error = error,
        )
    }

    private fun parseFiles(element: JsonElement?): List<StremioFile> {
        if (element == null || element is JsonNull) return emptyList()
        val out = ArrayList<StremioFile>()
        when (element) {
            is JsonArray -> {
                element.forEachIndexed { position, value ->
                    val raw = value as? JsonObject ?: return@forEachIndexed
                    toFile(raw, position)?.let(out::add)
                }
            }
            is JsonObject -> {
                element.entries.forEach { (key, value) ->
                    val raw = value as? JsonObject ?: return@forEach
                    toFile(raw, key.toIntOrNull() ?: out.size)?.let(out::add)
                }
            }
            else -> Unit
        }
        return out.sortedBy { it.index }
    }

    private fun toFile(raw: JsonObject, fallbackIndex: Int): StremioFile? {
        val path = raw.text("path") ?: raw.text("name") ?: return null
        val name = raw.text("name") ?: path.substringAfterLast('/')
        val length = raw.long("length") ?: raw.long("size") ?: 0L
        return StremioFile(
            index = raw.int("index") ?: fallbackIndex,
            name = name,
            path = path,
            length = length,
            offset = raw.long("offset") ?: 0L,
        )
    }

    private fun objectOrNull(body: String): JsonObject? = try {
        json.parseToJsonElement(body) as? JsonObject
    } catch (e: Exception) {
        null
    }
}

private fun JsonObject.text(key: String): String? {
    val value = this[key] ?: return null
    if (value is JsonNull) return null
    val primitive = value as? JsonPrimitive ?: return null
    return primitive.contentOrNull?.takeIf { it.isNotBlank() }
}

private fun JsonObject.int(key: String): Int? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()

private fun JsonObject.long(key: String): Long? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()

private fun JsonObject.float(key: String): Float? {
    val value = (this[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() ?: return null
    return if (value > 1.0) (value / 100.0).toFloat() else value.toFloat()
}
