package com.imluckii.cinepair.data

import android.content.Context
import java.io.IOException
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
    private val preferences = appContext.getSharedPreferences("cinepair.addons", Context.MODE_PRIVATE)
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
            ?: throw AddonException("Paste the addon's install link, like https://addon.example/manifest.json.")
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
            runCatching {
                transport.execute("GET", "${existing.transportUrl}/manifest.json", timeoutMs = INSTALL_TIMEOUT_MS).body
            }.getOrNull()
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
     * Adds the account's addons that this phone does not have yet. Returning the count lets the
     * account sheet say what changed instead of claiming a silent success.
     */
    suspend fun mergeRemote(remote: List<JsonObject>): Int = mutex.withLock {
        val current = addons().toMutableList()
        var added = 0
        val gone = removed()
        for (descriptor in remote) {
            val raw = descriptor["transportUrl"]?.jsonPrimitive?.contentOrNull ?: continue
            val base = normalize(raw) ?: continue
            if (base.lowercase() in gone) continue
            if (current.any { it.transportUrl.equals(base, ignoreCase = true) }) continue
            val manifest = descriptor["manifest"] as? JsonObject ?: continue
            val body = manifest.toString()
            val parsed = runCatching { AddonProtocol.parseManifest(base, body) }.getOrNull() ?: continue
            if (parsed.resources.isEmpty()) continue
            current.add(
                InstalledAddon(
                    transportUrl = base,
                    manifestJson = body,
                    enabled = true,
                    addedAt = clock(),
                    resources = parsed.resources.map { it.name },
                ),
            )
            added++
        }
        if (added > 0) write(current)
        added
    }

    /** The community list the Stremio clients show under Addons → Community. */
    suspend fun hub(): List<AddonHubEntry> = withContext(Dispatchers.IO) {
        val body = try {
            transport.execute("GET", HUB_URL, timeoutMs = HUB_TIMEOUT_MS).body
        } catch (e: IOException) {
            throw AddonException("Couldn't reach the addon list. Check your connection.", e)
        }
        parseAddonHub(body, addons().map { it.transportUrl }.toSet())
    }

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
                InstalledAddon(CINEMETA_URL, it, enabled = true, addedAt = now, resources = listOf("catalog", "meta"))
            },
            torrentio?.let {
                InstalledAddon(TORRENTIO_URL, it, enabled = true, addedAt = now, resources = listOf("stream"))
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
        const val INSTALL_TIMEOUT_MS = 20_000L
        const val HUB_TIMEOUT_MS = 25_000L
        const val CINEMETA_URL = "https://v3-cinemeta.strem.io"
        const val TORRENTIO_URL = "https://torrentio.strem.fun"
        const val HUB_URL = "https://api.strem.io/addonscollection.json"
    }
}

/**
 * Accepts a bare host, a manifest URL, a `stremio://` link and a `/configure` URL, because that
 * is what addon sites and the Stremio apps actually hand people. Returns the transport root.
 */
internal fun normalizeAddonUrl(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val withScheme = when {
        trimmed.startsWith("stremio://", ignoreCase = true) ->
            "https://" + trimmed.substringAfter("://")
        trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
        else -> return null
    }
    var base = withScheme.substringBefore('?').substringBefore('#').trimEnd('/')
    for (suffix in listOf("/manifest.json", "/configure")) {
        if (base.endsWith(suffix, ignoreCase = true)) {
            base = base.dropLast(suffix.length).trimEnd('/')
        }
    }
    if (base.length <= "https://".length) return null
    return base
}

/**
 * The addon collection in Stremio's own `Descriptor` shape. The manifest is passed through as the
 * addon served it, so a field Cinepair does not understand still round-trips to the account.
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
 * The community list, filtered to what Cinepair can actually use: an addon that browses films or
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
        // The hub carries anime and "other" addons too; Cinepair browses films and series.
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
