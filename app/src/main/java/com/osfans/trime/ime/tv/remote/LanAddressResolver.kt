// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.remote

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

data class LanAddress(val address: Inet4Address, val prefix: Int, val interfaceName: String) {
    fun accepts(peer: InetAddress): Boolean {
        if (peer !is Inet4Address || peer.isLoopbackAddress || prefix !in 1..32) return false
        val a = address.address
        val b = peer.address
        return (0 until prefix).all { bit ->
            val mask = 1 shl (7 - bit % 8)
            a[bit / 8].toInt() and mask == b[bit / 8].toInt() and mask
        }
    }
}

object LanAddressResolver {
    /** Deliberately excludes cellular, tunnel and VPN interfaces. No ADB address assumption. */
    fun resolve(): LanAddress? = NetworkInterface.getNetworkInterfaces()?.toList()
        ?.filter { it.isUp && !it.isLoopback && !it.isVirtual &&
            (it.name.startsWith("wlan") || it.name.startsWith("eth")) }
        ?.sortedBy { it.name }
        ?.flatMap { net -> net.interfaceAddresses.mapNotNull { entry ->
            val ip = entry.address
            if (ip is Inet4Address && ip.isSiteLocalAddress && entry.networkPrefixLength in 1..32) {
                LanAddress(ip, entry.networkPrefixLength.toInt(), net.name)
            } else null
        } }?.firstOrNull()
}
