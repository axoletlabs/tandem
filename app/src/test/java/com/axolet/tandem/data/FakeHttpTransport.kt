package com.axolet.tandem.data

import java.util.Collections

/** Records calls and answers from a lambda, so repository/engine tests need no sockets. */
internal class FakeHttpTransport(
    private val handler: suspend (Call) -> HttpResult,
) : HttpTransport {

    data class Call(
        val method: String,
        val url: String,
        val body: String?,
    )

    val calls: MutableList<Call> = Collections.synchronizedList(mutableListOf<Call>())

    override suspend fun execute(
        method: String,
        url: String,
        body: String?,
        contentType: String?,
        timeoutMs: Long,
    ): HttpResult {
        val call = Call(method, url, body)
        calls.add(call)
        return handler(call)
    }

    fun urls(): List<String> = synchronized(calls) { calls.map { it.url } }

    fun callsTo(fragment: String): List<Call> =
        synchronized(calls) { calls.filter { it.url.contains(fragment) } }
}

internal fun jsonResponse(body: String, code: Int = 200): HttpResult =
    HttpResult(code, body, "application/json")
