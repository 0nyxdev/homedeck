package com.homedeck.media

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface

private val MAC = Regex("([0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}")

/** Wake on LAN's packet for a card: six 0xFF bytes, then its address sixteen times. Null when [mac] isn't an address. */
internal fun magicPacket(mac: String): ByteArray? {
    if (!MAC.matches(mac)) return null
    val address = mac.split(':').map { it.toInt(16).toByte() }.toByteArray()
    return ByteArray(6) { -1 } + ByteArray(16 * 6) { address[it % 6] }
}

/**
 * Asks the PC with these network cards to wake. Nothing answers: it shows by the companion coming back.
 * False when it couldn't be sent. Only reaches a PC on the Show's own network.
 */
internal suspend fun wakePc(context: Context, macs: List<String>): Boolean = withContext(Dispatchers.IO) {
    val packets = macs.mapNotNull(::magicPacket)
    val cm = context.getSystemService(ConnectivityManager::class.java)
    // Tailscale may be the active network, and doesn't carry broadcasts.
    @Suppress("DEPRECATION") // the replacement is a callback, for one look
    val home = cm.allNetworks.firstOrNull {
        val c = cm.getNetworkCapabilities(it)
        c != null && !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }
    if (packets.isEmpty() || home == null) return@withContext false
    try {
        val everyone = cm.getLinkProperties(home)?.interfaceName?.let(NetworkInterface::getByName)
            ?.interfaceAddresses?.firstNotNullOfOrNull { it.broadcast } ?: InetAddress.getByName("255.255.255.255")
        DatagramSocket().use { socket ->
            home.bindSocket(socket)
            socket.broadcast = true
            // Wi-Fi doesn't repeat a lost broadcast.
            repeat(4) {
                packets.forEach { socket.send(DatagramPacket(it, it.size, everyone, 9)) }
                delay(300)
            }
        }
        true
    } catch (_: IOException) {
        false
    }
}
