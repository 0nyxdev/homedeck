package com.homedeck.alarm

import com.homedeck.glucose.FUTURE_TOLERANCE_MILLIS

/** Supplementary glucose alarms. Not a certified medical device. */

const val MGDL_PER_MMOL = 18.0182

/** Declaration order ranks glucose thresholds. Monitoring interruptions yield to fresh threshold alarms. */
enum class AlarmType { URGENT_LOW, LOW, STALE, HIGH }

object GlucoseUnits {
    fun mgdlToMmol(mgdl: Int): Double = mgdl / MGDL_PER_MMOL
}

data class GlucoseReading(val timestampMillis: Long, val mgdl: Int)

data class AlarmSettings(
    val enabled: Boolean = true,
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
    /** Snooze length per type. Urgent low is capped at [URGENT_LOW_SNOOZE_CAP_MINUTES] regardless. */
    val snoozeMinutes: Map<AlarmType, Int> = mapOf(
        AlarmType.URGENT_LOW to 15,
        AlarmType.LOW to 10,
        AlarmType.HIGH to 30,
        AlarmType.STALE to 15,
    ),
) {
    /** Ordering and non-negative hysteresis; caller should reject the settings otherwise. */
    fun thresholdsConsistent(): Boolean =
        urgentLowMgdl < lowMgdl && lowMgdl < highMgdl && hysteresisMgdl >= 0 && staleMinutes > 0

    fun snoozeMillis(type: AlarmType): Long {
        val minutes = snoozeMinutes[type] ?: 0
        val capped = if (type == AlarmType.URGENT_LOW) minOf(minutes, URGENT_LOW_SNOOZE_CAP_MINUTES) else minutes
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
        if (settings.enabled && (settings.monitoringInterrupted || (!fresh && graceOver))) {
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
            if (settings.enabled &&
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

/** How long the phone may stay out of Bluetooth range before it counts as away (rides out missed pages). */
const val PHONE_AWAY_AFTER_MILLIS = 20 * 60_000L

/**
 * Away only after the phone has not answered for [PHONE_AWAY_AFTER_MILLIS]. [lastSeenMillis] starts at
 * [firstSeen]; with no phone configured nothing is ever away.
 */
/** Low/high/no-data alarms sound only when switched on, not paused, and the phone (if set) is in range. */
fun alarmsActive(enabled: Boolean, phoneAway: Boolean, pausedUntilMillis: Long, nowMillis: Long): Boolean =
    enabled && !phoneAway && nowMillis >= pausedUntilMillis

/** Alarm hours starting on one day, e.g. 22 to 7. The same hour twice means all day. */
data class HourWindow(val from: Int, val to: Int) {
    val allDay get() = from == to
    val wraps get() = from > to
}

/**
 * Whether [hour] on [day] is inside the alarm hours, where [windowFor] gives the window starting on a day.
 * A window that wraps midnight belongs to the day it starts on, so 03:00 Saturday is in Friday's 22 to 7.
 */
fun inAlarmHours(day: java.time.DayOfWeek, hour: Int, windowFor: (java.time.DayOfWeek) -> HourWindow): Boolean {
    val today = windowFor(day)
    val yesterday = windowFor(day.minus(1))
    return today.allDay ||
        (if (today.wraps) hour >= today.from else hour in today.from until today.to) ||
        (yesterday.wraps && hour < yesterday.to)
}

/** Where [phoneAway]'s clock starts: now, or already past the limit when the phone was away before a restart. */
fun firstSeen(wasAway: Boolean, nowMillis: Long): Long = if (wasAway) nowMillis - PHONE_AWAY_AFTER_MILLIS - 1 else nowMillis

fun phoneAway(configured: Boolean, lastSeenMillis: Long, nowMillis: Long): Boolean =
    configured && nowMillis - lastSeenMillis > PHONE_AWAY_AFTER_MILLIS
