package com.axolet.tandem.sync

import java.net.URLDecoder

/**
 * The payload that travels in the host's QR code, the share sheet and the universal link.
 *
 * The share link is a real HTTPS link so it renders as one in chats:
 *  - relay room: `https://tandem.axolet.com/j/ABC123`
 *  - LAN room:   `https://tandem.axolet.com/j/ABC123?h=192.168.1.20:8987`
 *
 * The hosts from the app's previous names (`cinepair.axolet.com`, `cinepair.imlucky.me`) keep
 * parsing, so links shared before the Tandem rename keep working. The custom scheme is kept as
 * a LAN fallback and still parses in every spelling: `tandem://192.168.1.20:8987/ABC123`,
 * `cinepair://join/ABC123`. Parsing also
 * accepts a bare six-character room code (relay) and the share-text form
 * `192.168.1.20:8987 ABC123`.
 */
object JoinLinks {

    const val WEB_BASE = "https://tandem.axolet.com"
    const val WEB_HOST = "tandem.axolet.com"

    /** New host first; the previous hosts are still accepted for links already in the wild. */
    val WEB_HOSTS = listOf("tandem.axolet.com", "cinepair.axolet.com", "cinepair.imlucky.me")

    private val HTTPS_URI = Regex(
        "^https?://(?:www\\.)?(?:tandem\\.axolet\\.com|cinepair\\.(?:axolet\\.com|imlucky\\.me))/j/([A-Za-z0-9]{6})/?(?:\\?([^#\\s]*))?$",
        RegexOption.IGNORE_CASE,
    )
    private val LOCAL_URI = Regex(
        "^(?:tandem|cinepair|watchparty|wp)://([^\\s/:]+):(\\d{1,5})/([A-Za-z0-9]{6})/?$",
        RegexOption.IGNORE_CASE,
    )
    private val RELAY_URI = Regex(
        "^(?:tandem|cinepair|watchparty|wp)://join/([A-Za-z0-9]{6})/?$",
        RegexOption.IGNORE_CASE,
    )
    private val PLAIN_ADDRESS = Regex(
        "^([^\\s/:]+):(\\d{1,5})[\\s,;/|·-]*([A-Za-z0-9]{6})$",
    )
    private val BARE_CODE = Regex("^[A-Za-z0-9]{6}$")
    private val CODE = Regex("^[A-Z0-9]{6}$")
    private val HOST = Regex("^[a-z0-9.-]+$", RegexOption.IGNORE_CASE)
    private val HOST_PORT = Regex("^([^:\\s]+):(\\d{1,5})$")

    fun parse(raw: String?): JoinTarget? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null

        HTTPS_URI.matchEntire(value)?.let { match ->
            val code = match.groupValues[1].uppercase()
            if (!CODE.matches(code)) return null
            val hostHint = match.groupValues[2]
                .split('&')
                .firstOrNull { it.substringBefore('=').equals("h", ignoreCase = true) }
                ?.substringAfter('=', "")
                ?.takeIf { it.isNotBlank() }
            return if (hostHint == null) JoinTarget(code = code) else settleHint(code, hostHint)
        }
        LOCAL_URI.matchEntire(value)?.let { match ->
            return settle(match.groupValues[1], match.groupValues[2], match.groupValues[3], hasHost = true)
        }
        RELAY_URI.matchEntire(value)?.let { match ->
            val code = match.groupValues[1].uppercase()
            return if (CODE.matches(code)) JoinTarget(code = code) else null
        }
        PLAIN_ADDRESS.matchEntire(value)?.let { match ->
            return settle(match.groupValues[1], match.groupValues[2], match.groupValues[3], hasHost = true)
        }
        if (BARE_CODE.matches(value)) {
            val code = value.uppercase()
            return if (CODE.matches(code)) JoinTarget(code = code) else null
        }
        return null
    }

    fun encode(target: JoinTarget): String {
        val code = target.code.trim().uppercase()
        val host = target.host?.trim()
        return if (!host.isNullOrEmpty()) {
            "$WEB_BASE/j/$code?h=$host:${target.port}"
        } else {
            "$WEB_BASE/j/$code"
        }
    }

    /** Human copy shown under the QR code, for a guest who types instead of scans. */
    fun describe(target: JoinTarget): String {
        val host = target.host?.trim()
        return if (!host.isNullOrEmpty()) "${host}:${target.port}  ·  ${target.code.uppercase()}"
        else target.code.uppercase()
    }

    /**
     * The `?h=` hint is advisory: a bad hint must not turn a valid HTTPS code into an error, so
     * an unreadable one falls back to the relay path.
     */
    private fun settleHint(code: String, rawHint: String): JoinTarget {
        val hint = runCatching { URLDecoder.decode(rawHint, "UTF-8") }.getOrDefault(rawHint)
        HOST_PORT.matchEntire(hint)?.let { match ->
            return settle(match.groupValues[1], match.groupValues[2], code, hasHost = true)
                ?: JoinTarget(code = code)
        }
        val host = hint.substringBefore(':')
        if (host.isNotEmpty() && HOST.matches(host)) {
            val port = hint.substringAfter(':', "").toIntOrNull()
            return JoinTarget(code = code, host = host, port = port?.takeIf { it in 1..65535 } ?: 8987)
        }
        return JoinTarget(code = code)
    }

    private fun settle(host: String, port: String, code: String, hasHost: Boolean): JoinTarget? {
        val portNumber = port.toIntOrNull() ?: return null
        if (portNumber !in 1..65535) return null
        val cleanCode = code.uppercase()
        if (!CODE.matches(cleanCode)) return null
        if (hasHost && !HOST.matches(host)) return null
        return JoinTarget(
            code = cleanCode,
            host = if (hasHost) host else null,
            port = if (hasHost) portNumber else 8987,
        )
    }
}
