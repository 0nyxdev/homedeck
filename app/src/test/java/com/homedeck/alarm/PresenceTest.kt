package com.homedeck.alarm

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PresenceTest {
    private val now = 1_000_000_000L

    @Test
    fun awayOnlyAfterTwoMissedChecks() {
        assertFalse(phoneAway(missed = 0))
        assertFalse(phoneAway(missed = 1)) // one missed check: the phone may just be asleep
        assertTrue(phoneAway(missed = 2))
    }

    @Test
    fun awayStillRaisesUrgentLowButNotLow() {
        val away = AlarmSettings(enabled = false) // what HomeDeckApp passes while the phone is away
        val urgent = AlarmEvaluator.evaluate(GlucoseReading(now, 50), now, away, AlarmState())
        assertTrue(AlarmType.URGENT_LOW in urgent.state.active)
        val low = AlarmEvaluator.evaluate(GlucoseReading(now, 65), now, away, AlarmState())
        assertTrue(low.state.active.isEmpty())
    }

    @Test fun pauseSilencesUntilItEnds() {
        assertTrue(alarmsActive(enabled = true, phoneAway = false, pausedUntilMillis = 0L, nowMillis = 1_000L))
        assertFalse(alarmsActive(enabled = true, phoneAway = false, pausedUntilMillis = 2_000L, nowMillis = 1_000L))
        assertTrue(alarmsActive(enabled = true, phoneAway = false, pausedUntilMillis = 2_000L, nowMillis = 2_000L))
        assertFalse(alarmsActive(enabled = false, phoneAway = false, pausedUntilMillis = 0L, nowMillis = 1_000L))
        assertFalse(alarmsActive(enabled = true, phoneAway = true, pausedUntilMillis = 0L, nowMillis = 1_000L))
    }
}
