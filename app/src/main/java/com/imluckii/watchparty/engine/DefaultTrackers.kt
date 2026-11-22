package com.imluckii.watchparty.engine

/**
 * Announce and DHT fallbacks used when a room frame carries only an info hash.
 *
 * Stremio addons normally provide tracker `sources`; these are a safety net for relay guests and
 * for magnet-only room snapshots. DHT is the primary discovery path in that case.
 */
internal object DefaultTrackers {

    val PUBLIC: List<String> = listOf(
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.stealth.si:80/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "udp://tracker.openbittorrent.com:6969/announce",
        "udp://exodus.desync.com:6969/announce",
        "udp://tracker.dler.org:6969/announce",
    )

    const val DHT_ROUTERS =
        "router.bittorrent.com:6881,dht.transmissionbt.com:6881," +
            "router.utorrent.com:6881,dht.libtorrent.org:25401"
}
