package com.axolet.tandem.data

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Minimal suspending HTTP surface. Keeping it behind an interface makes the protocol and
 * repository logic testable on a plain JVM without a network or Android runtime.
 *
 * Only the two verbs the addon protocol and the Stremio engine need are supported.
 */
internal data class HttpResult(
    val code: Int,
    val body: String,
    val contentType: String?,
    /** Where the request actually landed after redirects; equal to the request URL normally. */
    val finalUrl: String = "",
)

internal interface HttpTransport {
    suspend fun execute(
        method: String,
        url: String,
        body: String? = null,
        contentType: String? = null,
        timeoutMs: Long = 15_000,
    ): HttpResult
}

/**
 * True when a request made securely was answered over an open connection. The client follows
 * redirects, HTTPS to HTTP included, so the address that answered is not necessarily the one
 * that was asked for, and what arrived is not the addon's.
 */
internal fun isDowngrade(requested: okhttp3.HttpUrl, answered: okhttp3.HttpUrl): Boolean =
    requested.isHttps && !answered.isHttps

internal class OkHttpTransport(
    private val client: OkHttpClient,
    /** Largest response body kept. Everything fetched through here is JSON; catalogs are a few hundred kilobytes at most. */
    private val maxBodyBytes: Long = MAX_BODY_BYTES,
) : HttpTransport {

    override suspend fun execute(
        method: String,
        url: String,
        body: String?,
        contentType: String?,
        timeoutMs: Long,
    ): HttpResult = withContext(Dispatchers.IO) {
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", USER_AGENT)
        val requestBody = body?.toRequestBody(
            (contentType ?: "application/json").toMediaType(),
        )
        builder.method(method.uppercase(), requestBody)
        val result = try {
            withTimeoutOrNull(timeoutMs) { await(builder.build()) }
        } catch (e: HttpTransportException) {
            throw e
        } catch (e: IOException) {
            throw HttpTransportException(friendlyNetworkMessage(e), e)
        } ?: throw HttpTransportException("The request timed out. Check your connection.")
        if (result.code !in 200..299) throw HttpStatusException(result.code, result.body)
        result
    }

    /**
     * Raw `okhttp`/DNS text ("Unable to resolve host …") is plumbing, not copy. Collapse the
     * network family into one sentence the UI can show per rail or full screen.
     */
    private fun friendlyNetworkMessage(error: IOException): String {
        val raw = error.message.orEmpty()
        val offline = error is java.net.UnknownHostException ||
            error is java.net.ConnectException ||
            error is java.net.SocketTimeoutException ||
            raw.contains("resolve host", true) ||
            raw.contains("no address associated", true) ||
            raw.contains("failed to connect", true) ||
            raw.contains("connect timed out", true) ||
            raw.contains("connection refused", true) ||
            raw.contains("network is unreachable", true)
        return if (offline) "Couldn't reach the network. Check your connection and try again."
        else "The connection dropped. Check your connection and try again."
    }

    private suspend fun await(request: Request): HttpResult =
        suspendCancellableCoroutine { continuation ->
            val call: Call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use {
                            if (!continuation.isActive) return
                            if (isDowngrade(request.url, it.request.url)) {
                                throw HttpTransportException("The response arrived over an open connection.")
                            }
                            val raw = it.body
                            // Read with a ceiling: an addon must not be able to make the app pull a
                            // body of any size into memory.
                            if (raw != null) {
                                if (raw.contentLength() > maxBodyBytes) throw HttpTransportException("The response is too large.")
                                if (raw.source().request(maxBodyBytes + 1)) throw HttpTransportException("The response is too large.")
                            }
                            HttpResult(
                                code = it.code,
                                body = raw?.string().orEmpty(),
                                contentType = it.header("Content-Type"),
                                finalUrl = it.request.url.toString(),
                            )
                        }
                    } catch (e: IOException) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                        return
                    }
                    continuation.resume(result)
                }
            })
        }

    companion object {
        const val USER_AGENT = "Tandem/1.0 (Android)"
        const val MAX_BODY_BYTES = 8L * 1024 * 1024
    }
}

internal open class HttpTransportException(message: String, cause: Throwable? = null) :
    IOException(message, cause)

internal class HttpStatusException(val code: Int, val responseBody: String) :
    IOException("HTTP $code")
