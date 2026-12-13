package com.axolet.tandem.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.io.IOException
import java.net.URLEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * A failure from the Stremio account service. The message is written for the account sheet, so
 * callers show it instead of inventing their own explanation. [code] is the API error code when
 * the service answered; null means the request never reached it.
 */
class StremioApiException(
    message: String,
    val code: Long? = null,
    cause: Throwable? = null,
) : IOException(message, cause)

/** The signed-in Stremio account. Only [authKey] is a secret; the rest is display data. */
@Serializable
data class StremioAccount(
    val authKey: String,
    val email: String = "",
    val userId: String = "",
    /** Display name and picture the Stremio account publishes, when it has them. */
    val fullname: String = "",
    val avatar: String? = null,
    /** When this phone signed in, for the account header. 0 on an older stored session. */
    val signedInAt: Long = 0,
) {
    /** The best short name to show: the account name, else the email local part, else Stremio. */
    val displayName: String
        get() = fullname.trim().ifBlank {
            email.substringBefore('@').trim().ifBlank { "Stremio account" }
        }

    /** One or two letters for the monogram when no avatar is set. */
    val initials: String
        get() {
            val name = displayName
            val words = name.split(' ', '.').filter { it.isNotBlank() }
            return when {
                words.size >= 2 -> (words[0].first().uppercase() + words[1].first().uppercase())
                name.isNotBlank() -> name.first().uppercase().toString()
                else -> "S"
            }
        }
}

/**
 * Stores the Stremio session in EncryptedSharedPreferences: the auth key is a password-equivalent
 * bearer token, so it never sits in a plain preferences file. If the keystore is unavailable the
 * store reports that instead of falling back to plain text.
 */
class AccountStore(context: Context) {
    private val json = Json { ignoreUnknownKeys = true }

    private val preferences: SharedPreferences? = runCatching {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "tandem.account",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }.getOrNull()

    val secure: Boolean get() = preferences != null

    fun load(): StremioAccount? {
        val raw = preferences?.getString(KEY_SESSION, null) ?: return null
        return runCatching { json.decodeFromString<StremioAccount>(raw) }.getOrNull()
            ?.takeIf { it.authKey.isNotBlank() }
    }

    fun save(account: StremioAccount) {
        val target = preferences
            ?: throw StremioApiException("This phone can't store a sign-in securely, so Tandem can't sign in here.")
        target.edit().putString(KEY_SESSION, json.encodeToString(account)).apply()
    }

    fun clear() {
        preferences?.edit()?.remove(KEY_SESSION)?.apply()
    }

    private companion object {
        const val KEY_SESSION = "session"
    }
}

/**
 * The account half of the Stremio API used by the official clients.
 *
 * Every endpoint and body here mirrors Stremio/stremio-core (`src/types/api/request.rs` and
 * `src/models/ctx/`): `login` / `loginWithToken` for the session, `addonCollectionGet` and
 * `addonCollectionSet` for the addon set, and `datastoreGet` / `datastorePut` with the
 * `libraryItem` collection for library, watched and resume state. No Tandem-owned account or
 * server exists.
 */
internal class StremioAccountClient(
    private val transport: HttpTransport,
    private val baseUrl: String = API_URL,
    private val linkBaseUrl: String = LINK_URL,
) {
    suspend fun login(email: String, password: String): StremioAccount {
        val address = email.trim()
        if (address.isEmpty() || password.isEmpty()) {
            throw StremioApiException("Enter your Stremio email and password.")
        }
        val body = buildJsonObject {
            put("type", "Login")
            put("email", address)
            put("password", password)
            put("facebook", false)
        }
        return session(post("login", body))
    }

    suspend fun loginWithToken(raw: String): StremioAccount {
        val token = extractToken(raw)
            ?: throw StremioApiException(
                "Paste the whole sign-in token, or the JSON that contains it.",
            )
        val body = buildJsonObject {
            put("type", "LoginWithToken")
            put("token", token)
        }
        return session(post("loginWithToken", body))
    }

    /**
     * Asks Stremio's Link API for a password-free sign-in code, the flow the official Stremio
     * clients offer. The user approves the returned [StremioLink.link] on Stremio's own site;
     * Tandem only polls [linkRead] for the session key.
     */
    suspend fun linkCreate(): StremioLink {
        val root = get(linkBaseUrl + "create?type=Create")
        val body = (root["result"] as? JsonObject) ?: root
        val error = body["error"] as? JsonObject
        if (error != null) {
            val errorCode = (error["code"] as? JsonPrimitive)?.longOrNull
            throw StremioApiException(apiMessage(error, errorCode), errorCode)
        }
        val code = body["code"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val link = body["link"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (code.isEmpty() || !link.startsWith("https://")) {
            throw StremioApiException("Stremio didn't send a sign-in link. Try again.")
        }
        return StremioLink(
            code = code,
            link = link,
            qrcode = body["qrcode"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty(),
        )
    }

    /**
     * One read of a link sign-in. Stremio answers error 101 while nobody has approved the code
     * yet and the session key once somebody has; any other API error is final. A request that
     * never reaches Stremio is [StremioLinkRead.Unreachable] so the wait can retry it.
     */
    suspend fun linkRead(code: String): StremioLinkRead {
        val trimmed = code.trim()
        if (trimmed.isEmpty()) {
            return StremioLinkRead.Failed("Stremio didn't send a sign-in code. Try again.")
        }
        val root = try {
            get(linkBaseUrl + "read?type=Read&code=" + URLEncoder.encode(trimmed, "UTF-8"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            return StremioLinkRead.Unreachable(transportMessage(e))
        }
        val body = (root["result"] as? JsonObject) ?: root
        val error = body["error"] as? JsonObject
        if (error != null) {
            val errorCode = (error["code"] as? JsonPrimitive)?.longOrNull
            if (errorCode == LINK_PENDING_CODE) return StremioLinkRead.Pending
            return StremioLinkRead.Failed(apiMessage(error, errorCode))
        }
        val key = body["authKey"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: return StremioLinkRead.Failed("Stremio didn't send a session key. Try again.")
        return StremioLinkRead.AuthKey(key)
    }

    /** Ends the session server-side. A dead session is already signed out, so failures are quiet. */
    suspend fun logout(account: StremioAccount) {
        try {
            post("logout", buildJsonObject {
                put("type", "Logout")
                put("authKey", account.authKey)
            })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A dead session is already signed out.
        }
    }

    /**
     * Every library record, including removed tombstones and temp items. `all=true` is what the
     * official client sends after sign-in (see `authenticate` in stremio-core's ctx model).
     */
    suspend fun libraryItems(account: StremioAccount): List<StremioLibraryItem> {
        val body = buildJsonObject {
            put("authKey", account.authKey)
            put("collection", LIBRARY_COLLECTION)
            put("all", true)
            putJsonArray("ids") { }
        }
        val result = post("datastoreGet", body)
        val array = result as? JsonArray
            ?: throw StremioApiException("Stremio sent the library in a shape Tandem can't read.")
        return array.mapNotNull { element ->
            runCatching { AddonProtocol.json.decodeFromJsonElement(StremioLibraryItem.serializer(), element) }
                .getOrNull()
                ?.takeIf { it.id.isNotBlank() }
        }
    }

    /** One `datastorePut` for a batch of changed records, exactly as stremio-core does. */
    suspend fun pushLibraryItems(account: StremioAccount, items: List<StremioLibraryItem>) {
        if (items.isEmpty()) return
        items.chunked(WRITE_BATCH).forEach { batch ->
            val body = buildJsonObject {
                put("authKey", account.authKey)
                put("collection", LIBRARY_COLLECTION)
                put("changes", AddonProtocol.json.encodeToJsonElement(
                    kotlinx.serialization.builtins.ListSerializer(StremioLibraryItem.serializer()),
                    batch,
                ))
            }
            post("datastorePut", body)
        }
    }

    /** The addon set the Stremio apps share. Descriptors are kept as raw JSON on purpose. */
    suspend fun addons(account: StremioAccount): List<JsonObject> {
        val body = buildJsonObject {
            put("type", "AddonCollectionGet")
            put("authKey", account.authKey)
            put("update", true)
        }
        val result = post("addonCollectionGet", body) as? JsonObject
            ?: throw StremioApiException("Stremio sent the addon list in a shape Tandem can't read.")
        return (result["addons"] as? JsonArray).orEmpty()
            .mapNotNull { it as? JsonObject }
    }

    suspend fun setAddons(account: StremioAccount, addons: List<JsonObject>) {
        val body = buildJsonObject {
            put("type", "AddonCollectionSet")
            put("authKey", account.authKey)
            put("addons", JsonArray(addons))
        }
        post("addonCollectionSet", body)
    }

    /**
     * A bare auth key, a quoted key, or the JSON blob Stremio's web session export contains.
     * Returns null when no plausible key is present so the sheet can explain the paste.
     */
    internal fun extractToken(raw: String): String? {
        val trimmed = raw.trim().trim('"').trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("{")) {
            val parsed = runCatching { AddonProtocol.json.parseToJsonElement(trimmed).jsonObject }.getOrNull()
            val direct = parsed?.get("authKey")?.jsonPrimitive?.contentOrNull
                ?: parsed?.get("token")?.jsonPrimitive?.contentOrNull
            return direct?.trim()?.takeIf { it.length >= MIN_TOKEN_LENGTH }
        }
        val match = AUTH_KEY_PATTERN.find(trimmed)?.groupValues?.getOrNull(1)?.trim()
        val candidate = match ?: trimmed
        return candidate.takeIf { it.length >= MIN_TOKEN_LENGTH && !it.contains(' ') }
    }

    private suspend fun session(result: JsonElement): StremioAccount {
        val objectResult = result as? JsonObject
            ?: throw StremioApiException("Stremio sent the sign-in in a shape Tandem can't read.")
        val key = objectResult["authKey"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: throw StremioApiException("Stremio signed in without a session key. Try again.")
        val user = objectResult["user"] as? JsonObject
        return StremioAccount(
            authKey = key,
            email = user?.get("email")?.jsonPrimitive?.contentOrNull.orEmpty(),
            userId = user?.get("_id")?.jsonPrimitive?.contentOrNull.orEmpty(),
            fullname = user?.get("fullname")?.jsonPrimitive?.contentOrNull.orEmpty(),
            avatar = user?.get("avatar")?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("http") },
            signedInAt = System.currentTimeMillis(),
        )
    }

    /** GETs [url] and parses the envelope, keeping Stremio's own error codes for the caller. */
    private suspend fun get(url: String): JsonObject {
        val response = try {
            transport.execute(method = "GET", url = url, timeoutMs = TIMEOUT_MS)
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpStatusException) {
            throw StremioApiException(httpMessage(e.code), e.code.toLong(), e)
        } catch (e: IOException) {
            throw StremioApiException(
                e.message?.takeIf { it.isNotBlank() }
                    ?: "Couldn't reach Stremio. Check your connection and try again.",
                null,
                e,
            )
        }
        return runCatching { AddonProtocol.json.parseToJsonElement(response.body).jsonObject }
            .getOrElse { throw StremioApiException("Stremio sent an unreadable response.") }
    }

    /** POSTs a request and unwraps `result`, translating Stremio's `error` envelope into copy. */
    private suspend fun post(path: String, body: JsonObject): JsonElement {
        val response = try {
            transport.execute(
                method = "POST",
                url = baseUrl + path,
                body = body.toString(),
                contentType = "application/json",
                timeoutMs = TIMEOUT_MS,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpStatusException) {
            throw StremioApiException(httpMessage(e.code), e.code.toLong(), e)
        } catch (e: IOException) {
            throw StremioApiException(
                e.message?.takeIf { it.isNotBlank() }
                    ?: "Couldn't reach Stremio. Check your connection and try again.",
                null,
                e,
            )
        }
        val root = runCatching { AddonProtocol.json.parseToJsonElement(response.body).jsonObject }
            .getOrElse { throw StremioApiException("Stremio sent an unreadable response.") }
        val error = root["error"] as? JsonObject
        if (error != null) {
            val code = (error["code"] as? JsonPrimitive)?.longOrNull
            throw StremioApiException(apiMessage(error, code), code)
        }
        return root["result"] ?: throw StremioApiException("Stremio sent an empty response.")
    }

    private fun apiMessage(error: JsonObject, code: Long?): String {
        val message = error["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val lower = message.lowercase()
        return when {
            code == 3L || lower.contains("passphrase") || lower.contains("password") ->
                "That email and password don't match a Stremio account."
            lower.contains("not verified") || lower.contains("verify your email") ->
                "Stremio needs you to verify your email before signing in."
            lower.contains("session does not exist") || lower.contains("session expired") ||
                lower.contains("invalid token") || lower.contains("bad token") ->
                "That Stremio sign-in has expired. Sign in again."
            lower.contains("sync disabled") ->
                "Sync is turned off for this Stremio account."
            lower.contains("user does not exist") || lower.contains("not found") ->
                "That Stremio account was not found."
            lower.contains("rate limit") || lower.contains("too many") ->
                "Stremio is asking to slow down. Try again in a minute."
            code != null -> "Stremio couldn't do that (error $code)."
            else -> message.takeIf { it.isNotBlank() } ?: "Stremio couldn't do that."
        }
    }

    /** Network and parse failures get one readable sentence, never raw plumbing text. */
    private fun transportMessage(error: IOException): String =
        error.message?.takeIf { it.isNotBlank() }
            ?: "Couldn't reach Stremio. Check your connection and try again."

    private fun httpMessage(code: Int): String = when (code) {
        in 500..599 -> "Stremio is having trouble. Try again in a moment."
        401, 403 -> "Stremio refused that sign-in."
        429 -> "Stremio is asking to slow down. Try again in a minute."
        else -> "Stremio answered with an error ($code)."
    }

    private companion object {
        const val API_URL = "https://api.strem.io/api/"
        const val LINK_URL = "https://link.stremio.com/api/v2/"
        const val LIBRARY_COLLECTION = "libraryItem"
        const val WRITE_BATCH = 40
        const val TIMEOUT_MS = 25_000L
        const val MIN_TOKEN_LENGTH = 8

        /** Stremio's "Invalid or expired token": the code is real but not approved yet. */
        const val LINK_PENDING_CODE = 101L
        val AUTH_KEY_PATTERN = Regex("\"authKey\"\\s*:\\s*\"([^\"]+)\"")
    }
}
