package com.homedeck.alarm

import com.homedeck.glucose.GlucoseState
import com.homedeck.glucose.MonitoringIssue
import com.homedeck.glucose.Trend
import com.homedeck.glucose.monitoringIssue
import com.homedeck.settings.GlucoseUnit
import com.homedeck.settings.Settings
import com.homedeck.settings.inAlarmHours
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * Decides what [AlarmController] is told: whose reading counts, whether monitoring itself is in trouble, and which
 * alarms may sound. Remembers what that needs between evaluations, so use one per process, from one coroutine.
 */
internal class AlarmFeed {
    /** What to hand to [AlarmController.update]. */
    data class Update(
        val reading: GlucoseReading?,
        val settings: AlarmSettings,
        val display: AlarmController.Display,
        /** Another person's readings, or demo mode: what was dismissed or snoozed before no longer counts. */
        val newEpisode: Boolean,
    )

    /** [update] is null while the first reading is awaited: the alarm state from before a restart is left alone. */
    data class Decision(val update: Update?, val configured: Boolean, val receiving: Boolean, val issue: MonitoringIssue?)

    private var offlineSince: Long? = null
    private var monitoringSince: Long? = null
    private var person: String? = null
    private val restarted = AtomicBoolean()
    private var awaitingFirstInput = true
    private var source: Pair<Boolean, String>? = null

    /** From any thread: the no-data alarm starts counting afresh at the next [decide]. */
    fun restartMonitoring() = restarted.set(true)

    /** [held]: the phone is away or the Show is muted. [elapsed] is the monotonic clock, [at] the local time of [now]. */
    fun decide(
        state: GlucoseState,
        settings: Settings,
        held: Boolean,
        pausedUntil: Long,
        startRefused: Boolean,
        online: Boolean,
        now: Long,
        elapsed: Long,
        at: LocalDateTime,
    ): Decision {
        val selected = settings.lluPatientId
        val latest = state.latest?.takeIf { settings.glucoseEnabled && (state.demo || selected.isBlank() || it.connectionId == selected) }
        val reading = latest?.let { GlucoseReading(it.timestampMillis, it.mgdl.roundToInt()) }
        val configured = settings.glucoseEnabled && settings.onboardingComplete && (state.demo || settings.lluEmailPresent)
        val offline = configured && !state.demo && !online
        offlineSince = if (offline) offlineSince ?: elapsed else null
        // Another person's readings aren't overdue yet either, wherever the choice was made. Decided here, in step with the
        // settings that name them: from outside, this could run first and sound the no-data alarm.
        if (restarted.getAndSet(false) || person != selected) monitoringSince = null
        person = selected
        monitoringSince = if (configured) monitoringSince ?: elapsed else null
        val monitoringStarted = now - (elapsed - (monitoringSince ?: elapsed))
        val issue = if (configured) state.copy(latest = latest).monitoringIssue(
            nowMillis = now,
            elapsedMillis = elapsed,
            offlineSince = offlineSince,
            monitoringStartedMillis = monitoringStarted,
            staleMinutes = settings.staleMinutes,
            startRefused = startRefused,
            credentialsUnavailable = !state.demo && state.notConfigured,
        ) else null
        val decision = Decision(
            update = null,
            configured = configured,
            receiving = state.lastSuccessMillis != null && latest != null,
            issue = issue ?: if (offline) MonitoringIssue.OFFLINE else state.failure,
        )
        if (awaitingFirstInput && configured && !state.demo && reading == null && issue == null) return decision
        awaitingFirstInput = false
        val newSource = state.demo to (latest?.connectionId ?: selected)
        val sourceChanged = source != null && source != newSource
        source = newSource
        val thresholds = AlarmSettings(
            // Off, paused, muted, phone away or outside the alarm hours: only urgent low (which ignores this) can sound.
            enabled = alarmsActive(settings.alarmEnabled, held || !settings.inAlarmHours(at), pausedUntil, now),
            highEnabled = settings.alarmHigh,
            staleEnabled = settings.alarmNoData,
            urgentLowMgdl = settings.urgentLowMgDl,
            lowMgdl = settings.lowMgDl,
            highMgdl = settings.highMgDl,
            hysteresisMgdl = settings.hysteresisMgDl,
            staleMinutes = settings.staleMinutes,
            glucoseConfigured = configured,
            monitoringStartedMillis = monitoringStarted,
            monitoringInterrupted = issue != null,
            snoozeMinutes = AlarmType.entries.associateWith { settings.alarmSnoozeMinutes },
        )
        return decision.copy(
            update = Update(
                reading = reading,
                // Inconsistent thresholds (e.g. low above high) fall back to the defaults rather than silencing alarms.
                settings = if (thresholds.thresholdsConsistent()) thresholds
                else AlarmSettings().let { d -> thresholds.copy(urgentLowMgdl = d.urgentLowMgdl, lowMgdl = d.lowMgdl, highMgdl = d.highMgdl) },
                display = AlarmController.Display(
                    mmol = settings.units == GlucoseUnit.MMOL,
                    brightness = settings.alarmBrightnessPercent / 100f,
                    trend = trendLabel(latest?.trend),
                    trendDirection = latest?.trend,
                    monitoringIssue = issue,
                    snoozeMinutes = settings.alarmSnoozeMinutes,
                ),
                newEpisode = sourceChanged,
            ),
        )
    }

    private fun trendLabel(trend: Trend?): String? = when (trend) {
        null -> null
        Trend.FALLING_QUICKLY -> "Falling fast"
        Trend.FALLING -> "Falling"
        Trend.STABLE -> "Steady"
        Trend.RISING -> "Rising"
        Trend.RISING_QUICKLY -> "Rising fast"
    }
}
