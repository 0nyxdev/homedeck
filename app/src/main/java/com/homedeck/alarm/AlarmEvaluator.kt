package com.homedeck.alarm

import com.homedeck.glucose.FUTURE_TOLERANCE_MILLIS

/** Supplementary glucose alarms. Not a certified medical device. */

/** Declaration order ranks glucose thresholds. Monitoring interruptions yield to fresh threshold alarms. */
enum class AlarmType { URGENT_LOW, LOW, STALE, HIGH }

data class GlucoseReading(val timestampMillis: Long, val mgdl: Int)

data class AlarmSettings(
    val enabled: Boolean = true,
    /** The high alarm on its own; it needs [enabled] too. */
    val highEnabled: Boolean = true,
    /** The no-data alarm on its own; it needs [enabled] too. The on-screen warning doesn't depend on it. */
    val staleEnabled: Boolean = true,
    val urgentLowMgdl: Int = 55,
    val lowMgdl: Int = 70,
    val highMgdl: Int = 250,
    val hysteresisMgdl: Int = 5,
    val staleMinutes: Int = 20,
    /** False when no glucose source is configured (no credentials): nothing is evaluated, no alarms raised. */
    val glucoseConfigured: Boolean = true,
    /**
     * When monitoring began (process start). With no reading yet, STALE waits [staleMinutes] from here
     * so a cold start or first poll does not alarm. Zero means no grace.
     */
    val monitoringStartedMillis: Long = 0L,
    val monitoringInterrupted: Boolean = false,
    /** For urgent low at most [URGENT_LOW_SNOOZE_CAP_MINUTES]; see [snoozeMillis]. */
    val snoozeMinutes: Int = 15,
) {
    /** Ordering and non-negative hysteresis; caller should reject the settings otherwise. */
    fun thresholdsConsistent(): Boolean =
        urgentLowMgdl < lowMgdl && lowMgdl < highMgdl && hysteresisMgdl >= 0 && staleMinutes > 0

    fun snoozeMillis(type: AlarmType): Long {
        val capped = if (type == AlarmType.URGENT_LOW) minOf(snoozeMinutes, URGENT_LOW_SNOOZE_CAP_MINUTES) else snoozeMinutes
        return capped * MINUTE_MILLIS
    }

    companion object {
        const val URGENT_LOW_SNOOZE_CAP_MINUTES = 15
    }
}

/** Raised conditions, user acknowledgements and snooze expiries. Immutable. */
data class AlarmState(
    val active: Set<AlarmType> = emptySet(),
    val acknowledged: Set<AlarmType> = emptySet(),
    val snoozedUntil: Map<AlarmType, Long> = emptyMap(),
) {
    /** Silences the type while its condition persists. Clears any pending snooze. */
    fun acknowledge(type: AlarmType): AlarmState =
        copy(acknowledged = acknowledged + type, snoozedUntil = snoozedUntil - type)

    fun snooze(type: AlarmType, nowMillis: Long, settings: AlarmSettings): AlarmState =
        copy(
            acknowledged = acknowledged + type,
            snoozedUntil = snoozedUntil + (type to nowMillis + settings.snoozeMillis(type)),
        )
}

data class AlarmEvaluation(
    val state: AlarmState,
    /** Alarm that should be sounding now, or null for silence. */
    val sound: AlarmType?,
)

object AlarmEvaluator {

    /**
     * Evaluates the latest reading at [nowMillis]. Null or stale readings never raise threshold alarms;
     * they raise [AlarmType.STALE] instead. Hysteresis keeps a condition raised until the value
     * moves [AlarmSettings.hysteresisMgdl] back into range.
     */
    fun evaluate(
        reading: GlucoseReading?,
        nowMillis: Long,
        settings: AlarmSettings,
        state: AlarmState,
        snoozeNowMillis: Long = nowMillis,
    ): AlarmEvaluation {
        if (!settings.glucoseConfigured) return AlarmEvaluation(AlarmState(), null)

        // Expired snoozes drop their acknowledgement so the alarm re-fires if still active.
        val expired = state.snoozedUntil.filterValues { it <= snoozeNowMillis }.keys
        val acknowledged = state.acknowledged - expired
        // Urgent low can never be silenced indefinitely: a dismissal becomes a capped snooze.
        val snoozes = (state.snoozedUntil - expired).toMutableMap()
        if (AlarmType.URGENT_LOW in acknowledged && AlarmType.URGENT_LOW !in snoozes) {
            snoozes[AlarmType.URGENT_LOW] = snoozeNowMillis + AlarmSettings.URGENT_LOW_SNOOZE_CAP_MINUTES * MINUTE_MILLIS
        }
        if (AlarmType.STALE in acknowledged && AlarmType.STALE !in snoozes) {
            snoozes[AlarmType.STALE] = snoozeNowMillis + settings.snoozeMillis(AlarmType.STALE)
        }

        val h = settings.hysteresisMgdl
        val wasActive = state.active
        val raised = mutableSetOf<AlarmType>()

        val staleLimitMillis = settings.staleMinutes * MINUTE_MILLIS
        // Future timestamps beyond tolerance are not fresh (matches GlucoseState.isStale).
        val fresh = reading != null &&
            (nowMillis - reading.timestampMillis) in -FUTURE_TOLERANCE_MILLIS..staleLimitMillis
        // No reading yet: STALE waits out a grace period from monitoring start. A reading that is present but old is stale at once.
        val graceOver = reading != null || nowMillis - settings.monitoringStartedMillis >= staleLimitMillis
        if (settings.enabled && settings.staleEnabled && (settings.monitoringInterrupted || (!fresh && graceOver))) {
            raised += AlarmType.STALE
        }
        if (fresh) {
            val v = reading.mgdl
            // Urgent low cannot be disabled.
            if (v <= settings.urgentLowMgdl || (AlarmType.URGENT_LOW in wasActive && v < settings.urgentLowMgdl + h)) {
                raised += AlarmType.URGENT_LOW
            }
            if (settings.enabled &&
                (v <= settings.lowMgdl || (AlarmType.LOW in wasActive && v < settings.lowMgdl + h))
            ) {
                raised += AlarmType.LOW
            }
            if (settings.enabled && settings.highEnabled &&
                (v >= settings.highMgdl || (AlarmType.HIGH in wasActive && v > settings.highMgdl - h))
            ) {
                raised += AlarmType.HIGH
            }
        }

        // Resolved conditions forget acknowledgements and snoozes.
        val next = AlarmState(
            active = raised,
            acknowledged = acknowledged.intersect(raised),
            snoozedUntil = snoozes.filterKeys { it in raised },
        )

        // Urgent low pre-empts low: low is subsumed while urgent low is active.
        val candidates = AlarmType.entries.filter { it in raised && !(it == AlarmType.LOW && AlarmType.URGENT_LOW in raised) }
        // A fresh threshold breach gets first use of the audio channel.
        val sound = candidates.firstOrNull { it != AlarmType.STALE && it !in next.acknowledged }
            ?: AlarmType.STALE.takeIf { it in candidates && it !in next.acknowledged }

        return AlarmEvaluation(next, sound)
    }
}

internal const val MINUTE_MILLIS = 60_000L

/** Low/high/no-data alarms sound only when switched on, not paused, and the phone (if set) is in range. */
fun alarmsActive(enabled: Boolean, phoneAway: Boolean, pausedUntilMillis: Long, nowMillis: Long): Boolean =
    enabled && !phoneAway && nowMillis >= pausedUntilMillis
