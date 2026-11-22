package com.imluckii.watchparty.data

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException

/**
 * The Cinemeta + Torrentio data source, driven entirely by the addons' manifests.
 *
 * Every response is cached on disk, duplicate in-flight requests share one network call, and all
 * network work runs on [Dispatchers.IO]. A live catalog is never replaced by invented data: when
 * a source is unreachable the caller receives the real (older) cached payload plus an explanation
 * where the model allows one, or a [AddonException] with a message fit for the UI.
 */
class AddonRepository internal constructor(
    cacheRoot: File,
    private val transport: HttpTransport,
    private val clock: () -> Long,
) {

    constructor(context: Context, client: OkHttpClient) : this(
        cacheRoot = File(context.applicationContext.cacheDir, "addons"),
        transport = OkHttpTransport(client),
        clock = System::currentTimeMillis,
    )

    private val disk = DiskCache(cacheRoot, clock)

    private data class MemoryEntry(val body: String, val at: Long)

    private val memory = object : LinkedHashMap<String, MemoryEntry>(32, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, MemoryEntry>?,
        ): Boolean = size > MEMORY_ENTRIES
    }
    private val memoryLock = Any()

    private val inflight = HashMap<String, CompletableDeferred<String>>()
    private val inflightLock = Any()

    private data class CachedResponse(val body: String, val stale: Boolean, val error: String?)

    /**
     * Popular movies and series, their top-rated counterparts, and the honestly-labelled "New"
     * catalogs. A rail is only present when the addon actually advertises that catalog.
     */
    suspend fun home(): List<CatalogRail> = coroutineScope {
        val entries = manifestsFor("catalog")
        val targets = resolveRails(entries)
        if (targets.isEmpty()) {
            throw AddonException("The addons don't offer any browsable catalogs right now.")
        }
        targets.map { target ->
            async(Dispatchers.IO) { loadRail(target) }
        }.awaitAll()
    }

    /** Searches every catalog that advertises the `search` extra, and merges the results. */
    suspend fun search(query: String): List<MediaItem> = coroutineScope {
        val term = query.trim()
        if (term.isEmpty()) return@coroutineScope emptyList()

        val entries = manifestsFor("catalog")
        val targets = entries.flatMap { entry ->
            entry.manifest.catalogs
                .filter { it.supportsSearch && it.type in MEDIA_TYPES }
                .map { catalog -> SearchTarget(entry.manifest, catalog) }
        }
        if (targets.isEmpty()) return@coroutineScope emptyList()

        val outcomes = targets.map { target ->
            async(Dispatchers.IO) { searchOne(target, term) }
        }.awaitAll()

        val merged = LinkedHashMap<String, MediaItem>()
        var failures = 0
        var firstError: AddonException? = null
        for (outcome in outcomes) {
            if (outcome.error != null) {
                failures++
                if (firstError == null) firstError = outcome.error
                continue
            }
            for (item in outcome.items) {
                merged.putIfAbsent(item.type + "|" + item.id, item)
            }
        }
        if (failures == outcomes.size && firstError != null && merged.isEmpty()) {
            throw firstError
        }
        rankSearchResults(term, merged.values.toList())
    }

    suspend fun meta(type: String, id: String): MediaItem = withContext(Dispatchers.IO) {
        val mediaType = normalizeType(type)
        val mediaId = id.trim()
        if (mediaId.isEmpty()) throw AddonException("That title is missing an id.")

        val entries = manifestsFor("meta")
        val prefixId = mediaId.substringBefore(':')
        val addons = entries.filter { it.manifest.supports("meta", mediaType, prefixId) }
        if (addons.isEmpty()) {
            throw AddonException("No addon can load details for this title.")
        }

        var last: AddonException? = null
        for (entry in addons) {
            try {
                val response = fetchRaw(
                    AddonProtocol.metaUrl(entry.manifest.baseUrl, mediaType, mediaId),
                    META_TTL_MS,
                    META_TIMEOUT_MS,
                )
                val item = AddonProtocol.parseMeta(response.body, mediaType)
                if (item != null) return@withContext item
                last = AddonException("That title is no longer available.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val error = asAddonException(e)
                last = if (error.status == 404) {
                    AddonException("That title is no longer available.", e, 404)
                } else {
                    error
                }
            }
        }
        throw last ?: AddonException("That title is no longer available.")
    }

    /**
     * Collects sources from every stream-capable addon. The id for a series must already carry
     * `:season:episode`, matching the Stremio resource contract.
     */
    suspend fun streams(type: String, id: String): List<StreamOption> = coroutineScope {
        val mediaType = normalizeType(type)
        val mediaId = id.trim()
        if (mediaId.isEmpty()) throw AddonException("That title is missing an id.")

        val entries = manifestsFor("stream")
        val prefixId = mediaId.substringBefore(':')
        val addons = entries.filter { it.manifest.supports("stream", mediaType, prefixId) }
        if (addons.isEmpty()) {
            throw AddonException("No addon provides sources for this title.")
        }

        val outcomes = addons.map { entry ->
            async(Dispatchers.IO) { streamsOne(entry.manifest, mediaType, mediaId) }
        }.awaitAll()

        val merged = LinkedHashMap<String, StreamOption>()
        var failures = 0
        var firstError: AddonException? = null
        for (outcome in outcomes) {
            if (outcome.error != null) {
                failures++
                if (firstError == null) firstError = outcome.error
                continue
            }
            for (stream in outcome.streams) {
                val key = stream.infoHash?.let { "h:$it:${stream.fileIdx ?: -1}" }
                    ?: "u:${stream.url}"
                merged.putIfAbsent(key, stream)
            }
        }
        if (failures == outcomes.size && firstError != null) throw firstError
        merged.values.toList()
    }

    // ---------------------------------------------------------------------------------------
    // Manifests
    // ---------------------------------------------------------------------------------------

    private data class ManifestEntry(val manifest: AddonManifest, val at: Long)

    /**
     * Loads only the manifests that can serve the requested resource. In particular, opening the
     * home screen never waits for Torrentio: stream-only addons stay untouched until the user
     * asks for sources. The fetched manifest is still the authority for catalogs and capabilities;
     * the embedded definition is only the offline/first-run fallback.
     */
    private suspend fun manifestsFor(resource: String): List<ManifestEntry> = coroutineScope {
        val relevant = BUILT_INS.filter { definition ->
            definition.fallback.resources.any { it.name == resource }
        }
        relevant.map { definition ->
            async(Dispatchers.IO) { ManifestEntry(loadManifest(definition), clock()) }
        }.awaitAll()
    }

    private suspend fun loadManifest(definition: BuiltInAddon): AddonManifest {
        return try {
            val response = fetchRaw(
                "${definition.baseUrl}/manifest.json",
                MANIFEST_TTL_MS,
                MANIFEST_TIMEOUT_MS,
            )
            AddonProtocol.parseManifest(definition.baseUrl, response.body)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The embedded definition mirrors the known public manifest. It keeps the addon
            // usable offline without pretending that any catalog rows exist.
            definition.fallback
        }
    }

    // ---------------------------------------------------------------------------------------
    // Home rails
    // ---------------------------------------------------------------------------------------

    private data class RailSpec(
        val key: String,
        val title: String,
        val type: String,
        val catalogId: String,
    )

    private data class RailTarget(
        val key: String,
        val title: String,
        val type: String,
        val manifest: AddonManifest,
        val catalog: AddonCatalog,
        val extra: Map<String, String> = emptyMap(),
    )

    private fun resolveRails(entries: List<ManifestEntry>): List<RailTarget> {
        val resolved = ArrayList<RailTarget>()
        val used = HashSet<String>()
        for (spec in RAIL_PLANS) {
            val match = entries.firstNotNullOfOrNull { entry ->
                val catalog = entry.manifest.catalog(spec.type, spec.catalogId)
                if (catalog != null && entry.manifest.supports("catalog", spec.type)) {
                    RailTarget(
                        key = spec.key,
                        title = spec.title,
                        type = spec.type,
                        manifest = entry.manifest,
                        catalog = catalog,
                        extra = railExtras(catalog),
                    )
                } else {
                    null
                }
            }
            if (match != null && used.add(match.key)) resolved.add(match)
        }
        if (resolved.isNotEmpty()) return resolved

        // Manifest changed: fall back to the first real catalogs that need no extra parameter.
        for (entry in entries) {
            for (catalog in entry.manifest.catalogs) {
                if (catalog.type !in MEDIA_TYPES || catalog.requiresExtras) continue
                val key = "${entry.manifest.id}:${catalog.type}:${catalog.id}"
                if (!used.add(key)) continue
                val kind = if (catalog.type == "movie") "Movies" else "Series"
                val title = if (catalog.name.contains(kind, ignoreCase = true)) {
                    catalog.name
                } else {
                    "${catalog.name} $kind"
                }
                resolved.add(
                    RailTarget(key, title, catalog.type, entry.manifest, catalog),
                )
                if (resolved.size >= 6) return resolved
            }
        }
        return resolved
    }

    /**
     * Cinemeta's `year` catalogs require `genre=<year>`; the live manifest lists the available
     * years in descending order. Pick the newest year that is not in the future, falling back to
     * the current calendar year on a first run without a fetched manifest.
     */
    private fun railExtras(catalog: AddonCatalog): Map<String, String> {
        if (catalog.id == "year") {
            return mapOf("genre" to newestYear(catalog.extraOptions["genre"].orEmpty()))
        }
        if ("genre" !in catalog.extraRequired) return emptyMap()
        val first = catalog.extraOptions["genre"]?.firstOrNull() ?: return emptyMap()
        return mapOf("genre" to first)
    }

    private fun newestYear(options: List<String>): String {
        val current = java.time.Instant.ofEpochMilli(clock())
            .atZone(java.time.ZoneOffset.UTC)
            .year
        val years = options.mapNotNull { it.toIntOrNull() }
            .filter { it in 1900..2100 }
            .sortedDescending()
        return (years.firstOrNull { it <= current } ?: years.firstOrNull() ?: current).toString()
    }

    private suspend fun loadRail(target: RailTarget): CatalogRail {
        val url = AddonProtocol.catalogUrl(
            target.manifest.baseUrl,
            target.catalog,
            target.extra,
        )
        return try {
            val response = fetchRaw(url, CATALOG_TTL_MS, CATALOG_TIMEOUT_MS)
            CatalogRail(
                key = target.key,
                title = target.title,
                type = target.type,
                items = AddonProtocol.parseCatalog(response.body, target.type),
                error = if (response.stale) staleMessage(response.error) else null,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CatalogRail(
                key = target.key,
                title = target.title,
                type = target.type,
                items = emptyList(),
                error = asAddonException(e).message ?: "Couldn't load this catalog.",
            )
        }
    }

    // ---------------------------------------------------------------------------------------
    // Search
    // ---------------------------------------------------------------------------------------

    private data class SearchTarget(val manifest: AddonManifest, val catalog: AddonCatalog)

    private data class SearchOutcome(val items: List<MediaItem>, val error: AddonException?)

    private suspend fun searchOne(target: SearchTarget, term: String): SearchOutcome {
        return try {
            val url = AddonProtocol.catalogUrl(
                target.manifest.baseUrl,
                target.catalog,
                mapOf("search" to term),
            )
            val response = fetchRaw(url, CATALOG_TTL_MS, CATALOG_TIMEOUT_MS)
            SearchOutcome(
                AddonProtocol.parseCatalog(response.body, target.catalog.type),
                null,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            SearchOutcome(emptyList(), asAddonException(e))
        }
    }

    private fun rankSearchResults(query: String, items: List<MediaItem>): List<MediaItem> {
        val needle = query.trim().lowercase()
        return items.sortedBy { item ->
            val name = item.name.lowercase()
            when {
                name == needle -> 0
                name.startsWith(needle) -> 1
                name.contains(needle) -> 2
                else -> 3
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Streams
    // ---------------------------------------------------------------------------------------

    private data class StreamsOutcome(val streams: List<StreamOption>, val error: AddonException?)

    private suspend fun streamsOne(
        manifest: AddonManifest,
        type: String,
        id: String,
    ): StreamsOutcome {
        return try {
            val response = fetchRaw(
                AddonProtocol.streamUrl(manifest.baseUrl, type, id),
                STREAM_TTL_MS,
                STREAM_TIMEOUT_MS,
            )
            StreamsOutcome(AddonProtocol.parseStreams(response.body), null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val error = asAddonException(e)
            if (error.status == 404) {
                StreamsOutcome(emptyList(), null)
            } else {
                StreamsOutcome(emptyList(), error)
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Cached fetch
    // ---------------------------------------------------------------------------------------

    private suspend fun fetchRaw(url: String, ttlMs: Long, timeoutMs: Long): CachedResponse {
        val now = clock()
        memoryGet(url)?.let { entry ->
            if (now - entry.at in 0..ttlMs) return CachedResponse(entry.body, false, null)
        }

        val diskEntry = withContext(Dispatchers.IO) { disk.read(url) }
        if (diskEntry != null && now - diskEntry.fetchedAt in 0..ttlMs) {
            memoryPut(url, diskEntry.body, diskEntry.fetchedAt)
            return CachedResponse(diskEntry.body, false, null)
        }
        val staleBody = diskEntry?.body

        var owner = false
        val deferred = synchronized(inflightLock) {
            val existing = inflight[url]
            if (existing != null) {
                existing
            } else {
                owner = true
                CompletableDeferred<String>().also { inflight[url] = it }
            }
        }
        if (!owner) {
            return try {
                val body = deferred.await()
                memoryPut(url, body, clock())
                CachedResponse(body, false, null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (staleBody != null) {
                    CachedResponse(staleBody, true, e.message)
                } else {
                    throw asAddonException(e)
                }
            }
        }

        try {
            val result = transport.execute("GET", url, timeoutMs = timeoutMs)
            val body = result.body
            try {
                AddonProtocol.json.parseToJsonElement(body)
            } catch (e: Exception) {
                throw AddonException("The addon sent an unreadable response.", e)
            }
            withContext(Dispatchers.IO) { disk.write(url, body) }
            memoryPut(url, body, clock())
            deferred.complete(body)
            return CachedResponse(body, false, null)
        } catch (e: CancellationException) {
            deferred.completeExceptionally(IOException("Request cancelled.", e))
            throw e
        } catch (e: Exception) {
            val error = asAddonException(e)
            if (staleBody != null) {
                deferred.complete(staleBody)
                return CachedResponse(staleBody, true, error.message)
            }
            deferred.completeExceptionally(error)
            throw error
        } finally {
            synchronized(inflightLock) {
                if (inflight[url] === deferred) inflight.remove(url)
            }
        }
    }

    private fun memoryGet(url: String): MemoryEntry? = synchronized(memoryLock) { memory[url] }

    private fun memoryPut(url: String, body: String, at: Long) {
        synchronized(memoryLock) { memory[url] = MemoryEntry(body, at) }
    }

    private fun asAddonException(error: Throwable): AddonException = when (error) {
        is AddonException -> error
        is HttpStatusException -> AddonException(
            statusMessage(error.code),
            error,
            error.code,
        )
        is HttpTransportException -> AddonException(
            error.message ?: "Couldn't reach the addon.",
            error,
        )
        else -> AddonException(
            error.message?.takeIf { it.isNotBlank() } ?: "Something went wrong.",
            error,
        )
    }

    private fun statusMessage(code: Int): String = when (code) {
        401, 403 -> "The addon refused this request."
        404 -> "That title is no longer available."
        in 500..599 -> "The addon is having trouble. Try again."
        else -> "The addon returned an error ($code)."
    }

    private fun staleMessage(error: String?): String {
        val detail = error?.takeIf { it.isNotBlank() } ?: "the addon is unreachable"
        return "Showing saved results — $detail."
    }

    private fun normalizeType(type: String): String =
        if (type == "series") "series" else "movie"

    private companion object {
        val MEDIA_TYPES = setOf("movie", "series")

        const val MANIFEST_TTL_MS = 24L * 60 * 60 * 1000
        const val CATALOG_TTL_MS = 10L * 60 * 1000
        const val META_TTL_MS = 30L * 60 * 1000
        const val STREAM_TTL_MS = 10L * 60 * 1000

        const val MANIFEST_TIMEOUT_MS = 4_000L
        const val CATALOG_TIMEOUT_MS = 12_000L
        const val META_TIMEOUT_MS = 12_000L
        const val STREAM_TIMEOUT_MS = 25_000L

        const val MEMORY_ENTRIES = 64

        const val CINEMETA_URL = "https://v3-cinemeta.strem.io"
        const val TORRENTIO_URL = "https://torrentio.strem.fun"

        val RAIL_PLANS = listOf(
            RailSpec("popular-movies", "Popular movies", "movie", "top"),
            RailSpec("popular-series", "Popular series", "series", "top"),
            RailSpec("top-rated-movies", "Top rated movies", "movie", "imdbRating"),
            RailSpec("top-rated-series", "Top rated series", "series", "imdbRating"),
            RailSpec("new-movies", "New movies", "movie", "year"),
            RailSpec("new-series", "New series", "series", "year"),
        )

        val BUILT_INS: List<BuiltInAddon> = listOf(
            BuiltInAddon(
                id = "cinemeta",
                baseUrl = CINEMETA_URL,
                fallback = AddonManifest(
                    id = "com.linvo.cinemeta",
                    name = "Cinemeta",
                    baseUrl = CINEMETA_URL,
                    types = MEDIA_TYPES,
                    resources = listOf(
                        AddonResource("catalog"),
                        AddonResource("meta"),
                    ),
                    catalogs = listOf(
                        catalog("movie", "top", "Popular", search = true),
                        catalog("series", "top", "Popular", search = true),
                        catalog("movie", "imdbRating", "Featured"),
                        catalog("series", "imdbRating", "Featured"),
                        catalog("movie", "year", "New", requiredGenre = true),
                        catalog("series", "year", "New", requiredGenre = true),
                    ),
                ),
            ),
            BuiltInAddon(
                id = "torrentio",
                baseUrl = TORRENTIO_URL,
                fallback = AddonManifest(
                    id = "com.stremio.torrentio.addon",
                    name = "Torrentio",
                    baseUrl = TORRENTIO_URL,
                    types = MEDIA_TYPES,
                    idPrefixes = listOf("tt"),
                    resources = listOf(
                        AddonResource(
                            name = "stream",
                            types = MEDIA_TYPES,
                            idPrefixes = listOf("tt"),
                        ),
                    ),
                ),
            ),
        )

        fun catalog(
            type: String,
            id: String,
            name: String,
            search: Boolean = false,
            requiredGenre: Boolean = false,
        ): AddonCatalog = AddonCatalog(
            type = type,
            id = id,
            name = name,
            extraSupported = buildSet {
                add("skip")
                if (search) add("search")
                add("genre")
            },
            extraRequired = if (requiredGenre) setOf("genre") else emptySet(),
        )
    }
}

internal data class BuiltInAddon(
    val id: String,
    val baseUrl: String,
    val fallback: AddonManifest,
)
