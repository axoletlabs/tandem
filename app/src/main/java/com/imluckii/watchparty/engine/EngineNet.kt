package com.imluckii.watchparty.engine

import java.net.Inet4Address
import java.net.NetworkInterface

/** Finds the address a guest phone on the same LAN can use to reach this one. */
internal object EngineNet {

    fun lanAddress(): String? {
        val candidates = try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        } catch (e: Exception) {
            emptyList()
        }
        return candidates
            .asSequence()
            .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
            .flatMap { network ->
                val name = network.name.orEmpty()
                network.inetAddresses.toList()
                    .asSequence()
                    .filterIsInstance<Inet4Address>()
                    .filter {
                        !it.isLoopbackAddress &&
                            !it.isLinkLocalAddress &&
                            it.isSiteLocalAddress
                    }
                    .map { name to it.hostAddress.orEmpty() }
            }
            .filter { it.second.isNotEmpty() }
            .maxByOrNull { (name, _) ->
                when {
                    name.startsWith("wlan") -> 4
                    name.startsWith("ap") -> 3
                    name.startsWith("eth") -> 2
                    else -> 1
                }
            }
            ?.second
    }
}
