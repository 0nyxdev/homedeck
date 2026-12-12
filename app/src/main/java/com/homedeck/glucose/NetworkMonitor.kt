package com.homedeck.glucose

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network

/**
 * Calls [onNetworkAvailable] when the default network becomes available. Needs
 * ACCESS_NETWORK_STATE; without it [start] logs nothing and the poll loop falls back to timers.
 */
class NetworkMonitor(context: Context, private val onNetworkAvailable: () -> Unit) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = onNetworkAvailable()
    }
    private var registered = false

    fun start() {
        if (registered) return
        try {
            cm.registerDefaultNetworkCallback(callback)
            registered = true
        } catch (e: SecurityException) {
            // ACCESS_NETWORK_STATE not granted: timer-only retries.
        }
    }

    fun stop() {
        if (!registered) return
        registered = false
        val _ = runCatching { cm.unregisterNetworkCallback(callback) }
    }
}
