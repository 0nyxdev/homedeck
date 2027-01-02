package com.homedeck.admin

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import android.util.Log

/**
 * Turns the display off, backlight and all, which Android only lets a device owner do. False when it can't: also after
 * an update from a version without this, until the Show restarts and Android reads HomeDeck's policies again.
 */
internal fun turnDisplayOff(context: Context): Boolean {
    val dpm = context.getSystemService(DevicePolicyManager::class.java) ?: return false
    if (!dpm.isDeviceOwnerApp(context.packageName)) return false
    return runCatching { dpm.lockNow() }.onFailure { Log.w("Display", "Could not turn the display off: $it") }.isSuccess
}

internal fun turnDisplayOn(context: Context) {
    @Suppress("DEPRECATION") // still the only way for an app to turn the screen back on from the background
    val flags = PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE
    context.getSystemService(PowerManager::class.java).newWakeLock(flags, "homedeck:screen-on").acquire(1_000L)
}

/** Does nothing itself: without a service in the foreground Android stops the light sensor a minute after the display goes off. */
class DisplayOffService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(ID, "Off hours", NotificationManager.IMPORTANCE_MIN))
        startForeground(4110, Notification.Builder(this, ID).setContentTitle("HomeDeck off hours")
            .setContentText("The screen comes back when the room is lit").setSmallIcon(android.R.drawable.ic_lock_power_off).build())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_NOT_STICKY

    companion object {
        private const val ID = "off_hours"
        fun start(context: Context) { context.startForegroundService(Intent(context, DisplayOffService::class.java)) }
        fun stop(context: Context) { context.stopService(Intent(context, DisplayOffService::class.java)) }
    }
}
