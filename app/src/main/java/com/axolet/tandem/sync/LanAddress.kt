package com.axolet.tandem.sync

import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Finds the phone's Wi-Fi IPv4 address so the host QR can carry something a guest can dial.
 *
 * Prefers a private (site-local) address on a Wi-Fi-looking interface, then any private
 * address, then anything non-loopback. Returns null when the phone is not on a network.
 */
object LanAddress {

    fun find(): String? {
        val candidates = mutableListOf<Candidate>()
        val interfaces = try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        } catch (_: Exception) {
            emptyList()
        }

        for (nic in interfaces) {
            val usable = try {
                nic.isUp && !nic.isLoopback
            } catch (_: Exception) {
                false
            }
            if (!usable) continue

            val name = nic.name.lowercase()
            val wiFiLike = name.startsWith("wlan") || name.contains("wifi") ||
                name.startsWith("ap") || name.startsWith("eth")

            val addresses = try {
                nic.inetAddresses.toList()
            } catch (_: Exception) {
                emptyList()
            }
            for (address in addresses) {
                if (address !is Inet4Address) continue
                if (address.isLoopbackAddress || address.isLinkLocalAddress || address.isAnyLocalAddress) continue
                val host = address.hostAddress ?: continue
                // Only advertise addresses that guests' JoinLinks validation accepts (RFC1918 or
                // 100.64.0.0/10), so a host never prints a QR or share link that guests refuse.
                if (!JoinLinks.isLanHost(host)) continue
                val score = when {
                    wiFiLike && address.isSiteLocalAddress -> 0
                    address.isSiteLocalAddress -> 1
                    wiFiLike -> 2
                    else -> 3
                }
                candidates += Candidate(score, host)
            }
        }

        return candidates.minWithOrNull(
            compareBy<Candidate> { it.score }.thenBy { it.address },
        )?.address
    }

    private data class Candidate(val score: Int, val address: String)
}
