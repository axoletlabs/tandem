package com.imluckii.cinepair.engine

import java.net.URLEncoder

/** Builds the magnet used to obtain metadata; trackers come from the selected stream. */
internal object MagnetBuilder {

    fun build(infoHash: String, trackers: List<String>): String {
        val hash = infoHash.trim().lowercase()
        require(HASH.matches(hash)) { "Invalid info hash" }
        val clean = Trackers.clean(trackers)
        if (clean.isEmpty()) return "magnet:?xt=urn:btih:$hash"
        val extras = clean.joinToString("&") { "tr=${encode(it)}" }
        return "magnet:?xt=urn:btih:$hash&$extras"
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private val HASH = Regex("^[a-f0-9]{40}$")
}
