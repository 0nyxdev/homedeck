package com.homedeck.alarm

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Android side of the alarm engine: sound, wake lock, and full-screen notification.
 * Callers feed readings through [update] (also periodically, so stale detection fires).
 * Call [init] once with any context before use.
 */
object AlarmController {

    data class Status(
        val state: AlarmState = AlarmState(),
        val sounding: AlarmType? = null,
        val reading: GlucoseReading? = null,
        val playbackFailed: Boolean = false,
    )

    private const val CHANNEL_ID = "glucose_alarms"
    private const val NOTIFICATION_ID = 4101
    private const val WAKE_LOCK_MILLIS = 10 * 60_000L

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status.asStateFlow()

    // ponytail: one global lock; fine for a single poller plus UI taps.
    private var appContext: Context? = null
    private var settings = AlarmSettings()
    private var volumePercent = 100
    private var lastReading: GlucoseReading? = null
    private var state = AlarmState()
    private var player: MediaPlayer? = null
    private var playingType: AlarmType? = null
    private var wakeLock: PowerManager.WakeLock? = null

    @Synchronized
    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Glucose alarms",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Supplementary glucose alarms"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 800, 400, 800)
        }
        context.applicationContext.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(channel)
    }

    /** Evaluates the latest reading (null when none) and applies the resulting sound. */
    @Synchronized
    fun update(
        reading: GlucoseReading?,
        settings: AlarmSettings,
        volumePercent: Int = 100,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        this.settings = settings
        this.volumePercent = volumePercent.coerceIn(0, 100)
        lastReading = reading
        apply(AlarmEvaluator.evaluate(reading, nowMillis, settings, state))
    }

    @Synchronized
    fun acknowledge(type: AlarmType) {
        state = state.acknowledge(type)
        apply(AlarmEvaluator.evaluate(lastReading, System.currentTimeMillis(), settings, state))
    }

    @Synchronized
    fun snooze(type: AlarmType) {
        val now = System.currentTimeMillis()
        state = state.snooze(type, now, settings)
        apply(AlarmEvaluator.evaluate(lastReading, now, settings, state))
    }

    private fun apply(evaluation: AlarmEvaluation) {
        state = evaluation.state
        val sound = evaluation.sound
        val context = appContext

        if (sound == null) {
            stopSound()
            context?.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
            _status.value = Status(state, null, lastReading, playbackFailed = false)
            return
        }

        if (sound != playingType) {
            stopSound()
            val failed = !startSound()
            playingType = sound
            _status.value = Status(state, sound, lastReading, playbackFailed = failed)
            if (context != null) postFullScreenNotification(context, sound)
        } else {
            _status.value = _status.value.copy(state = state, sounding = sound, reading = lastReading)
        }
    }

    private fun startSound(): Boolean {
        val context = appContext ?: return false
        val audio = context.getSystemService(AudioManager::class.java)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        audio.setStreamVolume(AudioManager.STREAM_ALARM, max * volumePercent / 100, 0)

        acquireWakeLock(context)
        return try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                setDataSource(context, uri)
                isLooping = true
                prepare()
                start()
            }
            true
        } catch (e: Exception) {
            player?.release()
            player = null
            false
        }
    }

    private fun stopSound() {
        player?.let {
            runCatching { it.stop() }
            it.release()
        }
        player = null
        playingType = null
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    private fun acquireWakeLock(context: Context) {
        if (wakeLock?.isHeld == true) return
        wakeLock = context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "homedeck:alarm")
            .apply { acquire(WAKE_LOCK_MILLIS) }
    }

    private fun postFullScreenNotification(context: Context, type: AlarmType) {
        val intent = Intent(context, AlarmActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(AlarmActivity.EXTRA_TYPE, type.name)
        val pending = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(titleFor(type))
            .setContentText("Open HomeDeck to acknowledge or snooze")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setOngoing(true)
            .setContentIntent(pending)
            .setFullScreenIntent(pending, true)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }

    fun titleFor(type: AlarmType): String = when (type) {
        AlarmType.URGENT_LOW -> "URGENT LOW glucose"
        AlarmType.LOW -> "Low glucose"
        AlarmType.HIGH -> "High glucose"
        AlarmType.STALE -> "No recent glucose data"
    }
}
