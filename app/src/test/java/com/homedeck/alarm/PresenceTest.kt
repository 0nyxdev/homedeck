package com.homedeck.alarm

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PresenceTest {
    private val now = 1_000_000_000L

    @Test
    fun awayOnlyAfterTheGracePeriod() {
        assertFalse(phoneAway(configured = false, lastSeenMillis = 0, nowMillis = now)) // no phone set: never away
        assertFalse(phoneAway(true, now - 5 * 60_000L, now)) // a few missed checks (phone asleep)
        assertFalse(phoneAway(true, now - PHONE_AWAY_AFTER_MILLIS, now))
        assertTrue(phoneAway(true, now - PHONE_AWAY_AFTER_MILLIS - 1, now))
        // A restart carries on: away stays away (even seconds after boot), otherwise the full grace period.
        assertTrue(phoneAway(true, firstSeen(wasAway = true, nowMillis = 5_000L), 5_000L))
        assertFalse(phoneAway(true, firstSeen(wasAway = false, nowMillis = 5_000L), 5_000L))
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
