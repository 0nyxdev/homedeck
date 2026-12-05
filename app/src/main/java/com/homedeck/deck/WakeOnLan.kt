package com.homedeck.deck

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/** Standard magic packet: 6 x 0xFF then the MAC repeated 16 times, sent as UDP broadcast. */
object WakeOnLan {
    private val MAC_PART = Regex("[0-9A-Fa-f]{2}")

    /** Accepts "AA:BB:CC:DD:EE:FF" or "AA-BB-CC-DD-EE-FF". Throws IllegalArgumentException otherwise. */
    fun parseMac(mac: String): ByteArray {
        val parts = mac.trim().split(':', '-')
        require(parts.size == 6 && parts.all { MAC_PART.matches(it) }) { "MAC must be six hex pairs" }
        return ByteArray(6) { parts[it].toInt(16).toByte() }
    }

    fun magicPacket(mac: String): ByteArray {
        val m = parseMac(mac)
        return ByteArray(6 + 16 * 6) { i -> if (i < 6) 0xFF.toByte() else m[(i - 6) % 6] }
    }

    /**
     * Sends the packet. Success means the packet was sent, not that the device woke.
     */
    suspend fun send(mac: String, broadcast: String, port: Int): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(port in 1..65535) { "Port must be 1-65535" }
            val packet = magicPacket(mac)
            DatagramSocket().use { socket ->
                socket.broadcast = true
                socket.send(DatagramPacket(packet, packet.size, InetAddress.getByName(broadcast), port))
            }
        }.fold(
            onSuccess = { Result.success(Unit) },
            onFailure = { Result.failure(ActionException("Could not send wake packet", cause = it)) },
        )
    }
}
