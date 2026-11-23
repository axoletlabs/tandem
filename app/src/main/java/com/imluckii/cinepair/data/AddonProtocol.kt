package com.imluckii.cinepair.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.IOException
import java.net.URLEncoder

/**
 * A user-facing failure from the addon layer. Messages are written to be shown directly in the
 * UI; callers should not replace them with a generic "something went wrong".
 */
class AddonException(
    message: String,
    cause: Throwable? = null,
    val status: Int? = null,
) : IOException(message, cause)

/** A resource entry from a Stremio addon manifest. */
internal data class AddonResource(
    val name: String,
    val types: Set<String> = emptySet(),
    val idPrefixes: List<String> = emptyList(),
)

/** A catalog declaration from a Stremio addon manifest. */
internal data class AddonCatalog(
    val type: String,
    val id: String,
    val name: String,
    val extraSupported: Set<String> = emptySet(),
    val extraRequired: Set<String> = emptySet(),
    val extraOptions: Map<String, List<String>> = emptyMap(),
) {
    val supportsSearch: Boolean get() = extraSupported.contains("search")
    val requiresExtras: Boolean get() = extraRequired.isNotEmpty()

    /**
     * True when the catalog can be shown as-is. `skip` is paging, not a filter, so a catalog that
     * only supports it (and requires nothing) is a plain "popular" row. Anything else needs a
     * parameter this app does not have a control for, so it is not a rail.
     */
    val isPlain: Boolean
        get() = extraRequired.isEmpty() && (extraSupported - "skip").isEmpty()
}

/**
 * The part of an addon manifest the app actually uses. The protocol is capability-driven: a
 * resource is only called when its `types` and `idPrefixes` match the requested row.
 */
internal data class AddonManifest(
    val id: String,
    val name: String,
    val baseUrl: String,
    val types: Set<String> = emptySet(),
    val idPrefixes: List<String> = emptyList(),
    val resources: List<AddonResource> = emptyList(),
    val catalogs: List<AddonCatalog> = emptyList(),
    val description: String = "",
    val logo: String? = null,
    val version: String = "",
    /** The addon ships its own configuration page at `<transport>/configure`. */
    val configurable: Boolean = false,
    /** It cannot be used until that page has been visited once. */
    val configurationRequired: Boolean = false,
) {
    /** `<transport>/configure`, the page the addon itself publishes. */
    val configureUrl: String get() = baseUrl.trimEnd('/') + "/configure"

    fun supports(resourceName: String, type: String, id: String = ""): Boolean {
        val resource = resources.firstOrNull { it.name == resourceName } ?: return false
        val resourceTypes = resource.types.ifEmpty { types }
        if (!matchesType(resourceTypes, type)) return false
        // Catalog IDs (top/year/...) are unrelated to the addon's media ID prefixes (tt...).
        if (resourceName == "catalog") return true
        val prefixes = resource.idPrefixes.ifEmpty { idPrefixes }
        return prefixes.isEmpty() || prefixes.any { id.startsWith(it) }
    }

    fun catalog(type: String, catalogId: String): AddonCatalog? =
        catalogs.firstOrNull { it.type == type && it.id == catalogId }

    private fun matchesType(available: Set<String>, type: String): Boolean =
        available.isEmpty() || available.contains("all") || available.contains(type)
}

/**
 * Pure Stremio protocol helpers. No Android or OkHttp types appear here, which keeps the wire
 * format covered by plain JVM tests.
 */
internal object AddonProtocol {

    val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
    }

    fun parseManifest(baseUrl: String, body: String): AddonManifest {
        val root = parseObject(body, "manifest")
        val types = root.array("types")?.stringList()?.toSet().orEmpty()
        val idPrefixes = root.array("idPrefixes")?.stringList().orEmpty()
        val resources = root.array("resources").orEmpty().mapNotNull { element ->
            when (element) {
                is JsonPrimitive -> element.contentOrNull
                    ?.takeIf { it.isNotBlank() }
                    ?.let { AddonResource(it) }
                is JsonObject -> {
                    val name = element.string("name") ?: return@mapNotNull null
                    AddonResource(
                        name = name,
                        types = element.array("types")?.stringList()?.toSet().orEmpty(),
                        idPrefixes = element.array("idPrefixes")?.stringList().orEmpty(),
                    )
                }
                else -> null
            }
        }
        val catalogs = root.array("catalogs").orEmpty().mapNotNull { element ->
            val catalog = element as? JsonObject ?: return@mapNotNull null
            val type = catalog.string("type") ?: return@mapNotNull null
            val id = catalog.string("id") ?: return@mapNotNull null
            val supported = LinkedHashSet<String>()
            val required = LinkedHashSet<String>()
            val options = LinkedHashMap<String, List<String>>()
            catalog.array("extraSupported")?.stringList()?.let(supported::addAll)
            catalog.array("extraRequired")?.stringList()?.let {
                supported.addAll(it)
                required.addAll(it)
            }
            catalog.array("extra")?.forEach { extra ->
                when (extra) {
                    is JsonPrimitive -> extra.contentOrNull?.let(supported::add)
                    is JsonObject -> {
                        val extraName = extra.string("name") ?: return@forEach
                        supported.add(extraName)
                        if (extra.boolean("isRequired") == true) required.add(extraName)
                        val values = extra.array("options")?.stringList().orEmpty()
                        if (values.isNotEmpty()) options[extraName] = values
                    }
                    else -> Unit
                }
            }
            AddonCatalog(
                type = type,
                id = id,
                name = catalog.string("name")?.ifBlank { id } ?: id,
                extraSupported = supported,
                extraRequired = required,
                extraOptions = options,
            )
        }
        val id = root.string("id")?.ifBlank { baseUrl } ?: baseUrl
        val name = root.string("name")?.ifBlank { id } ?: id
        val hints = root["behaviorHints"] as? JsonObject
        return AddonManifest(
            id = id,
            name = displayText(name),
            baseUrl = baseUrl.trimEnd('/'),
            types = types,
            idPrefixes = idPrefixes,
            resources = resources,
            catalogs = catalogs,
            description = root.text("description")?.let(::displayText).orEmpty(),
            logo = root.string("logo") ?: root.string("icon"),
            version = root.string("version") ?: hints?.string("version").orEmpty(),
            configurable = root.boolean("configurable") == true ||
                hints?.boolean("configurable") == true ||
                root["config"] != null,
            configurationRequired = hints?.boolean("configurationRequired") == true,
        )
    }

    fun catalogUrl(
        baseUrl: String,
        catalog: AddonCatalog,
        extra: Map<String, String> = emptyMap(),
    ): String {
        val path = StringBuilder()
            .append(baseUrl.trimEnd('/'))
            .append("/catalog/")
            .append(catalog.type)
            .append('/')
            .append(catalog.id)
        val parts = extra.entries
            .filter { it.value.isNotBlank() }
            .joinToString("&") { "${it.key}=${encode(it.value)}" }
        if (parts.isNotEmpty()) path.append('/').append(parts)
        return path.append(".json").toString()
    }

    fun metaUrl(baseUrl: String, type: String, id: String): String =
        "${baseUrl.trimEnd('/')}/meta/$type/$id.json"

    fun streamUrl(baseUrl: String, type: String, id: String): String =
        "${baseUrl.trimEnd('/')}/stream/$type/$id.json"

    fun subtitlesUrl(baseUrl: String, type: String, id: String): String =
        "${baseUrl.trimEnd('/')}/subtitles/$type/$id.json"

    fun parseCatalog(body: String, fallbackType: String): List<MediaItem> {
        val root = parseObject(body, "catalog")
        val metas = root.array("metas") ?: return emptyList()
        val seen = HashSet<String>()
        val out = ArrayList<MediaItem>(metas.size)
        for (element in metas) {
            val raw = element as? JsonObject ?: continue
            val item = toMediaItem(raw, fallbackType, largePoster = false) ?: continue
            if (seen.add(item.type + "|" + item.id)) out.add(item)
        }
        return out
    }

    fun parseMeta(body: String, fallbackType: String): MediaItem? {
        val root = try {
            json.parseToJsonElement(body).jsonObjectOrNull()
        } catch (e: Exception) {
            throw AddonException("The addon sent an unreadable response.")
        } ?: throw AddonException("The addon sent an unreadable response.")
        val meta = root["meta"]?.jsonObjectOrNull() ?: root
        return toMediaItem(meta, fallbackType, largePoster = true)
    }

    fun parseStreams(body: String): List<StreamOption> {
        val root = parseObject(body, "stream")
        val streams = root.array("streams") ?: return emptyList()
        val seen = HashSet<String>()
        val out = ArrayList<StreamOption>(streams.size)
        for (element in streams) {
            val raw = element as? JsonObject ?: continue
            val infoHash = raw.text("infoHash")
                ?.trim()
                ?.lowercase()
                ?.takeIf { INFO_HASH.matches(it) }
            val url = (raw.string("url") ?: raw.string("externalUrl"))
                ?.trim()
                ?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
            if (infoHash == null && url == null) continue
            val fileIdx = raw.int("fileIdx")?.takeIf { it >= 0 }
            val key = if (infoHash != null) "h:$infoHash:${fileIdx ?: -1}" else "u:$url"
            if (!seen.add(key)) continue
            out.add(
                StreamOption(
                    name = raw.string("name")?.ifBlank { "Source" } ?: "Source",
                    title = raw.string("title").orEmpty(),
                    description = raw.text("description"),
                    infoHash = infoHash,
                    fileIdx = fileIdx,
                    url = url,
                    sources = raw.array("sources")?.stringList().orEmpty(),
                    behaviorHints = raw["behaviorHints"] as? JsonObject,
                ),
            )
        }
        return out
    }

    /** `{ subtitles: [{ id, url, lang }] }`; inline-`data` subtitles are not supported. */
    fun parseSubtitles(body: String): List<SubtitleOption> {
        val root = parseObject(body, "subtitle list")
        val list = root.array("subtitles") ?: return emptyList()
        val seen = HashSet<String>()
        val out = ArrayList<SubtitleOption>(list.size)
        for (element in list) {
            val raw = element as? JsonObject ?: continue
            val url = raw.string("url")?.trim()
                ?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
                ?: continue
            if (!seen.add(url)) continue
            val lang = raw.string("lang")?.trim()?.takeIf { it.isNotBlank() } ?: "Unknown"
            out.add(
                SubtitleOption(
                    id = url,
                    url = url,
                    lang = displayText(lang),
                    addon = "",
                ),
            )
        }
        return out
    }

    /**
     * Media3 picks a decoder from the MIME type, and addon subtitle URLs are plain files, so the
     * extension is the only reliable signal. Unknown extensions are treated as SubRip, which is
     * by far the most common thing a subtitle addon returns.
     */
    fun subtitleMimeType(url: String): String {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return when {
            path.endsWith(".vtt") -> "text/vtt"
            path.endsWith(".ass") || path.endsWith(".ssa") -> "text/x-ssa"
            path.endsWith(".ttml") || path.endsWith(".dfxp") -> "application/ttml+xml"
            else -> "application/x-subrip"
        }
    }

    private fun toMediaItem(
        raw: JsonObject,
        fallbackType: String,
        largePoster: Boolean,
    ): MediaItem? {
        val id = raw.string("id") ?: raw.string("imdb_id") ?: return null
        val name = raw.string("name")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val rawType = raw.string("type")
        val type = when (rawType) {
            "movie" -> "movie"
            "series" -> "series"
            else -> if (fallbackType == "series") "series" else "movie"
        }
        val poster = posterVariant(raw.string("poster"), if (largePoster) "large" else "medium")
        val background = backgroundVariant(raw.string("background"))
        val genres = raw.stringList("genres")
            .ifEmpty { raw.stringList("genre") }
        val videos = if (largePoster) parseEpisodes(id, raw.array("videos")) else emptyList()
        return MediaItem(
            id = id,
            name = displayText(name),
            type = type,
            poster = poster,
            background = background,
            description = raw.text("description")?.let(::displayText),
            releaseInfo = raw.text("releaseInfo") ?: raw.text("year"),
            imdbRating = raw.text("imdbRating"),
            runtime = raw.text("runtime"),
            genres = genres.map(::displayText),
            cast = raw.stringList("cast").map(::displayText),
            director = raw.stringList("director").map(::displayText),
            trailer = parseTrailer(raw),
            videos = videos,
        )
    }

    /**
     * Cinemeta advertises trailers as `[{ "source": "yt:VIDEOID", "type": "Trailer" }]`, and a
     * few skinned catalogs use `trailerStreams: [{ "ytId": "VIDEOID" }]`. Either shape lands
     * here as a plain YouTube id.
     */
    private fun parseTrailer(raw: JsonObject): String? {
        raw.array("trailers")?.forEach { element ->
            val trailer = element as? JsonObject ?: return@forEach
            val type = trailer.string("type")
            if (type != null && !type.equals("Trailer", ignoreCase = true)) return@forEach
            val id = youtubeId(trailer.string("source")) ?: return@forEach
            return id
        }
        raw.array("trailerStreams")?.forEach { element ->
            val trailer = element as? JsonObject ?: return@forEach
            youtubeId(trailer.string("ytId"))?.let { return it }
        }
        return null
    }

    private fun youtubeId(value: String?): String? {
        val clean = value?.trim()?.removePrefix("yt:")?.trim().orEmpty()
        return clean.takeIf { YOUTUBE_ID.matches(it) }
    }

    private fun parseEpisodes(metaId: String, array: JsonArray?): List<Episode> {
        if (array == null) return emptyList()
        val seen = HashSet<String>()
        val out = ArrayList<Episode>(array.size)
        for (element in array) {
            val raw = element as? JsonObject ?: continue
            val season = raw.int("season") ?: continue
            val number = raw.int("number") ?: raw.int("episode") ?: continue
            if (season < 1) continue
            val id = raw.string("id") ?: "$metaId:$season:$number"
            if (!seen.add(id)) continue
            val title = raw.string("name")?.trim().orEmpty().ifEmpty { "Episode $number" }
            out.add(
                Episode(
                    id = id,
                    title = displayText(title),
                    season = season,
                    episode = number,
                    overview = raw.text("overview")?.let(::displayText),
                    thumbnail = raw.string("thumbnail"),
                    released = raw.text("released") ?: raw.text("firstAired"),
                ),
            )
        }
        out.sortWith(compareBy<Episode>({ it.season }, { it.episode }))
        return out
    }

    /** Catalogs use medium posters; the detail sheet uses the largest available. */
    internal fun posterVariant(url: String?, variant: String): String? {
        if (url.isNullOrBlank()) return null
        return when (variant) {
            "medium" -> url.replace("/poster/small/", "/poster/medium/")
            "large" -> url
                .replace("/poster/small/", "/poster/large/")
                .replace("/poster/medium/", "/poster/large/")
            else -> url
        }
    }

    internal fun backgroundVariant(url: String?): String? {
        if (url.isNullOrBlank()) return null
        return url.replace("/background/small/", "/background/medium/")
    }

    private fun parseObject(body: String, kind: String): JsonObject {
        val parsed = try {
            json.parseToJsonElement(body)
        } catch (e: Exception) {
            throw AddonException("The addon sent an unreadable $kind.")
        }
        return parsed.jsonObjectOrNull()
            ?: throw AddonException("The addon sent an unreadable $kind.")
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    /** Cinemeta sometimes HTML-encodes display names even though the response is JSON. */
    private fun displayText(value: String): String = ENTITY.replace(value) { match ->
        when (val entity = match.groupValues[1]) {
            "amp" -> "&"
            "apos" -> "'"
            "quot" -> "\""
            "lt" -> "<"
            "gt" -> ">"
            "nbsp" -> "\u00a0"
            else -> {
                val point = if (entity.startsWith("#x", true)) entity.substring(2).toIntOrNull(16) else entity.removePrefix("#").toIntOrNull()
                if (point != null && point > 0 && Character.isValidCodePoint(point) && point !in 0xD800..0xDFFF)
                    String(Character.toChars(point)) else match.value
            }
        }
    }

    private val ENTITY = Regex("&(#x[0-9a-fA-F]{1,6}|#[0-9]{1,7}|amp|apos|quot|lt|gt|nbsp);")

    private val INFO_HASH = Regex("^[a-f0-9]{40}$")
    private val YOUTUBE_ID = Regex("^[A-Za-z0-9_-]{11}$")
}

private fun JsonElement.jsonObjectOrNull(): JsonObject? = this as? JsonObject

private fun JsonObject.string(key: String): String? {
    val value = this[key]
    if (value is JsonPrimitive && value.isString) return value.content
    return null
}

private fun JsonObject.text(key: String): String? {
    val value = this[key] ?: return null
    if (value is JsonNull) return null
    val primitive = value as? JsonPrimitive ?: return null
    return primitive.contentOrNull?.takeIf { it.isNotBlank() }
}

private fun JsonObject.int(key: String): Int? {
    val value = this[key] as? JsonPrimitive ?: return null
    return value.contentOrNull?.toIntOrNull()
}

private fun JsonObject.boolean(key: String): Boolean? {
    val value = this[key] as? JsonPrimitive ?: return null
    return value.contentOrNull?.toBooleanStrictOrNull()
}

private fun JsonObject.array(key: String): JsonArray? = this[key] as? JsonArray

private fun JsonObject.stringList(key: String): List<String> {
    val value = this[key] ?: return emptyList()
    return when (value) {
        is JsonArray -> value.stringList()
        is JsonPrimitive -> value.contentOrNull
            ?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
        else -> emptyList()
    }
}

private fun JsonArray.stringList(): List<String> = mapNotNull { element ->
    when (element) {
        is JsonPrimitive -> element.contentOrNull?.takeIf { it.isNotBlank() }
        is JsonObject -> element.string("url")
        else -> null
    }
}
