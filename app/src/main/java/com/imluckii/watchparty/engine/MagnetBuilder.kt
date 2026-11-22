package com.imluckii.watchparty.engine

import java.net.URLEncoder

/** Builds the magnet used to obtain metadata; trackers come from the selected stream. */
internal object MagnetBuilder {

    private val ALLOWED_PREFIXES = listOf("http://", "https://", "udp://")

    fun build(infoHash: String, trackers: List<String>): String {
        val hash = infoHash.trim().lowercase()
        require(HASH.matches(hash)) { "Invalid info hash" }
        val clean = trackers.asSequence()
            .map { it.trim().removePrefix("tracker:") }
            .filter { tracker ->
                tracker.isNotEmpty() && ALLOWED_PREFIXES.any { tracker.startsWith(it, true) }
            }
            .distinct()
            .toList()
        if (clean.isEmpty()) return "magnet:?xt=urn:btih:$hash"
        val extras = clean.joinToString("&") { "tr=${encode(it)}" }
        return "magnet:?xt=urn:btih:$hash&$extras"
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private val HASH = Regex("^[a-f0-9]{40}$")
}
