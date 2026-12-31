package com.homedeck.alarm

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import com.homedeck.glucose.GlucoseUnit
import com.homedeck.glucose.MonitoringIssue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Android side of the alarm engine: sound, wake lock, focus and full-screen notification.
 * Callers feed readings through [update] (also periodically, so stale detection fires).
 * Call [init] once with any context before use. Acknowledgements, snoozes and the last
 * reading are persisted via [AlarmStateStore] and restored in [init].
 */
object AlarmController {

    /** Presentation hints from the caller. Defaults keep the overlay usable without them. */
    data class Display(
        val units: GlucoseUnit = GlucoseUnit.MMOL,
        val brightness: Float = 1f,
        val trend: String? = null,
        val trendDirection: com.homedeck.glucose.Trend? = null,
        val monitoringIssue: MonitoringIssue? = null,
        val snoozeMinutes: Int = 15,
    )

    data class Status(
        val state: AlarmState = AlarmState(),
        val sounding: AlarmType? = null,
        val reading: GlucoseReading? = null,
        val playbackFailed: Boolean = false,
        val audioMuted: Boolean = false,
        val display: Display = Display(),
        val test: Boolean = false,
    )

    private const val CHANNEL_ID = "glucose_alarms"
    private const val NOTIFICATION_ID = 4101
    private const val WAKE_LOCK_MILLIS = 10 * 60_000L
    private const val RAMP_STEP_MILLIS = 2_000L
    private const val TEST_MILLIS = 10_000L

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status.asStateFlow()

    // ponytail: one global lock; fine for a single poller plus UI taps.
    private var appContext: Context? = null
    private var settings = AlarmSettings()
    private var volumePercent = 100
    private var startFull = true
    private var display = Display()
    private var lastReading: GlucoseReading? = null
    private var state = AlarmState()
    private var sounds: Map<AlarmType, String> = emptyMap()
    /** What is playing: a generated tone on [track] or a sound file on [player], never both. */
    private var track: AudioTrack? = null
    private var player: MediaPlayer? = null
    private var playingType: AlarmType? = null
    private var lastPlaybackAttempt = 0L
    private var restoredDeadlinesPending = true
    private var testing = false
    private var activityVisible = false
    private var soundStartedAt = 0L
    private val snoozeEpoch = System.currentTimeMillis() - SystemClock.elapsedRealtime()
    private fun snoozeNow() = snoozeEpoch + SystemClock.elapsedRealtime()
    private var wakeLock: PowerManager.WakeLock? = null
    private var focusRequest: AudioFocusRequest? = null
    private var priorAlarmVolume: Int? = null
    private val handler = Handler(Looper.getMainLooper())

    private val ramp = object : Runnable {
        override fun run() {
            if (track == null && player == null) return
            setSoundVolume(AlarmTones.escalatedVolume(SystemClock.elapsedRealtime() - soundStartedAt, ceiling()))
            handler.postDelayed(this, RAMP_STEP_MILLIS)
        }
    }

    private val endTest = Runnable { stopTest() }

    @Synchronized
    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        AlarmStateStore.load(context)?.let {
            state = it.state
            lastReading = it.reading
        }
        _status.value = Status(state, null, lastReading, display = display)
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
        display: Display = this.display,
        resetEpisode: Boolean = false,
        sounds: Map<AlarmType, String> = this.sounds,
        startFull: Boolean = this.startFull,
    ) {
        if (resetEpisode) state = AlarmState()
        this.settings = settings
        this.volumePercent = volumePercent.coerceIn(0, 100)
        this.display = display
        this.sounds = sounds
        this.startFull = startFull
        lastReading = reading
        val snoozeTime = snoozeNow()
        if (restoredDeadlinesPending) {
            restoredDeadlinesPending = false
            val invalid = state.snoozedUntil.filter { (type, deadline) ->
                val maxMillis = if (type == AlarmType.URGENT_LOW) {
                    AlarmSettings.URGENT_LOW_SNOOZE_CAP_MINUTES * MINUTE_MILLIS
                } else settings.snoozeMillis(type)
                deadline > snoozeTime + maxMillis
            }.keys
            state = state.copy(acknowledged = state.acknowledged - invalid, snoozedUntil = state.snoozedUntil - invalid)
        }
        apply(AlarmEvaluator.evaluate(reading, nowMillis, settings, state, snoozeTime))
    }

    @Synchronized
    fun acknowledge(type: AlarmType) {
        state = state.acknowledge(type)
        apply(AlarmEvaluator.evaluate(lastReading, System.currentTimeMillis(), settings, state, snoozeNow()))
    }

    @Synchronized
    fun snooze(type: AlarmType) {
        val snoozeTime = snoozeNow()
        state = state.snooze(type, snoozeTime, settings)
        apply(AlarmEvaluator.evaluate(lastReading, System.currentTimeMillis(), settings, state, snoozeTime))
    }

    /**
     * [acknowledge], or [snooze], from somewhere else than the alarm screen. Only for the alarm that was seen there:
     * false, and nothing changes, when [type] isn't what is sounding now. A test just ends.
     */
    @Synchronized
    fun silence(type: AlarmType, snooze: Boolean): Boolean {
        val now = _status.value
        if (now.sounding != type) return false
        if (now.test) stopTest() else if (snooze) snooze(type) else acknowledge(type)
        return true
    }

    /** What dismissing [type] means, for the button that does it. */
    fun dismissDetail(type: AlarmType, snoozeMinutes: Int): String = when (type) {
        AlarmType.URGENT_LOW -> "returns in ${AlarmSettings.URGENT_LOW_SNOOZE_CAP_MINUTES} min if still low"
        AlarmType.STALE -> "checks again in $snoozeMinutes min"
        else -> "until back in range"
    }

    fun snoozeMinutes(type: AlarmType, configured: Int): Int =
        if (type == AlarmType.URGENT_LOW) minOf(configured, AlarmSettings.URGENT_LOW_SNOOZE_CAP_MINUTES) else configured

    /**
     * Plays [type]'s sound for [TEST_MILLIS] with the configured volume and sound, or [volumePercent] and [sound]
     * when given (unsaved values being tried in Settings), and shows the alarm screen marked as a test. The overrides
     * last only for this test, so a real alarm, which starts its own playback, keeps the configured ones.
     * Never touches alarm state. Ignored while a real alarm is sounding; a real alarm pre-empts a test.
     * Without [showScreen] it is sound only, for hold-to-hear buttons: the screen would take the finger.
     */
    @Synchronized
    fun test(type: AlarmType, volumePercent: Int? = null, showScreen: Boolean = true, sound: String? = null) {
        val context = appContext ?: return
        if (playingType != null) return
        stopSound()
        val volume = (volumePercent ?: this.volumePercent).coerceIn(0, 100) / 100f
        val started = startSound(type, escalate = false, sound ?: soundFor(type), volume)
        testing = true
        handler.postDelayed(endTest, TEST_MILLIS)
        if (!showScreen) return
        _status.value = Status(state, type, lastReading, playbackFailed = !started, audioMuted = audioMuted(), display = display, test = true)
        context.startActivity(alarmIntent(context, test = true))
    }

    /** Ends a test: silences it and closes its screen. Real alarm state is untouched. */
    @Synchronized
    fun stopTest() {
        if (!testing) return
        stopSound()
        _status.value = Status(state, null, lastReading, display = display)
    }

    /** Called by AlarmActivity so a visible alarm screen suppresses the heads-up notification. */
    @Synchronized
    fun setActivityVisible(visible: Boolean) {
        activityVisible = visible
        val context = appContext ?: return
        val type = playingType ?: return
        val manager = context.getSystemService(NotificationManager::class.java)
        if (visible) manager.cancel(NOTIFICATION_ID) else notifyAlarm(context, type)
    }

    private fun apply(evaluation: AlarmEvaluation) {
        state = evaluation.state
        appContext?.let { AlarmStateStore.save(it, AlarmStateStore.Snapshot(state, lastReading)) }
        val sound = evaluation.sound
        val context = appContext

        if (sound == null) {
            if (testing) return // the test owns the sound and its screen until stopTest
            stopSound()
            context?.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
            _status.value = Status(state, null, lastReading, playbackFailed = false, display = display)
            return
        }

        if (sound != playingType || testing) {
            stopSound()
            val failed = !startSound(sound, escalate = !startFull)
            playingType = sound
            _status.value = Status(state, sound, lastReading, playbackFailed = failed, audioMuted = audioMuted(), display = display)
            if (context != null) postFullScreenNotification(context, sound)
        } else {
            val failed = _status.value.playbackFailed
            val retry = failed && SystemClock.elapsedRealtime() - lastPlaybackAttempt >= 30_000
            val playbackFailed = if (retry) {
                stopSound() // a tone that failed halfway still holds its track and audio focus
                !startSound(sound, escalate = !startFull)
            } else failed
            playingType = sound
            _status.value = Status(state, sound, lastReading, playbackFailed, audioMuted(), display)
        }
    }

    private fun ceiling(): Float = volumePercent / 100f

    private fun audioMuted(): Boolean = volumePercent == 0 ||
        appContext?.getSystemService(AudioManager::class.java)?.isStreamMute(AudioManager.STREAM_ALARM) == true

    private fun soundFor(type: AlarmType): String = sounds[type] ?: BUILT_IN_SOUND

    private fun setSoundVolume(volume: Float) {
        track?.setVolume(volume)
        player?.setVolume(volume, volume)
    }

    private fun startSound(
        type: AlarmType,
        escalate: Boolean,
        sound: String = soundFor(type),
        ceiling: Float = ceiling(),
    ): Boolean {
        val context = appContext ?: return false
        lastPlaybackAttempt = SystemClock.elapsedRealtime()
        return try {
            requestFocus(context)
            acquireWakeLock(context)
            // A muted system alarm stream would silence everything; loudness is governed by the track volume below.
            (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager).let { am ->
                // Kept over a retry while the alarm is on: by then the stream is already at the maximum set below.
                priorAlarmVolume = priorAlarmVolume ?: am.getStreamVolume(AudioManager.STREAM_ALARM)
                am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
            }
            // Never above the configured ceiling; escalation starts quiet and climbs to it.
            val volume = if (escalate) AlarmTones.escalatedVolume(0, ceiling) else ceiling
            if (!startFile(context, type, sound, volume)) startTone(type, volume)
            soundStartedAt = SystemClock.elapsedRealtime()
            if (escalate) handler.postDelayed(ramp, RAMP_STEP_MILLIS)
            true
        } catch (e: Exception) {
            Log.w("AlarmController", "Alarm sound failed; trying again shortly", e)
            stopSound()
            false
        }
    }

    private fun startTone(type: AlarmType, volume: Float) {
        val samples = AlarmTones.samples(type)
        val t = AudioTrack.Builder()
            .setAudioAttributes(alarmAttributes())
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(AlarmTones.RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * 2)
            .build()
        track = t
        check(t.write(samples, 0, samples.size) == samples.size)
        check(t.setLoopPoints(0, samples.size, -1) == AudioTrack.SUCCESS)
        t.setVolume(volume)
        t.play()
    }

    /** Loops the chosen sound file. False when there is none or it won't play, so the caller uses the built-in tone. */
    private fun startFile(context: Context, type: AlarmType, sound: String, volume: Float): Boolean {
        val file = alarmSoundFile(context, sound) ?: return false
        val p = MediaPlayer()
        return try {
            p.setAudioAttributes(alarmAttributes())
            p.setDataSource(file.path)
            p.isLooping = true
            p.setOnErrorListener { failed, what, extra ->
                Log.w("AlarmController", "Alarm sound failed while playing ($what, $extra); using the built-in tone")
                replaceFailedPlayer(failed, type, volume)
                true
            }
            p.prepare()
            check(p.duration > 0) { "No audio in ${file.name}" }
            p.setVolume(volume, volume)
            p.start()
            player = p
            true
        } catch (e: Exception) {
            Log.w("AlarmController", "Can't play alarm sound ${file.name}; using the built-in tone", e)
            p.release()
            false
        }
    }

    /** A file that breaks mid-alarm must not leave silence. A still-running ramp carries on with the tone. */
    @Synchronized
    private fun replaceFailedPlayer(failed: MediaPlayer, type: AlarmType, volume: Float) {
        if (player !== failed) return
        player = null
        failed.release()
        try {
            startTone(type, volume)
        } catch (e: Exception) {
            // Reported as failed, so the next update retries.
            _status.value = _status.value.copy(playbackFailed = true)
        }
    }

    private fun stopSound() {
        handler.removeCallbacks(ramp)
        handler.removeCallbacks(endTest)
        track?.let {
            val _ = runCatching { it.stop() }
            it.release()
        }
        track = null
        player?.release()
        player = null
        playingType = null
        testing = false
        focusRequest?.let { request ->
            appContext?.getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(request)
        }
        focusRequest = null
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        priorAlarmVolume?.let { prior ->
            val audio = appContext?.getSystemService(AudioManager::class.java)
            if (audio != null) {
                val _ = runCatching {
                    val current = audio.getStreamVolume(AudioManager.STREAM_ALARM)
                    if (current == audio.getStreamMaxVolume(AudioManager.STREAM_ALARM) && current != prior) {
                        audio.setStreamVolume(AudioManager.STREAM_ALARM, prior, 0)
                    }
                }
            }
        }
        priorAlarmVolume = null
    }

    private fun alarmAttributes(): AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    /** Transient focus, and other apps' focus loss is ignored: an alarm is never ducked or paused. */
    private fun requestFocus(context: Context) {
        val audio = context.getSystemService(AudioManager::class.java)
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(alarmAttributes())
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener { }
            .build()
        audio.requestAudioFocus(request)
        focusRequest = request
    }

    private fun acquireWakeLock(context: Context) {
        if (wakeLock?.isHeld == true) return
        wakeLock = context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "homedeck:alarm")
            .apply { acquire(WAKE_LOCK_MILLIS) }
    }

    private fun alarmIntent(context: Context, test: Boolean): Intent =
        Intent(context, AlarmActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(AlarmActivity.EXTRA_TEST, test)

    private fun postFullScreenNotification(context: Context, type: AlarmType) {
        // The screen is already showing this alarm: no heads-up over it.
        if (!activityVisible) notifyAlarm(context, type)
        // Android only promotes a full-screen intent to an activity when the device is locked/screen off;
        // while HomeDeck (the home app) is in use it degrades to a heads-up. Launch directly as well:
        // the home app is always allowed to start activities. The notification stays as the fallback.
        try {
            context.startActivity(alarmIntent(context, test = false))
        } catch (e: RuntimeException) {
            Log.w("AlarmController", "Direct alarm launch failed; relying on full-screen notification", e)
        }
    }

    private fun notifyAlarm(context: Context, type: AlarmType) {
        val pending = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            alarmIntent(context, test = false),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(titleFor(type, display.monitoringIssue))
            .setContentText("Open HomeDeck to acknowledge or snooze")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pending)
            .setFullScreenIntent(pending, true)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }

    fun titleFor(type: AlarmType, issue: MonitoringIssue? = null): String = when (type) {
        AlarmType.URGENT_LOW -> "URGENT LOW glucose"
        AlarmType.LOW -> "Low glucose"
        AlarmType.HIGH -> "High glucose"
        AlarmType.STALE -> (issue ?: MonitoringIssue.MISSING_DATA).title
    }
}

/**
 * Looping 2-second PCM per alarm type, generated in code so no audio binaries ship. The default sounds, and what
 * plays when a chosen file can't.
 * Each type has its own rhythm and pitch: urgent low = fast alternating pulses,
 * low = three steady beeps, high = rising siren, stale = one beep.
 * Pitched at 2-3 kHz, where hearing is keenest and a small speaker is efficient, and driven close to a square
 * wave: the same peak level as a sine but several dB louder.
 */
internal object AlarmTones {
    const val RATE = 48_000
    private const val LOOP_MILLIS = 2_000
    internal const val ESCALATE_MILLIS = 60_000L
    private const val START_FRACTION = 0.2f
    private const val DRIVE = 4.0

    /** Volume for an escalating alarm: starts at 20% of [ceiling] and reaches [ceiling] after one minute. */
    fun escalatedVolume(elapsedMillis: Long, ceiling: Float): Float {
        val t = (elapsedMillis.toFloat() / ESCALATE_MILLIS).coerceIn(0f, 1f)
        return ceiling * (START_FRACTION + (1f - START_FRACTION) * t)
    }

    fun samples(type: AlarmType): ShortArray {
        val out = ShortArray(RATE * LOOP_MILLIS / 1000)
        when (type) {
            AlarmType.URGENT_LOW -> for (k in 0 until 8) {
                tone(out, k * 250, 150, if (k % 2 == 0) 2400.0 else 3000.0)
            }
            AlarmType.LOW -> for (k in 0 until 3) {
                tone(out, k * 500, 300, 2200.0)
            }
            AlarmType.HIGH -> tone(out, 0, 1_000, 1500.0, 3000.0)
            AlarmType.STALE -> tone(out, 0, 400, 2000.0)
        }
        return out
    }

    /** Adds a loud tone with a linear sweep and short fades so beeps do not click. */
    private fun tone(out: ShortArray, startMs: Int, durationMs: Int, fromHz: Double, toHz: Double = fromHz) {
        val start = startMs * RATE / 1000
        val n = durationMs * RATE / 1000
        val fade = RATE * 5 / 1000
        var phase = 0.0
        for (i in 0 until n) {
            val idx = start + i
            if (idx >= out.size) break
            val hz = fromHz + (toHz - fromHz) * i / n
            phase += 2 * PI * hz / RATE
            val envelope = min(1.0, min(i, n - 1 - i).toDouble() / fade)
            out[idx] = (tanh(DRIVE * sin(phase)) * envelope * 0.98 * Short.MAX_VALUE).roundToInt().toShort()
        }
    }
}
