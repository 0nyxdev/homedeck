package com.homedeck.alarm

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.IntentCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

// API 30 (the Echo Show) grants BLUETOOTH at install; API 31+ needs BLUETOOTH_CONNECT granted in app settings.
private fun allowed(context: Context) = Build.VERSION.SDK_INT < 31 ||
    context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

/** Paired (bonded) Bluetooth devices as MAC -> name, for the Settings picker. Empty when Bluetooth is off or missing. */
@SuppressLint("MissingPermission")
fun pairedDevices(context: Context): Map<String, String> = if (!allowed(context)) emptyMap() else runCatching {
    context.getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices.orEmpty()
        .associate { it.address to (it.name ?: it.address) }
}.getOrDefault(emptyMap())

private val SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

/** False only while Bluetooth is off or still starting, as it is for a while after the Show boots. */
internal fun bluetoothReady(context: Context): Boolean =
    !allowed(context) || context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled != false

/**
 * True when the paired phone is within Bluetooth range. Android has no "is this device near" call, so this
 * pages the phone with a connection attempt: the radio link (ACL) comes up if the phone is in range, even
 * when the phone then refuses the service. That link event is the signal; the socket result is ignored.
 * Bluetooth off or missing counts as in range, so a radio problem never silences alarms.
 */
@SuppressLint("MissingPermission")
suspend fun phoneInRange(context: Context, mac: String): Boolean {
    if (!allowed(context)) return true
    val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return true
    if (!adapter.isEnabled) return true
    val device = runCatching { adapter.getRemoteDevice(mac) }.getOrNull() ?: return true
    // Already linked (e.g. connected for audio): present.
    if (runCatching { device.javaClass.getMethod("isConnected").invoke(device) as Boolean }.getOrDefault(false)) return true

    val linked = CompletableDeferred<Unit>()
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val d = IntentCompat.getParcelableExtra(i, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            if (d?.address == mac) linked.complete(Unit)
        }
    }
    context.registerReceiver(receiver, IntentFilter(BluetoothDevice.ACTION_ACL_CONNECTED))
    return try {
        coroutineScope {
            val socket = AtomicReference<BluetoothSocket?>()
            val _ = launch(Dispatchers.IO) {
                val _ = runCatching {
                    val _ = runCatching { adapter.cancelDiscovery() }
                    device.createInsecureRfcommSocketToServiceRecord(SPP).also(socket::set).use { it.connect() }
                }
            }
            try {
                withTimeoutOrNull(15_000L) { linked.await() } != null
            } finally {
                // connect() ignores cancellation; closing the socket is what ends it. Left blocked, it would
                // hold this check open for good, and with it "phone away" and the paused alarms.
                val _ = runCatching { socket.get()?.close() }
            }
        }
    } finally {
        val _ = runCatching { context.unregisterReceiver(receiver) }
    }
}
