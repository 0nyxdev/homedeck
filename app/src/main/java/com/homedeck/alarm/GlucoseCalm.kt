package com.homedeck.alarm

import com.homedeck.glucose.GlucoseState
import com.homedeck.glucose.Trend
import com.homedeck.settings.Settings

/** 1 mmol/L. */
private const val CLOSE_MGDL = 18
private const val FRESH_MINUTES = 20

/**
 * Whether glucose is far enough from an alarm for HomeDeck to restart by itself: well inside the low and high levels,
 * further still when it is heading for one. Without a recent reading nobody can tell, so no. Muted, paused and
 * switched-off alarms make no difference. Always true without glucose set up.
 */
internal fun glucoseCalm(state: GlucoseState, s: Settings, now: Long): Boolean {
    if (!s.glucoseEnabled || !s.onboardingComplete || !(state.demo || s.lluEmailPresent)) return true
    val reading = state.latest?.takeIf { state.demo || s.lluPatientId.isBlank() || it.connectionId == s.lluPatientId } ?: return false
    if (state.isStale(now, minOf(s.staleMinutes, FRESH_MINUTES).toLong())) return false
    // About a quarter of an hour at the arrow's speed.
    val (falling, rising) = when (reading.trend) {
        Trend.FALLING_QUICKLY -> 45 to 0
        Trend.FALLING -> 30 to 0
        Trend.RISING -> 0 to 30
        Trend.RISING_QUICKLY -> 0 to 45
        Trend.STABLE, null -> 0 to 0
    }
    return reading.mgdl > s.lowMgDl + CLOSE_MGDL + falling && reading.mgdl < s.highMgDl - CLOSE_MGDL - rising
}
