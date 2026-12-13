package com.axolet.tandem.data

import android.content.Context
import com.axolet.tandem.sync.JoinLinks
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * One installed addon.
 *
 * [manifestJson] is the manifest exactly as the addon served it. Keeping the wire document
 * rather than a re-serialized model means the install survives an app update that teaches the
 * parser about new fields, and it is what gets handed back to the Stremio account unchanged.
 * [transportUrl] is the transport root: requests append `/manifest.json`, `/catalog/...` and the
 * rest of the protocol paths to it.
 */
@Serializable
data class InstalledAddon(
    val transportUrl: String,
    val manifestJson: String = "",
    val enabled: Boolean = true,
    val addedAt: Long = 0L,
    /** Resource names known at install time, so a request never fetches an unrelated manifest. */
    val resources: List<String> = emptyList(),
) {
    /** True when this addon advertises [resource]; the stored hint covers a missing manifest. */
    internal fun provides(resource: String): Boolean =
        resource in resources || manifest?.resources?.any { it.name == resource } == true

    internal val manifest: AddonManifest? by lazy {
        if (manifestJson.isBlank()) null
        else runCatching { AddonProtocol.parseManifest(transportUrl, manifestJson) }.getOrNull()
    }

    val name: String get() = manifest?.name ?: transportUrl
    val description: String get() = manifest?.description.orEmpty()
    val logo: String? get() = manifest?.logo
    val version: String get() = manifest?.version.orEmpty()
    val types: List<String> get() = manifest?.types?.sorted().orEmpty()
    val catalogs: Int get() = manifest?.catalogs?.size ?: 0
    val configurable: Boolean get() = manifest?.configurable == true
    val configurationRequired: Boolean get() = manifest?.configurationRequired == true
    val configureUrl: String get() = manifest?.configureUrl ?: "$transportUrl/configure"

    /** What the addon can actually do, in the order the UI lists it. */
    val capabilities: List<String>
        get() {
            val names = mutableListOf<String>()
            val resources = manifest?.resources.orEmpty().map { it.name }.distinct()
            if ("catalog" in resources) names.add("Catalogs")
            if ("meta" in resources) names.add("Details")
            if ("stream" in resources) names.add("Sources")
            if ("subtitles" in resources) names.add("Subtitles")
            return names
        }
}

/** The community list entry, before it is installed. */
data class AddonHubEntry(
    val transportUrl: String,
    val manifestJson: String,
    val name: String,
    val description: String,
    val logo: String?,
    val types: List<String>,
    val installed: Boolean,
)

/** What a pull from the account changed locally: new addons in, deleted ones out. */
internal data class AddonMerge(val added: Int, val removed: Int)

/**
 * The installed addon set, persisted on the phone and shared with the Stremio account.
 *
 * The default set is the same two addons the app has always shipped with: Cinemeta for catalogs
 * and metadata, Torrentio for sources. Everything else arrives from an install link or the
 * community list, and every change is written to the same `addonCollectionSet` collection the
 * Stremio apps use, so the phone and the desktop do not drift apart.
 */
internal class AddonStore(
    context: Context,
    private val transport: HttpTransport,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences("tandem.addons", Context.MODE_PRIVATE)
    private val json = AddonProtocol.json
    private val mutex = Mutex()

    /**
     * The set is read at request time from more than one place (Discover rails, sources, the
     * subtitle pass), so it is kept in memory after the first disk read. Writes go through [write]
     * and update this copy, which keeps a preferences read off the main thread.
     */
    @Volatile
    private var cached: List<InstalledAddon>? = null

    fun addons(): List<InstalledAddon> {
        cached?.let { return it }
        val raw = preferences.getString(KEY_ADDONS, null)
        val stored = raw?.let(::decode)
        // Seeding is a one-time event, not "the list looks empty": someone who removes every
        // addon meant it, and the sheet offers the community list to put one back.
        val seeded = preferences.getBoolean(KEY_SEEDED, false)
        val list = if (seeded) {
            stored.orEmpty()
        } else {
            defaults().also {
                preferences.edit()
                    .putString(KEY_ADDONS, encode(it))
                    .putBoolean(KEY_SEEDED, true)
                    .apply()
            }
        }
        // Parse each stored manifest once, here, so a later capability check does not parse a
        // JSON document on the main thread.
        list.forEach { addon -> runCatching { addon.manifest } }
        cached = list
        return list
    }

    /** Only enabled addons with a readable manifest are called at request time. */
    fun enabled(): List<InstalledAddon> = addons().filter { it.enabled && it.manifest != null }

    /**
     * Fetches the manifest, checks it is a manifest, and appends the addon to the set. A URL that
     * already installed the same transport updates that entry instead of adding a duplicate.
     */
    suspend fun install(rawUrl: String): InstalledAddon = mutex.withLock {
        val base = normalize(rawUrl)
            ?: throw AddonException(
                "Paste the addon's install link, starting with https://, like https://addon.example/manifest.json.",
            )
        val manifestJson = withContext(Dispatchers.IO) {
            try {
                transport.execute("GET", "$base/manifest.json", timeoutMs = INSTALL_TIMEOUT_MS).body
            } catch (e: IOException) {
                throw AddonException("Couldn't reach that addon. Check the link and your connection.", e)
            }
        }
        val manifest = try {
            AddonProtocol.parseManifest(base, manifestJson)
        } catch (e: AddonException) {
            throw AddonException("That link isn't a Stremio addon manifest.", e)
        }
        if (manifest.resources.isEmpty()) {
            throw AddonException("That addon doesn't offer catalogs, details, sources or subtitles.")
        }
        clearRemoved(base)
        val current = addons()
        val existing = current.firstOrNull { it.transportUrl.equals(base, ignoreCase = true) }
        if (existing != null) {
            val refreshed = existing.copy(
                manifestJson = manifestJson,
                enabled = true,
                resources = manifest.resources.map { it.name },
            )
            write(current.map { if (it === existing) refreshed else it })
            return@withLock refreshed
        }
        val entry = InstalledAddon(
            transportUrl = base,
            manifestJson = manifestJson,
            enabled = true,
            addedAt = clock(),
            resources = manifest.resources.map { it.name },
        )
        write(current + entry)
        entry
    }

    /** Replaces the stored manifest of an installed addon after a configuration round-trip. */
    suspend fun refresh(transportUrl: String) = mutex.withLock {
        val current = addons()
        val existing = current.firstOrNull { it.transportUrl == transportUrl } ?: return@withLock
        val body = withContext(Dispatchers.IO) {
            try {
                transport.execute("GET", "${existing.transportUrl}/manifest.json", timeoutMs = INSTALL_TIMEOUT_MS).body
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        } ?: return@withLock
        val parsed = runCatching { AddonProtocol.parseManifest(existing.transportUrl, body) }.getOrNull()
            ?: return@withLock
        write(
            current.map {
                if (it.transportUrl == transportUrl) {
                    it.copy(manifestJson = body, resources = parsed.resources.map { resource -> resource.name })
                } else {
                    it
                }
            },
        )
    }

    /**
     * Removes the addon and remembers the decision. The account collection is merged back on
     * every sync, so without this mark a removed addon would reappear moments later.
     */
    suspend fun remove(transportUrl: String) = mutex.withLock {
        write(addons().filterNot { it.transportUrl == transportUrl })
        markRemoved(transportUrl)
    }

    suspend fun setEnabled(transportUrl: String, enabled: Boolean) = mutex.withLock {
        write(addons().map { if (it.transportUrl == transportUrl) it.copy(enabled = enabled) else it })
    }

    /**
     * Moves one addon one place up or down. Order is meaningful: the source picker lists streams
     * in the same order the addons appear here, and Discover uses it for addon rails.
     */
    suspend fun move(transportUrl: String, up: Boolean) = mutex.withLock {
        val current = addons().toMutableList()
        val index = current.indexOfFirst { it.transportUrl == transportUrl }
        if (index < 0) return@withLock
        val target = if (up) index - 1 else index + 1
        if (target !in current.indices) return@withLock
        val entry = current.removeAt(index)
        current.add(target, entry)
        write(current)
    }

    /** The addon collection in Stremio's own `Descriptor` shape, for `addonCollectionSet`. */
    fun descriptors(): List<JsonObject> = addonDescriptors(addons())

    /**
     * Follows the account's set: adds what this phone is missing, takes the account's order for
     * the ones both have, and drops the ones the account no longer has. Order is meaningful (it
     * decides which source is offered first), so a reorder on another device lands here instead
     * of being pushed back over it.
     *
     * A local addon the account has never seen is kept and uploaded by the caller. One that was
     * uploaded before and is gone now was deleted on another device, so it is deleted here too.
     */
    suspend fun mergeRemote(remote: List<JsonObject>): AddonMerge = mutex.withLock {
        val current = addons()
        val result = mergeAddonLists(current, remote, removed(), uploaded(), clock())
        if (result.addons != current) write(result.addons)
        // The pull just read the account, so the account's keys are the truth from here on.
        preferences.edit().putStringSet(KEY_UPLOADED, result.onAccount).apply()
        AddonMerge(added = result.added, removed = result.removed)
    }

    /**
     * Records that the account now holds exactly the local set. A later pull can then tell a
     * brand-new local addon from one the account deliberately deleted.
     */
    suspend fun markUploaded() = mutex.withLock {
        preferences.edit()
            .putStringSet(KEY_UPLOADED, addons().map { it.transportUrl.lowercase() }.toSet())
            .apply()
    }

    /** The set the account is known to hold, from the last pull or the last successful push. */
    private fun uploaded(): Set<String> =
        preferences.getStringSet(KEY_UPLOADED, emptySet()).orEmpty().map { it.lowercase() }.toSet()

    /** The community list, cached for a few minutes so reopening the sheet is instant. */
    suspend fun hub(force: Boolean = false): List<AddonHubEntry> = withContext(Dispatchers.IO) {
        val cachedAt = hubCacheAt
        if (!force && hubCache != null && clock() - cachedAt < HUB_TTL_MS) return@withContext hubCache!!
        val body = try {
            transport.execute("GET", HUB_URL, timeoutMs = HUB_TIMEOUT_MS).body
        } catch (e: IOException) {
            throw AddonException("Couldn't reach the addon list. Check your connection.", e)
        }
        parseAddonHub(body, addons().map { it.transportUrl }.toSet()).also {
            hubCache = it
            hubCacheAt = clock()
        }
    }

    @Volatile
    private var hubCache: List<AddonHubEntry>? = null

    @Volatile
    private var hubCacheAt = 0L

    /**
     * Accepts a bare host, a manifest URL, a `stremio://` link and a `/configure` URL, because
     * that is what addon sites and the Stremio apps actually hand people.
     */
    internal fun normalize(raw: String): String? = normalizeAddonUrl(raw)

    private fun removed(): Set<String> =
        preferences.getStringSet(KEY_REMOVED, emptySet()).orEmpty().map { it.lowercase() }.toSet()

    private fun markRemoved(transportUrl: String) {
        val next = removed() + transportUrl.lowercase()
        preferences.edit().putStringSet(KEY_REMOVED, next).apply()
    }

    private fun clearRemoved(transportUrl: String) {
        val next = removed() - transportUrl.lowercase()
        preferences.edit().putStringSet(KEY_REMOVED, next).apply()
    }

    private fun write(list: List<InstalledAddon>) {
        val clean = list.distinctBy { it.transportUrl.lowercase() }
        clean.forEach { addon -> runCatching { addon.manifest } }
        cached = clean
        preferences.edit().putString(KEY_ADDONS, encode(clean)).apply()
    }

    private fun encode(list: List<InstalledAddon>): String =
        json.encodeToString(ListSerializer(InstalledAddon.serializer()), list)

    private fun decode(raw: String): List<InstalledAddon>? = runCatching {
        json.decodeFromString(ListSerializer(InstalledAddon.serializer()), raw)
    }.getOrNull()

    /**
     * The shipped set. Cinemeta's manifest lives in assets so the first catalog load works offline
     * and the stored document is byte-for-byte what the addon serves.
     */
    private fun defaults(): List<InstalledAddon> {
        val cinemeta = asset("addons/cinemeta.json")
        val torrentio = asset("addons/torrentio.json")
        val now = clock()
        return listOfNotNull(
            cinemeta?.let {
                InstalledAddon(CINEMETA_ADDON_URL, it, enabled = true, addedAt = now, resources = listOf("catalog", "meta"))
            },
            torrentio?.let {
                InstalledAddon(TORRENTIO_ADDON_URL, it, enabled = true, addedAt = now, resources = listOf("stream"))
            },
        )
    }

    private fun asset(path: String): String? = runCatching {
        appContext.assets.open(path).bufferedReader().use { it.readText() }
    }.getOrNull()

    private companion object {
        const val KEY_ADDONS = "installed"
        const val KEY_SEEDED = "seeded"
        const val KEY_REMOVED = "removed"
        const val KEY_UPLOADED = "uploaded"
        const val INSTALL_TIMEOUT_MS = 20_000L
        const val HUB_TIMEOUT_MS = 25_000L
        const val HUB_TTL_MS = 10 * 60 * 1000L
        const val HUB_URL = "https://api.strem.io/addonscollection.json"
    }
}

/**
 * Accepts a bare host, a manifest URL, a `stremio://` link and a `/configure` URL, because that
 * is what addon sites and the Stremio apps actually hand people. Returns the transport root.
 */
/** The outcome of one pull: the new local set, what changed, and what the account holds. */
internal data class AddonMergeResult(
    val addons: List<InstalledAddon>,
    val added: Int,
    val removed: Int,
    val onAccount: Set<String>,
)

/**
 * The pure half of [AddonStore.mergeRemote]: what the local set becomes after reading the
 * account's collection. Kept apart from storage so the mirroring rules stay testable.
 */
internal fun mergeAddonLists(
    current: List<InstalledAddon>,
    remote: List<JsonObject>,
    gone: Set<String>,
    uploaded: Set<String>,
    now: Long,
): AddonMergeResult {
    val byUrl = current.associateBy { it.transportUrl.lowercase() }
    val ordered = ArrayList<InstalledAddon>(current.size + remote.size)
    val seen = HashSet<String>()
    var added = 0
    for (descriptor in remote) {
        val raw = descriptor["transportUrl"]?.jsonPrimitive?.contentOrNull ?: continue
        val base = normalizeAddonUrl(raw) ?: continue
        val key = base.lowercase()
        if (key in gone || key in seen) continue
        seen += key
        val existing = byUrl[key]
        if (existing != null) {
            ordered += existing
            continue
        }
        val manifest = descriptor["manifest"] as? JsonObject ?: continue
        val body = manifest.toString()
        val parsed = runCatching { AddonProtocol.parseManifest(base, body) }.getOrNull() ?: continue
        if (parsed.resources.isEmpty()) continue
        ordered += InstalledAddon(
            transportUrl = base,
            manifestJson = body,
            enabled = true,
            addedAt = now,
            resources = parsed.resources.map { it.name },
        )
        added++
    }
    var removed = 0
    current.forEach { addon ->
        val key = addon.transportUrl.lowercase()
        if (key in seen) return@forEach
        if (key in uploaded) {
            removed++
        } else {
            // A fresh install that has not reached the account yet.
            ordered += addon
        }
    }
    return AddonMergeResult(ordered, added, removed, seen.toSet())
}

internal fun normalizeAddonUrl(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val withScheme = when {
        trimmed.startsWith("stremio://", ignoreCase = true) ->
            "https://" + trimmed.substringAfter("://")
        trimmed.startsWith("https://", ignoreCase = true) -> trimmed
        trimmed.startsWith("http://", ignoreCase = true) -> {
            // Plain HTTP is only for an addon on this phone or on a network of the user's own.
            // Reached on the public internet it would carry the manifest, the catalogs and any
            // key in its address in clear, so the link is refused like any other unusable one.
            if (isPrivateAddonHost(trimmed.substringAfter("://"))) trimmed else return null
        }
        // A host users copy from an addon site ("torrentio.strem.fun") is a link too.
        trimmed.contains('.') && !trimmed.contains(' ') && !trimmed.contains("://") ->
            "https://$trimmed"
        else -> return null
    }
    var base = withScheme.substringBefore('?').substringBefore('#').trimEnd('/')
    for (suffix in listOf("/manifest.json", "/configure")) {
        if (base.endsWith(suffix, ignoreCase = true)) {
            base = base.dropLast(suffix.length).trimEnd('/')
        }
    }
    if (base.length <= "https://".length) return null
    val parsed = base.toHttpUrlOrNull() ?: return null
    if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return null
    return base
}

/**
 * Whether a plain-HTTP addon address names this phone or a network of the user's own, which is
 * the only kind of addon that may be reached without encryption.
 */
internal fun isPrivateAddonHost(address: String): Boolean {
    val authority = address.substringBefore('/').substringBefore('?').substringBefore('#')
    val host = (if (authority.startsWith("[")) authority.substringBefore("]") + "]" else authority.substringBefore(':'))
        .lowercase()
    return host == "localhost" || host == "[::1]" || isLoopbackIpv4(host) || JoinLinks.isLanHost(host)
}

private val LOOPBACK_IPV4 = Regex("^127\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$")

private fun isLoopbackIpv4(host: String): Boolean {
    val match = LOOPBACK_IPV4.matchEntire(host) ?: return false
    val parts = match.groupValues.drop(1)
    if (parts.any { it.length > 1 && it.startsWith('0') }) return false
    return parts.all { it.toInt() <= 255 }
}

/** The two addons the app ships with: Cinemeta for catalogs and Torrentio for sources. */
internal const val CINEMETA_ADDON_URL = "https://v3-cinemeta.strem.io"
internal const val TORRENTIO_ADDON_URL = "https://torrentio.strem.fun"

internal fun isCoreAddon(transportUrl: String): Boolean =
    transportUrl.equals(CINEMETA_ADDON_URL, ignoreCase = true) ||
        transportUrl.equals(TORRENTIO_ADDON_URL, ignoreCase = true)

/**
 * The addon collection in Stremio's own `Descriptor` shape. The manifest is passed through as the
 * addon served it, so a field Tandem does not understand still round-trips to the account.
 */
internal fun addonDescriptors(list: List<InstalledAddon>): List<JsonObject> = list.map { addon ->
    val manifest = runCatching {
        AddonProtocol.json.parseToJsonElement(addon.manifestJson) as? JsonObject
    }.getOrNull() ?: buildJsonObject {
        put("id", addon.transportUrl)
        put("name", addon.transportUrl)
        put("resources", JsonArray(emptyList()))
        put("types", JsonArray(emptyList()))
    }
    buildJsonObject {
        put("transportUrl", "${addon.transportUrl}/manifest.json")
        put("transportName", "http")
        put("manifest", manifest)
    }
}

/**
 * The community list, filtered to what Tandem can actually use: an addon that browses films or
 * series and that has a readable manifest. Everything else would be a row that never answers.
 */
internal fun parseAddonHub(body: String, installed: Set<String>): List<AddonHubEntry> {
    val root = runCatching { AddonProtocol.json.parseToJsonElement(body) }.getOrNull()
    val array = when (root) {
        is JsonArray -> root
        is JsonObject -> root["addons"] as? JsonArray
        else -> null
    } ?: throw AddonException("The addon list came back unreadable.")
    val known = installed.map { it.lowercase() }.toSet()
    return array.mapNotNull { element ->
        val obj = element as? JsonObject ?: return@mapNotNull null
        val raw = obj["transportUrl"] as? JsonPrimitive ?: return@mapNotNull null
        val base = normalizeAddonUrl(raw.content) ?: return@mapNotNull null
        val manifest = obj["manifest"] as? JsonObject ?: return@mapNotNull null
        val parsed = runCatching {
            AddonProtocol.parseManifest(base, manifest.toString())
        }.getOrNull() ?: return@mapNotNull null
        // The hub carries anime and "other" addons too; Tandem browses films and series.
        if (parsed.types.none { it == "movie" || it == "series" || it == "all" }) return@mapNotNull null
        AddonHubEntry(
            transportUrl = base,
            manifestJson = manifest.toString(),
            name = parsed.name,
            description = parsed.description,
            logo = parsed.logo,
            types = parsed.types.sorted(),
            installed = base.lowercase() in known,
        )
    }
        .distinctBy { it.transportUrl.lowercase() }
        .sortedBy { it.name.lowercase() }
}
