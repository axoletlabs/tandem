package com.axolet.tandem.data

import android.os.SystemClock
import android.util.Log
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import okhttp3.Dns

/**
 * The system resolver, with IPv4 addresses moved ahead of IPv6 ones.
 *
 * Measured on the real phone (Dec 2026, Airtel 5G): `images.metahub.space` resolves to
 * `2a03:90c0:321:2803::254` first, and every TCP connect to that address was black-holed until the
 * ten second connect timeout. A rail of posters therefore sat grey for ten seconds and then filled
 * in all at once, while the IPv4 address for the very same host answered in milliseconds. Trying
 * the v4 address first removes the stall, and it costs nothing on a healthy network: IPv6-only
 * hosts still get their only address, and the order inside each family is untouched.
 */
internal class Ipv4FirstDns(
    /** One line per host while debugging artwork; the catalog client stays quiet. */
    private val logHosts: Boolean = false,
    private val tag: String = "TandemImages",
) : Dns {

    override fun lookup(hostname: String): List<InetAddress> {
        val startedAt = SystemClock.elapsedRealtime()
        val resolved = Dns.SYSTEM.lookup(hostname)
        val elapsed = SystemClock.elapsedRealtime() - startedAt
        // Stable sort: addresses keep the system's order within each family.
        val ordered = resolved.sortedBy { if (it is Inet4Address) 0 else 1 }
        if (logHosts) {
            // Hostnames come from addon catalogs, so stop recording new hosts once full rather
            // than letting the map grow unbounded or wiping what was already seen.
            val first = logged.size < MAX_LOGGED && logged.putIfAbsent(hostname, true) == null
            if (first || elapsed >= SLOW_LOOKUP_MS) {
                val summary = ordered.joinToString(",") { address ->
                    val family = if (address is Inet4Address) "v4" else "v6"
                    "$family:${address.hostAddress}"
                }
                Log.i(tag, "artwork dns $hostname -> $summary in $elapsed ms")
            }
        }
        return ordered
    }

    private companion object {
        const val SLOW_LOOKUP_MS = 400L
        const val MAX_LOGGED = 256
        val logged = ConcurrentHashMap<String, Boolean>()
    }
}
