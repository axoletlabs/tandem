package com.imluckii.cinepair.sync

import java.security.SecureRandom
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * The sync wire: one JSON object per frame.
 *
 * LAN transports put a newline after every frame; the relay sends one text frame per
 * message. Neither framing is ever fused, and both sides bound the bytes they buffer.
 */
internal object RoomWire {

    /** Same bound as the proven client's `MAX_BUFFER`. */
    const val MAX_FRAME_CHARS: Int = 512 * 1024

    /** Announce URLs per state frame; a torrent never needs dozens. */
    const val MAX_TRACKERS: Int = 24

    val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = false
        encodeDefaults = false
        explicitNulls = false
    }

    fun encode(frame: JsonObject): String = frame.toString()

    /** Parse a text frame; null for malformed, non-object or oversized input. */
    fun decode(text: String): JsonObject? {
        if (text.isEmpty() || text.length > MAX_FRAME_CHARS) return null
        return try {
            json.parseToJsonElement(text) as? JsonObject
        } catch (_: Throwable) {
            null
        }
    }

    fun ping(): JsonObject = buildJsonObject { put("t", "ping") }

    fun pong(): JsonObject = buildJsonObject { put("t", "pong") }

    /**
     * Open a room. [code] asks the relay to reuse a code the host already published, which keeps
     * shared links working across a socket drop or a process restart. The server answers with the
     * code it actually assigned, so a taken code simply becomes a new room.
     */
    fun create(name: String?, code: String? = null): JsonObject = buildJsonObject {
        put("t", "create")
        if (!name.isNullOrBlank()) put("name", name)
        if (!code.isNullOrBlank()) put("code", code.uppercase())
    }

    fun join(code: String, name: String?): JsonObject = buildJsonObject {
        put("t", "join")
        put("code", code.uppercase())
        if (!name.isNullOrBlank()) put("name", name)
    }

    fun state(snapshot: PlaybackSnapshot): JsonObject = buildJsonObject {
        put("t", "state")
        put("infoHash", snapshot.infoHash)
        put("fileIdx", snapshot.fileIdx)
        put("title", snapshot.title)
        if (!snapshot.poster.isNullOrEmpty()) put("poster", snapshot.poster)
        put("playing", snapshot.playing)
        put("position", snapshot.position)
        if (snapshot.end) put("end", true)
        if (!snapshot.streamUrl.isNullOrEmpty()) put("streamUrl", snapshot.streamUrl)
        if (snapshot.trackers.isNotEmpty()) {
            put("trackers", buildJsonArray { snapshot.trackers.take(MAX_TRACKERS).forEach { add(it) } })
        }
        if (!snapshot.filename.isNullOrEmpty()) put("filename", snapshot.filename)
        if (snapshot.buffering) put("buffering", true)
        if (snapshot.seq > 0) put("seq", snapshot.seq)
    }

    fun request(rid: String, kind: String, payload: MovieRequest?): JsonObject = buildJsonObject {
        put("t", "req")
        put("rid", rid)
        put("kind", kind)
        if (payload != null) put("payload", movie(payload))
    }

    fun resolve(id: String, accepted: Boolean, message: String?): JsonObject = buildJsonObject {
        put("t", "resolve")
        put("id", id)
        put("ok", accepted)
        if (!message.isNullOrEmpty()) put("message", message)
    }

    fun kick(id: String): JsonObject = buildJsonObject {
        put("t", "kick")
        put("id", id)
    }

    fun movie(request: MovieRequest): JsonObject = buildJsonObject {
        put("imdbId", request.imdbId)
        put("title", request.title)
        if (!request.poster.isNullOrEmpty()) put("poster", request.poster)
        if (!request.query.isNullOrEmpty()) put("query", request.query)
    }

    fun toSnapshot(frame: JsonObject, fallbackAt: Long): PlaybackSnapshot = PlaybackSnapshot(
        infoHash = frame.string("infoHash").orEmpty(),
        fileIdx = frame.int("fileIdx") ?: 0,
        title = frame.string("title").orEmpty(),
        poster = frame.string("poster")?.takeIf { it.isNotEmpty() },
        playing = frame.bool("playing") ?: false,
        position = frame.double("position") ?: 0.0,
        at = frame.long("at") ?: fallbackAt,
        end = frame.bool("end") ?: false,
        streamUrl = frame.string("streamUrl")?.takeIf { it.isNotEmpty() },
        trackers = frame.array("trackers")
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf { url -> url.isNotBlank() } }
            ?.take(MAX_TRACKERS)
            .orEmpty(),
        filename = frame.string("filename")?.takeIf { it.isNotEmpty() },
        buffering = frame.bool("buffering") ?: false,
        seq = frame.long("seq") ?: 0,
    )

    fun toMovieRequest(obj: JsonObject): MovieRequest = MovieRequest(
        imdbId = obj.string("imdbId").orEmpty(),
        title = obj.string("title").orEmpty(),
        poster = obj.string("poster")?.takeIf { it.isNotEmpty() },
        query = obj.string("query")?.takeIf { it.isNotEmpty() },
    )
}

/** Kotlin-side equivalents of the JS helpers that read untrusted JSON. */
internal fun JsonObject.string(key: String): String? {
    val element = this[key] ?: return null
    val primitive = element as? JsonPrimitive ?: return null
    if (!primitive.isString) return null
    return primitive.content
}

internal fun JsonObject.anyString(key: String): String? {
    val primitive = (this[key] as? JsonPrimitive) ?: return null
    if (primitive is JsonNull) return null
    return primitive.contentOrNull
}

internal fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

internal fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

internal fun JsonObject.double(key: String): Double? =
    (this[key] as? JsonPrimitive)?.doubleOrNull

internal fun JsonObject.bool(key: String): Boolean? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    primitive.booleanOrNull?.let { return it }
    return when (primitive.contentOrNull?.lowercase()) {
        "true" -> true
        "false" -> false
        else -> null
    }
}

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.array(key: String): JsonArray? = this[key] as? JsonArray

/**
 * Newline framing for the LAN socket, ported from `transport.ts`.
 *
 * A line longer than [maxBuffer] keeps only its tail; the buffer can never grow past the
 * bound, and a malformed truncated line is simply dropped by the JSON parser.
 */
internal class LineFramer(
    private val maxBuffer: Int = RoomWire.MAX_FRAME_CHARS,
    private val onFrame: (String) -> Unit,
) {
    private val buffer = StringBuilder()

    fun feed(chunk: CharSequence) {
        if (chunk.isEmpty()) return
        buffer.append(chunk)
        if (buffer.length > maxBuffer) buffer.delete(0, buffer.length - maxBuffer)
        var index = buffer.indexOf("\n")
        while (index >= 0) {
            val line = buffer.substring(0, index).trim()
            buffer.delete(0, index + 1)
            if (line.isNotEmpty()) onFrame(line)
            index = buffer.indexOf("\n")
        }
    }

    fun reset() {
        buffer.setLength(0)
    }
}

/** Six unambiguous characters, matching `CODE_CHARS` in the server and room engine. */
internal object RoomCode {
    private const val CODE_CHARS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    private val random = SecureRandom()

    fun random(): String = buildString(6) {
        repeat(6) { append(CODE_CHARS[random.nextInt(CODE_CHARS.length)]) }
    }

    fun isValid(code: String): Boolean =
        code.length == 6 && code.all { it.isDigit() || it in 'A'..'Z' }
}

/** JS `text(value, max)`: only strings survive, then truncate. */
internal fun textValue(element: JsonElement?, max: Int): String {
    val primitive = element as? JsonPrimitive ?: return ""
    if (!primitive.isString) return ""
    return primitive.content.take(max)
}

/** JS `cleanName`: names are 24 characters, no control characters, trimmed. */
internal fun cleanName(element: JsonElement?, fallback: String): String {
    val raw = textValue(element, 24)
    val stripped = raw.filterNot { it.code in 0..0x1f }
    return stripped.trim().ifEmpty { fallback }
}
