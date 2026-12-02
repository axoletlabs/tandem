package com.axolet.tandem.data

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * The addon data source, driven entirely by the installed addons' manifests.
 *
 * Nothing here knows the name of an addon. [installed] is the authoritative ordered set; a
 * resource is only requested from an addon whose manifest advertises it, and catalogs, metadata,
 * sources and subtitles all arrive through the same protocol. Every response is cached on disk,
 * duplicate in-flight requests share one network call, and all network work runs on
 * [Dispatchers.IO]. A live catalog is never replaced by invented data: when a source is
 * unreachable the caller receives the real (older) cached payload plus an explanation where the
 * model allows one, or an [AddonException] with a message fit for the UI.
 */
class AddonRepository internal constructor(
    cacheRoot: File,
    private val transport: HttpTransport,
    private val clock: () -> Long,
    private val installed: () -> List<InstalledAddon> = { DEFAULT_SET },
) {

    constructor(
        context: Context,
        client: OkHttpClient,
        installed: () -> List<InstalledAddon>,
    ) : this(
        cacheRoot = File(context.applicationContext.cacheDir, "addons"),
        transport = OkHttpTransport(client),
        clock = System::currentTimeMillis,
        installed = installed,
    )

    private val disk = DiskCache(cacheRoot, clock)

    private val memory = object : LinkedHashMap<String, DiskCache.Entry>(32, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, DiskCache.Entry>?,
        ): Boolean = size > MEMORY_ENTRIES
    }
    private val memoryLock = Any()

    private val inflight = HashMap<String, CompletableDeferred<CachedResponse>>()
    private val inflightLock = Any()

    /** Where a URL last landed after an upstream 307, so the hop is paid once, not every time. */
    private val redirects = ConcurrentHashMap<String, String>()

    private data class RefreshedManifest(val installed: InstalledAddon, val manifest: AddonManifest)

    private val refreshedManifests = ConcurrentHashMap<String, RefreshedManifest>()

    private data class CachedResponse(val body: String, val stale: Boolean, val error: String?)

    /**
     * Popular movies and series, their top-rated counterparts, and the honestly-labelled "New"
     * catalogs. A rail is only present when the addon actually advertises that catalog.
     * [onSnapshot] receives rows in display order, including loading slots for cache misses.
     */
    suspend fun home(
        onSnapshot: suspend (List<CatalogRail>) -> Unit = {},
    ): List<CatalogRail> = coroutineScope {
        val relevant = withContext(Dispatchers.IO) { installedFor("catalog") }
        val refresh = async(Dispatchers.IO) { loadManifests(relevant, refresh = true) }
        // The installed descriptors already tell us where to ask for catalogs. Refresh them
        // alongside those requests so a slow manifest cannot hold up the first rows.
        val knownTargets = withContext(Dispatchers.IO) { resolveRails(relevant.mapNotNull(::knownManifest)) }
        val knownRails = loadRails(knownTargets, onSnapshot)
        val manifests = refresh.await()
        val targets = withContext(Dispatchers.IO) { resolveRails(manifests) }
        if (targets.isEmpty()) {
            throw AddonException("The addons don't offer any browsable catalogs right now.")
        }
        if (targets == knownTargets) knownRails
        else loadRails(targets, onSnapshot, knownTargets.zip(knownRails).toMap())
    }

    /** Publish matching catalogs as they finish, then return the full ranked set. */
    suspend fun search(
        query: String,
        onPartial: suspend (List<MediaItem>) -> Unit = {},
    ): List<MediaItem> = coroutineScope {
        val term = cleanSearchInput(query)
        if (term.isEmpty()) return@coroutineScope emptyList()

        val entries = manifestsFor("catalog")
        val targets = entries.flatMap { manifest ->
            manifest.catalogs.mapNotNull { catalog ->
                if (!catalog.supportsSearch || catalog.type !in MEDIA_TYPES) return@mapNotNull null
                val extras = searchExtras(catalog, term) ?: return@mapNotNull null
                SearchTarget(manifest, catalog, extras)
            }
        }
        if (targets.isEmpty()) return@coroutineScope emptyList()

        val completed = Channel<Pair<Int, SearchOutcome>>(Channel.BUFFERED)
        targets.forEachIndexed { index, target ->
            launch(Dispatchers.IO) {
                completed.send(index to searchOne(target))
            }
        }
        val outcomes = arrayOfNulls<SearchOutcome>(targets.size)
        val ranker = CatalogSearch(term)
        var results = emptyList<MediaItem>()
        repeat(targets.size) {
            val (index, outcome) = completed.receive()
            outcomes[index] = outcome
            if (outcome.items.isNotEmpty()) {
                results = withContext(Dispatchers.Default) {
                    ranker.rankCatalogs(outcomes.filterNotNull().map { it.items })
                }
                if (it < targets.lastIndex) onPartial(results)
            }
        }
        if (results.isEmpty()) {
            // An empty movie catalog cannot stand in for a failed series catalog (or vice versa).
            val failures = targets.indices.filter { outcomes[it]?.error != null }
            val unavailable = failures.firstOrNull { index ->
                targets.indices.none {
                    targets[it].catalog.type == targets[index].catalog.type && outcomes[it]?.error == null
                }
            }
            if (unavailable != null) throw checkNotNull(outcomes[unavailable]?.error)
        }
        results
    }

    suspend fun meta(type: String, id: String): MediaItem = withContext(Dispatchers.IO) {
        val mediaType = normalizeType(type)
        val mediaId = id.trim()
        if (mediaId.isEmpty()) throw AddonException("That title is missing an id.")

        val entries = manifestsFor("meta")
        val prefixId = mediaId.substringBefore(':')
        val addons = entries.filter { it.supports("meta", mediaType, prefixId) }
        if (addons.isEmpty()) {
            throw AddonException("No addon can load details for this title.")
        }

        var last: AddonException? = null
        for (entry in addons) {
            try {
                val response = fetchRaw(
                    AddonProtocol.metaUrl(entry.baseUrl, mediaType, mediaId),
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
    suspend fun streams(type: String, id: String, refresh: Boolean = false): List<StreamOption> = coroutineScope {
        val mediaType = normalizeType(type)
        val mediaId = id.trim()
        if (mediaId.isEmpty()) throw AddonException("That title is missing an id.")

        val entries = manifestsFor("stream")
        val prefixId = mediaId.substringBefore(':')
        val addons = entries.filter { it.supports("stream", mediaType, prefixId) }
        if (addons.isEmpty()) {
            throw AddonException("No addon provides sources for this title.")
        }

        val outcomes = addons.map { entry ->
            async(Dispatchers.IO) { streamsOne(entry, mediaType, mediaId, refresh) }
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

    /**
     * Every subtitle the installed addons offer for one id. A failing subtitle addon is silent:
     * the film still plays, it just has no extra track from that source.
     */
    suspend fun subtitles(type: String, id: String): List<SubtitleOption> = coroutineScope {
        val mediaType = normalizeType(type)
        val mediaId = id.trim()
        if (mediaId.isEmpty()) return@coroutineScope emptyList()
        val entries = manifestsFor("subtitles")
        val prefixId = mediaId.substringBefore(':')
        val addons = entries.filter { it.supports("subtitles", mediaType, prefixId) }
        if (addons.isEmpty()) return@coroutineScope emptyList()
        addons.map { entry ->
            async(Dispatchers.IO) { subtitlesOne(entry, mediaType, mediaId) }
        }.awaitAll().flatten().distinctBy { it.id }
    }

    private suspend fun subtitlesOne(
        manifest: AddonManifest,
        type: String,
        id: String,
    ): List<SubtitleOption> = try {
        val response = fetchRaw(
            AddonProtocol.subtitlesUrl(manifest.baseUrl, type, id),
            SUBTITLE_TTL_MS,
            META_TIMEOUT_MS,
        )
        AddonProtocol.parseSubtitles(response.body).map { it.copy(addon = manifest.name) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        emptyList()
    }

    // ---------------------------------------------------------------------------------------
    // Manifests
    // ---------------------------------------------------------------------------------------

    private fun installedFor(resource: String): List<InstalledAddon> =
        installed().filter { it.enabled && it.provides(resource) }

    // A reinstalled or reconfigured addon supplies a new descriptor, so its previous refresh
    // must not take precedence over the newly installed manifest.
    private fun manifestCacheKey(addon: InstalledAddon): String =
        "manifest:${addon.transportUrl}\n${addon.addedAt}\n${addon.manifestJson}"

    private fun knownManifest(addon: InstalledAddon): AddonManifest? {
        refreshedManifests[addon.transportUrl]?.takeIf { it.installed == addon }?.let { return it.manifest }
        val saved = readCached(manifestCacheKey(addon), MANIFEST_TTL_MS) ?: return addon.manifest
        val parsed = runCatching { AddonProtocol.parseManifest(addon.transportUrl, saved.body) }.getOrNull()
            ?: return addon.manifest
        val concurrent = refreshedManifests.putIfAbsent(addon.transportUrl, RefreshedManifest(addon, parsed))
        return concurrent?.takeIf { it.installed == addon }?.manifest ?: parsed
    }

    private suspend fun manifestsFor(resource: String): List<AddonManifest> = withContext(Dispatchers.IO) {
        loadManifests(installedFor(resource), refresh = resource == "stream" || resource == "subtitles")
    }

    private suspend fun loadManifests(
        addons: List<InstalledAddon>,
        refresh: Boolean,
    ): List<AddonManifest> = coroutineScope {
        addons.map { addon ->
            async { if (refresh) loadManifest(addon) else knownManifest(addon) ?: loadManifest(addon) }
        }.awaitAll().filterNotNull()
    }

    private suspend fun loadManifest(addon: InstalledAddon): AddonManifest? {
        return try {
            val response = fetchRaw(
                "${addon.transportUrl}/manifest.json",
                MANIFEST_TTL_MS,
                MANIFEST_TIMEOUT_MS,
                cacheKey = manifestCacheKey(addon),
            )
            AddonProtocol.parseManifest(addon.transportUrl, response.body).also {
                refreshedManifests[addon.transportUrl] = RefreshedManifest(addon, it)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The stored manifest is the offline copy; it still describes real catalogs and
            // capabilities, so the addon keeps working while the network is away.
            knownManifest(addon)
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
        val url: String,
    )

    private fun resolveRails(manifests: List<AddonManifest>): List<RailTarget> {
        val resolved = ArrayList<RailTarget>()
        // Every catalog already surfaced, keyed by addon+type+id, so an addon rail cannot repeat
        // a planned rail just because the plan matched the same catalog under another name.
        val used = HashSet<String>()
        for (spec in RAIL_PLANS) {
            for (manifest in manifests) {
                val catalog = manifest.catalog(spec.type, spec.catalogId) ?: continue
                if (!manifest.supports("catalog", spec.type)) continue
                if (!used.add(catalogKey(manifest, catalog))) break
                val url = AddonProtocol.catalogUrl(manifest.baseUrl, catalog, railExtras(catalog))
                resolved += RailTarget(spec.key, spec.title, spec.type, url)
                break
            }
        }

        // Then every other catalog the installed addons advertise. This is what puts a community
        // addon's rows on Discover without any per-addon code.
        for (manifest in manifests) {
            for (catalog in manifest.catalogs) {
                if (catalog.type !in MEDIA_TYPES || !catalog.isPlain) continue
                val key = catalogKey(manifest, catalog)
                if (!used.add(key)) continue
                val kind = if (catalog.type == "movie") "Movies" else "Series"
                val title = if (catalog.name.contains(kind, ignoreCase = true)) {
                    catalog.name
                } else {
                    "${catalog.name} $kind"
                }
                resolved.add(
                    RailTarget(key, title, catalog.type, AddonProtocol.catalogUrl(manifest.baseUrl, catalog)),
                )
                if (resolved.size >= MAX_RAILS) return resolved
            }
        }
        return resolved
    }

    private fun catalogKey(manifest: AddonManifest, catalog: AddonCatalog): String =
        "${manifest.id}:${catalog.type}:${catalog.id}"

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

    private suspend fun loadRails(
        targets: List<RailTarget>,
        onSnapshot: suspend (List<CatalogRail>) -> Unit,
        loaded: Map<RailTarget, CatalogRail> = emptyMap(),
    ): List<CatalogRail> = coroutineScope {
        if (targets.isEmpty()) return@coroutineScope emptyList()
        val cached = targets.map { target ->
            async(homeCacheDispatcher) {
                if (target in loaded) null else {
                    val entry = readCached(target.url, CATALOG_TTL_MS)
                    entry to entry?.let { runCatching { parseRail(target, it.body) }.getOrNull() }
                }
            }
        }.awaitAll()
        val rows = targets.mapIndexed { index, target ->
            loaded[target] ?: cached[index]?.second ?: CatalogRail(target.key, target.title, target.type, loading = true)
        }.toMutableList()
        val pending = targets.indices.filter { index ->
            val (entry, preview) = cached[index] ?: return@filter false
            preview == null || entry?.isFresh(CATALOG_TTL_MS, clock()) != true
        }
        val completed = Channel<Pair<Int, CatalogRail>>(pending.size)
        for (index in pending) {
            launch(Dispatchers.IO) {
                val (entry, preview) = checkNotNull(cached[index])
                completed.send(index to loadRail(targets[index], entry, preview))
            }
        }
        // A warm launch can paint the entire saved feed in one pass.
        onSnapshot(rows.toList())
        var remaining = pending.size
        var firstBatch = true
        while (remaining > 0) {
            val before = rows.toList()
            val (index, rail) = completed.receive()
            rows[index] = rail
            remaining--
            while (remaining > 0) {
                val reply = completed.tryReceive().getOrNull()
                if (reply == null) {
                    // Coalesce the first burst. Later arrivals fill their slots immediately.
                    if (!firstBatch) break
                    firstBatch = false
                    delay(HOME_BATCH_MS)
                    continue
                }
                val (next, resolved) = reply
                rows[next] = resolved
                remaining--
            }
            if (rows != before) onSnapshot(rows.toList())
        }
        rows.toList()
    }

    private fun parseRail(target: RailTarget, body: String): CatalogRail =
        CatalogRail(target.key, target.title, target.type, AddonProtocol.parseCatalog(body, target.type))

    private suspend fun loadRail(
        target: RailTarget,
        entry: DiskCache.Entry?,
        preview: CatalogRail?,
    ): CatalogRail {
        return try {
            val response = refreshRaw(target.url, CATALOG_TIMEOUT_MS, entry?.body)
            val rail = preview?.takeIf { entry?.body == response.body } ?: parseRail(target, response.body)
            if (response.stale) rail.copy(error = staleMessage(response.error)) else rail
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

    private data class SearchTarget(
        val manifest: AddonManifest,
        val catalog: AddonCatalog,
        val extras: Map<String, String>,
    )

    private data class SearchOutcome(val items: List<MediaItem>, val error: AddonException?)

    private fun searchExtras(catalog: AddonCatalog, term: String): Map<String, String>? {
        val extras = mutableMapOf("search" to term)
        for (required in catalog.extraRequired) {
            if (required == "search") continue
            extras[required] = when (required) {
                "skip" -> "0"
                else -> catalog.extraOptions[required]?.firstOrNull() ?: return null
            }
        }
        return extras
    }

    private suspend fun searchOne(target: SearchTarget): SearchOutcome {
        return try {
            val url = AddonProtocol.catalogUrl(
                target.manifest.baseUrl,
                target.catalog,
                target.extras,
            )
            val response = fetchRaw(url, CATALOG_TTL_MS, CATALOG_TIMEOUT_MS)
            SearchOutcome(
                AddonProtocol.parseCatalog(response.body, target.catalog.type),
                response.error?.let { AddonException(it) },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            SearchOutcome(emptyList(), asAddonException(e))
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
        refresh: Boolean,
    ): StreamsOutcome {
        return try {
            val url = AddonProtocol.streamUrl(manifest.baseUrl, type, id)
            val response = if (refresh) {
                refreshRaw(url, STREAM_TIMEOUT_MS, staleBody = null)
            } else {
                fetchRaw(url, STREAM_TTL_MS, STREAM_TIMEOUT_MS)
            }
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

    private fun readCached(url: String, ttlMs: Long): DiskCache.Entry? {
        synchronized(memoryLock) { memory[url]?.takeIf { it.isFresh(ttlMs, clock()) } }?.let { return it }
        val saved = disk.read(url)
        return synchronized(memoryLock) {
            val now = clock()
            memory[url]?.takeIf { it.isFresh(ttlMs, now) } ?: saved?.also {
                if (it.isFresh(ttlMs, now)) memory[url] = it
            }
        }
    }

    private suspend fun fetchRaw(
        url: String,
        ttlMs: Long,
        timeoutMs: Long,
        cacheKey: String = url,
    ): CachedResponse =
        withContext(Dispatchers.IO) {
            val entry = readCached(cacheKey, ttlMs)
            if (entry?.isFresh(ttlMs, clock()) == true) {
                CachedResponse(entry.body, false, null)
            } else {
                refreshRaw(url, timeoutMs, entry?.body, cacheKey)
            }
        }

    private suspend fun refreshRaw(
        url: String,
        timeoutMs: Long,
        staleBody: String?,
        cacheKey: String = url,
    ): CachedResponse {
        var owner = false
        val deferred = synchronized(inflightLock) {
            val existing = inflight[cacheKey]
            if (existing != null) {
                existing
            } else {
                owner = true
                CompletableDeferred<CachedResponse>().also { inflight[cacheKey] = it }
            }
        }
        if (!owner) {
            return try {
                deferred.await()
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
            val target = pinnedUrl(url) ?: url
            val result = try {
                transport.execute("GET", target, timeoutMs = timeoutMs)
            } catch (e: HttpStatusException) {
                // A pinned host that has moved on is a stale mapping, not a dead addon: forget
                // it and ask the original URL once.
                if (target != url && e.code in 400..599) {
                    forgetRedirect(url)
                    transport.execute("GET", url, timeoutMs = timeoutMs)
                } else {
                    throw e
                }
            }
            if (result.finalUrl.isNotEmpty() && result.finalUrl != target) {
                rememberRedirect(url, result.finalUrl)
            }
            val body = result.body
            if (body.isBlank()) throw AddonException("The addon sent an unreadable response.")
            // Parsed once, by the caller. A second full DOM parse here doubled the cost of
            // every rail and every stream list for nothing.
            withContext(Dispatchers.IO) { disk.write(cacheKey, body) }
            synchronized(memoryLock) { memory[cacheKey] = DiskCache.Entry(body, clock()) }
            return CachedResponse(body, false, null).also { deferred.complete(it) }
        } catch (e: CancellationException) {
            deferred.completeExceptionally(IOException("Request cancelled.", e))
            throw e
        } catch (e: Exception) {
            val error = asAddonException(e)
            if (staleBody != null) {
                return CachedResponse(staleBody, true, error.message).also { deferred.complete(it) }
            }
            deferred.completeExceptionally(error)
            throw error
        } finally {
            synchronized(inflightLock) {
                if (inflight[cacheKey] === deferred) inflight.remove(cacheKey)
            }
        }
    }

    private suspend fun pinnedUrl(url: String): String? {
        redirects[url]?.let { return it }
        val stored = withContext(Dispatchers.IO) { disk.read(REDIRECT_PREFIX + url)?.body }
        if (!stored.isNullOrBlank()) redirects[url] = stored
        return stored?.takeIf { it.isNotBlank() }
    }

    private suspend fun rememberRedirect(from: String, to: String) {
        if (from == to || to.isBlank()) return
        redirects[from] = to
        withContext(Dispatchers.IO) { runCatching { disk.write(REDIRECT_PREFIX + from, to) } }
    }

    private fun forgetRedirect(url: String) {
        redirects.remove(url)
        disk.delete(REDIRECT_PREFIX + url)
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
        is kotlinx.serialization.SerializationException -> AddonException(
            "The addon sent an unreadable response.",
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
        const val REDIRECT_PREFIX = "redirect:"
        val MEDIA_TYPES = setOf("movie", "series")

        const val MANIFEST_TTL_MS = 24L * 60 * 60 * 1000
        const val CATALOG_TTL_MS = 10L * 60 * 1000
        const val META_TTL_MS = 30L * 60 * 1000
        const val STREAM_TTL_MS = 10L * 60 * 1000
        const val SUBTITLE_TTL_MS = 30L * 60 * 1000

        const val MANIFEST_TIMEOUT_MS = 4_000L
        const val CATALOG_TIMEOUT_MS = 12_000L
        const val HOME_BATCH_MS = 80L
        val homeCacheDispatcher = Dispatchers.IO.limitedParallelism(3)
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

        /**
         * Only used by the JVM tests and by any caller that has not wired the addon store, so a
         * networked run still knows which two addons to ask. The app always passes the store.
         */
        val DEFAULT_SET: List<InstalledAddon> = listOf(
            InstalledAddon(
                transportUrl = CINEMETA_URL,
                enabled = true,
                resources = listOf("catalog", "meta"),
            ),
            InstalledAddon(
                transportUrl = TORRENTIO_URL,
                enabled = true,
                resources = listOf("stream"),
            ),
        )

        const val MAX_RAILS = 12

    }
}
