package com.homedeck.admin

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log

/** Device owner receiver. Made owner once over adb (see docs); it hides and shows Tailscale, and turns the display off. */
class HomeDeckAdmin : DeviceAdminReceiver()

/**
 * Hands device ownership back, for a full reset: Android refuses `pm clear` on the device owner.
 * Tailscale is shown first, since nothing could show it again once HomeDeck is no longer owner.
 * Sent only over adb (DUMP permission):
 * `adb shell am broadcast -n com.homedeck/.admin.ReleaseOwnerReceiver`
 */
class ReleaseOwnerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val dpm = context.getSystemService(DevicePolicyManager::class.java) ?: return
        if (!dpm.isDeviceOwnerApp(context.packageName)) return
        RemoteSupport.apply(context, on = true)
        dpm.clearDeviceOwnerApp(context.packageName)
        Log.i("RemoteSupport", "Device owner released")
    }
}

/**
 * Remote support = Tailscale. Off hides the app, which stops it and frees its memory (about 150 MB on
 * the Show) while keeping its login, so turning it on again rejoins the same tailnet as always-on VPN.
 */
object RemoteSupport {
    const val TAILSCALE = "com.tailscale.ipn"

    /** True when HomeDeck is device owner and Tailscale is installed (hidden or not). */
    fun available(context: Context): Boolean {
        val dpm = context.getSystemService(DevicePolicyManager::class.java) ?: return false
        if (!dpm.isDeviceOwnerApp(context.packageName)) return false
        return runCatching { context.packageManager.getPackageInfo(TAILSCALE, PackageManager.MATCH_UNINSTALLED_PACKAGES) }.isSuccess
    }

    fun apply(context: Context, on: Boolean) {
        if (!available(context)) return
        val dpm = context.getSystemService(DevicePolicyManager::class.java)
        val admin = ComponentName(context, HomeDeckAdmin::class.java)
        runCatching {
            if (on) {
                dpm.setApplicationHidden(admin, TAILSCALE, false)
                dpm.setAlwaysOnVpnPackage(admin, TAILSCALE, false)
            } else {
                dpm.setAlwaysOnVpnPackage(admin, null, false)
                dpm.setApplicationHidden(admin, TAILSCALE, true)
            }
        }.onFailure { Log.w("RemoteSupport", "Could not turn remote support ${if (on) "on" else "off"}", it) }
    }
}
