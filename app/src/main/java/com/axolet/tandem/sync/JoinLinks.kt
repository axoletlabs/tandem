package com.axolet.tandem.sync

import java.net.URLDecoder

/**
 * The payload that travels in the host's QR code, the share sheet and the universal link.
 *
 * The share link is a real HTTPS link so it renders as one in chats:
 *  - relay room: `https://tandem.axolet.com/j/ABC123`
 *  - LAN room:   `https://tandem.axolet.com/j/ABC123?h=192.168.1.20:8987`
 *
 * The custom scheme is the LAN fallback and parses only as `tandem://`:
 * `tandem://192.168.1.20:8987/ABC123`, `tandem://join/ABC123`. Parsing also
 * accepts a bare six-character room code (relay) and the share-text form
 * `192.168.1.20:8987 ABC123`.
 */
object JoinLinks {

    const val WEB_BASE = "https://tandem.axolet.com"
    const val WEB_HOST = "tandem.axolet.com"

    val WEB_HOSTS = listOf("tandem.axolet.com")

    private val HTTPS_URI = Regex(
        // HTTPS only: the verified App Link is what makes this link trustworthy. A plain-HTTP
        // address is not verified by Android and must not be treated as the same thing.
        "^https://(?:www\\.)?tandem\\.axolet\\.com/j/([A-Za-z0-9]{6})/?(?:\\?([^#\\s]*))?$",
        RegexOption.IGNORE_CASE,
    )
    private val LOCAL_URI = Regex(
        "^tandem://([^\\s/:]+):(\\d{1,5})/([A-Za-z0-9]{6})/?$",
        RegexOption.IGNORE_CASE,
    )
    private val RELAY_URI = Regex(
        "^tandem://join/([A-Za-z0-9]{6})/?$",
        RegexOption.IGNORE_CASE,
    )
    private val PLAIN_ADDRESS = Regex(
        "^([^\\s/:]+):(\\d{1,5})[\\s,;/|·-]*([A-Za-z0-9]{6})$",
    )
    private val BARE_CODE = Regex("^[A-Za-z0-9]{6}$")
    private val CODE = Regex("^[A-Z0-9]{6}$")
    private val HOST = Regex("^[a-z0-9.-]+$", RegexOption.IGNORE_CASE)
    private val HOST_PORT = Regex("^([^:\\s]+):(\\d{1,5})$")
    private val IPV4 = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$")
    private val HOME_NAMES = listOf(".local", ".lan", ".home", ".internal", ".home.arpa", ".localdomain")
    private val SINGLE_LABEL = Regex("[a-z0-9-]+")

    /**
     * Whether a link may send this phone to [host] for a room. The host part comes from links,
     * and anyone can write a link, so it may only name a neighbour: a private or shared-address
     * IPv4 (what a phone has on Wi-Fi, a hotspot or a VPN), or a name from a home name space
     * such as `.local` or `.home.arpa`. Loopback, link-local and public addresses are not
     * neighbours, and the relay path still works for anything left out.
     */
    internal fun isLanHost(host: String): Boolean {
        val lower = host.lowercase().removeSuffix(".")
        val suffix = HOME_NAMES.firstOrNull { lower.endsWith(it) }
        if (suffix != null) return lower.length > suffix.length && !lower.startsWith(".")
        // A name with no dot ("livingroom", "nas") only resolves on a home network. The one
        // such name that means this phone itself is left out.
        if (SINGLE_LABEL.matches(lower)) return lower != "localhost"
        val match = IPV4.matchEntire(host) ?: return false
        val parts = match.groupValues.drop(1)
        // The socket layer reads a leading zero as octal, so "010" is not 10.
        if (parts.any { it.length > 1 && it.startsWith('0') }) return false
        val octets = parts.map { it.toInt() }
        if (octets.any { it > 255 }) return false
        val (a, b) = octets
        return when (a) {
            10 -> true
            172 -> b in 16..31
            192 -> b == 168
            // 100.64.0.0/10 is the shared space carriers and VPNs hand out.
            100 -> b in 64..127
            else -> false
        }
    }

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
        if (host.isNotEmpty() && HOST.matches(host) && isLanHost(host)) {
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
        if (hasHost && (!HOST.matches(host) || !isLanHost(host))) return null
        return JoinTarget(
            code = cleanCode,
            host = if (hasHost) host else null,
            port = if (hasHost) portNumber else 8987,
        )
    }
}
