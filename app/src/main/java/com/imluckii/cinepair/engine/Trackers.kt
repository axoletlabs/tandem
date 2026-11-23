package com.imluckii.cinepair.engine

/**
 * One sanitiser for tracker lists.
 *
 * Stremio addons carry announce URLs in `stream.sources` with the protocol's own `tracker:`
 * prefix (`tracker:udp://…`). A magnet builder strips it; handing the raw value to a torrent
 * server or to libtorrent's announce list makes it an invalid URL, which silently moves peer
 * discovery onto DHT, the slowest path. Both engines go through this object so they cannot drift.
 */
internal object Trackers {

    private val ALLOWED = listOf("http://", "https://", "udp://")

    fun clean(sources: List<String>): List<String> = sources.asSequence()
        .map { it.trim().removePrefix("tracker:").trim() }
        .filter { tracker -> tracker.isNotEmpty() && ALLOWED.any { tracker.startsWith(it, true) } }
        .distinct()
        .toList()

    /** The addon's trackers followed by the public fallback list, cleaned once. */
    fun withDefaults(sources: List<String>): List<String> =
        clean(sources + DefaultTrackers.PUBLIC)
}
