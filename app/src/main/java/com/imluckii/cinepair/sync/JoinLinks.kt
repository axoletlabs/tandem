package com.imluckii.cinepair.sync

/**
 * The payload that travels in the host's QR code and the manual-entry fallback.
 *
 * Two shapes are produced:
 *  - LAN room: `cinepair://192.168.1.20:8987/ABC123`
 *  - relay QR: `cinepair://join/ABC123`
 *
 * Parsing also accepts a bare six-character room code (relay) and the share-text form
 * `192.168.1.20:8987 ABC123`, matching `src/lib/joinLink.ts` plus the relay QR added for
 * the native app.
 */
object JoinLinks {

    private val LOCAL_URI = Regex(
        "^(?:cinepair|watchparty|wp)://([^\\s/:]+):(\\d{1,5})/([A-Za-z0-9]{6})/?$",
        RegexOption.IGNORE_CASE,
    )
    private val RELAY_URI = Regex(
        "^(?:cinepair|watchparty|wp)://join/([A-Za-z0-9]{6})/?$",
        RegexOption.IGNORE_CASE,
    )
    private val PLAIN_ADDRESS = Regex(
        "^([^\\s/:]+):(\\d{1,5})[\\s,;/|·-]*([A-Za-z0-9]{6})$",
    )
    private val BARE_CODE = Regex("^[A-Za-z0-9]{6}$")
    private val CODE = Regex("^[A-Z0-9]{6}$")
    private val HOST = Regex("^[a-z0-9.-]+$", RegexOption.IGNORE_CASE)

    fun parse(raw: String?): JoinTarget? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null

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
            "cinepair://$host:${target.port}/$code"
        } else {
            "cinepair://join/$code"
        }
    }

    /** Human copy shown under the QR code, for a guest who types instead of scans. */
    fun describe(target: JoinTarget): String {
        val host = target.host?.trim()
        return if (!host.isNullOrEmpty()) "${host}:${target.port}  ·  ${target.code.uppercase()}"
        else target.code.uppercase()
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
