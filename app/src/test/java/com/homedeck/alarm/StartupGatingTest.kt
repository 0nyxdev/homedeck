package com.homedeck.alarm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupGatingTest {

    private val started = 1_000_000_000L
    private val minute = MINUTE_MILLIS
    private val settings = AlarmSettings(monitoringStartedMillis = started)

    private fun eval(
        reading: GlucoseReading?,
        at: Long = started,
        s: AlarmSettings = settings,
        state: AlarmState = AlarmState(),
    ) = AlarmEvaluator.evaluate(reading, at, s, state)

    // --- no glucose configured ---

    @Test fun notConfigured_freshInstall_noAlarmsEvenAfterGrace() {
        val s = settings.copy(glucoseConfigured = false)
        val result = eval(null, at = started + 60 * minute, s = s)
        assertTrue(result.state.active.isEmpty())
        assertNull(result.sound)
    }

    @Test fun notConfigured_silencesLeftoverLowReading() {
        val s = settings.copy(glucoseConfigured = false)
        val result = eval(GlucoseReading(started, 40), s = s)
        assertTrue(result.state.active.isEmpty())
        assertNull(result.sound)
    }

    @Test fun configured_urgentLowStillSoundsWhenAlarmsDisabled() {
        val s = settings.copy(enabled = false)
        assertEquals(AlarmType.URGENT_LOW, eval(GlucoseReading(started, 50), s = s).sound)
    }

    // --- startup grace before STALE ---

    @Test fun noReadingWithinGrace_noStale() {
        val result = eval(null, at = started + 19 * minute)
        assertTrue(result.state.active.isEmpty())
        assertNull(result.sound)
    }

    @Test fun noReadingAtGraceEnd_staleFires() {
        assertEquals(setOf(AlarmType.STALE), eval(null, at = started + 20 * minute).state.active)
    }

    @Test fun noReadingDisabledAlarms_noStaleAfterGrace() {
        val s = settings.copy(enabled = false)
        assertNull(eval(null, at = started + 60 * minute, s = s).sound)
    }

    @Test fun staleReadingIgnoresGrace() {
        // Present but old reading is stale at once, even inside the grace window.
        val old = GlucoseReading(started - 30 * minute, 120)
        assertEquals(setOf(AlarmType.STALE), eval(old, at = started + minute).state.active)
    }

    @Test fun noGraceWhenMonitoringStartIsZero() {
        val s = AlarmSettings(monitoringStartedMillis = 0L)
        assertEquals(AlarmType.STALE, eval(null, at = started, s = s).sound)
    }

    // --- future timestamps ---

    @Test fun futureReadingBeyondTolerance_isStale() {
        val future = GlucoseReading(started + 6 * minute, 120)
        assertEquals(setOf(AlarmType.STALE), eval(future).state.active)
    }

    @Test fun futureReadingBeyondTolerance_doesNotRaiseLow() {
        val future = GlucoseReading(started + 6 * minute, 50)
        assertEquals(setOf(AlarmType.STALE), eval(future).state.active)
    }

    @Test fun futureReadingWithinTolerance_isFresh() {
        val future = GlucoseReading(started + 5 * minute, 120)
        assertTrue(eval(future).state.active.isEmpty())
    }
}
