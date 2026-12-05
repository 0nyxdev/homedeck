package com.homedeck.web

import android.content.Context
import android.net.ConnectivityManager
import java.net.Inet4Address
import java.security.SecureRandom

/** No 0/O/1/I/L: the code is read off the screen and typed on a PC. 10 chars ≈ 50 bits. */
private const val CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"

fun newAccessCode(length: Int = 10): String {
    val random = SecureRandom()
    return String(CharArray(length) { CODE_ALPHABET[random.nextInt(CODE_ALPHABET.length)] })
}

/** The device's IPv4 address on the active network, for showing the dashboard URL. */
fun localIpv4(context: Context): String? {
    val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
    val props = cm.getLinkProperties(cm.activeNetwork) ?: return null
    return props.linkAddresses.map { it.address }.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
}
