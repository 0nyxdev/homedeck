package com.homedeck.alarm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlarmEvaluatorTest {

    private val settings = AlarmSettings()
    private val now = 1_000_000_000L
    private val fresh = now // reading taken right now

    private fun eval(
        mgdl: Int?,
        state: AlarmState = AlarmState(),
        at: Long = now,
        ts: Long = fresh,
        s: AlarmSettings = settings,
    ): AlarmEvaluation {
        val reading = mgdl?.let { GlucoseReading(ts, it) }
        return AlarmEvaluator.evaluate(reading, at, s, state)
    }

    // --- thresholds and boundaries ---

    @Test fun urgentLow_raisedAtThresholdNotAbove() {
        assertEquals(setOf(AlarmType.URGENT_LOW, AlarmType.LOW), eval(55).state.active)
        assertEquals(setOf(AlarmType.LOW), eval(56).state.active)
    }

    @Test fun low_raisedAtThresholdNotAbove() {
        assertEquals(setOf(AlarmType.LOW), eval(70).state.active)
        assertTrue(eval(71).state.active.isEmpty())
    }

    @Test fun high_raisedAtThresholdNotBelow() {
        assertEquals(setOf(AlarmType.HIGH), eval(250).state.active)
        assertTrue(eval(249).state.active.isEmpty())
    }

    @Test fun inRange_noAlarm() {
        val result = eval(120)
        assertTrue(result.state.active.isEmpty())
        assertNull(result.sound)
    }

    // --- alarms switched off on their own ---

    @Test fun highOff_silencesOnlyHigh() {
        val s = AlarmSettings(highEnabled = false)
        assertNull(eval(300, s = s).sound)
        assertEquals(AlarmType.LOW, eval(69, s = s).sound)
        assertEquals(AlarmType.URGENT_LOW, eval(54, s = s).sound)
        assertEquals(AlarmType.STALE, eval(null, s = s).sound)
        // Switched off while it sounds, it stops.
        assertNull(eval(300, eval(300).state, s = s).sound)
    }

    @Test fun noDataOff_silencesOnlyNoData() {
        val s = AlarmSettings(staleEnabled = false)
        assertNull(eval(null, s = s).sound)
        assertNull(eval(120, s = s.copy(monitoringInterrupted = true)).sound)
        assertEquals(AlarmType.HIGH, eval(300, s = s).sound)
        assertEquals(AlarmType.LOW, eval(69, s = s).sound)
        assertEquals(AlarmType.URGENT_LOW, eval(54, s = s.copy(monitoringInterrupted = true)).sound)
    }

    // --- priority ---

    @Test fun overlappingUrgentAndLow_soundsUrgentOnly() {
        val result = eval(54)
        assertEquals(setOf(AlarmType.URGENT_LOW, AlarmType.LOW), result.state.active)
        assertEquals(AlarmType.URGENT_LOW, result.sound)
    }

    @Test fun lowSoundsWhenUrgentNotActive() {
        assertEquals(AlarmType.LOW, eval(69).sound)
    }

    @Test fun highSounds() {
        assertEquals(AlarmType.HIGH, eval(300).sound)
    }

    @Test fun urgentAcknowledged_subsumesLow_soundsNothing() {
        val first = eval(54)
        val acked = first.state.acknowledge(AlarmType.URGENT_LOW)
        val result = eval(54, acked)
        assertNull(result.sound)
        assertEquals(setOf(AlarmType.URGENT_LOW, AlarmType.LOW), result.state.active)
    }

    @Test fun urgentLowCannotBeDisabled() {
        val off = settings.copy(enabled = false)
        assertEquals(AlarmType.URGENT_LOW, eval(50, s = off).sound)
        assertNull(eval(69, s = off).sound)
        assertNull(eval(300, s = off).sound)
    }

    @Test fun staleSoundsWhenNoReading() {
        assertEquals(setOf(AlarmType.STALE), eval(null).state.active)
        assertEquals(AlarmType.STALE, eval(null).sound)
    }

    @Test fun disabledSuppressesStale() {
        assertNull(eval(null, s = settings.copy(enabled = false)).sound)
    }

    // --- hysteresis ---

    @Test fun lowClearsOnlyAfterHysteresis() {
        var state = eval(69).state
        assertEquals(setOf(AlarmType.LOW), state.active)
        state = eval(74, state).state
        assertEquals(setOf(AlarmType.LOW), state.active)
        state = eval(75, state).state
        assertTrue(state.active.isEmpty())
    }

    @Test fun urgentLowClearsOnlyAfterHysteresis() {
        var state = eval(54).state
        state = eval(59, state).state
        assertTrue(AlarmType.URGENT_LOW in state.active)
        state = eval(60, state).state
        assertFalse(AlarmType.URGENT_LOW in state.active)
    }

    @Test fun highClearsOnlyAfterHysteresis() {
        var state = eval(260).state
        state = eval(246, state).state
        assertTrue(AlarmType.HIGH in state.active)
        state = eval(245, state).state
        assertTrue(state.active.isEmpty())
    }

    @Test fun zeroHysteresisClearsImmediately() {
        val s = settings.copy(hysteresisMgdl = 0)
        var state = eval(69, s = s).state
        assertEquals(AlarmType.LOW, eval(70, state, s = s).state.active.single()) // 70 is still low
        state = eval(71, state, s = s).state
        assertTrue(state.active.isEmpty())
    }

    // --- stale data ---

    @Test fun readingExactlyAtStaleLimitIsFresh() {
        val ts = now - 20 * 60_000L
        assertTrue(eval(120, ts = ts).state.active.isEmpty())
    }

    @Test fun readingOneMillisOverStaleLimitIsStale() {
        val ts = now - 20 * 60_000L - 1
        assertEquals(setOf(AlarmType.STALE), eval(120, ts = ts).state.active)
    }

    @Test fun oldLowReadingDoesNotRaiseLow() {
        val ts = now - 60 * 60_000L
        val result = eval(50, ts = ts)
        assertEquals(setOf(AlarmType.STALE), result.state.active)
        assertEquals(AlarmType.STALE, result.sound)
    }

    @Test fun importedHistoricalReadingDoesNotTriggerHighOrLow() {
        val ts = now - 3 * 24 * 60 * 60_000L
        assertTrue(eval(400, ts = ts).state.active.contains(AlarmType.STALE))
        assertFalse(eval(400, ts = ts).state.active.contains(AlarmType.HIGH))
    }

    @Test fun freshReadingClearsStale() {
        val stale = eval(null).state
        val result = eval(120, stale)
        assertTrue(result.state.active.isEmpty())
        assertNull(result.sound)
    }

    @Test fun staleClearsThresholdAlarm() {
        val low = eval(60).state
        val result = eval(null, low)
        assertEquals(setOf(AlarmType.STALE), result.state.active)
    }

    // --- acknowledgement and snooze ---

    @Test fun acknowledgedAlarmDoesNotRefireWhileActive() {
        var state = eval(60).state.acknowledge(AlarmType.LOW)
        val later = eval(60, state, at = now + 60 * 60_000L, ts = now + 60 * 60_000L)
        assertNull(later.sound)
        assertEquals(setOf(AlarmType.LOW), later.state.active)
        state = later.state
        assertTrue(AlarmType.LOW in state.acknowledged)
    }

    @Test fun acknowledgementResetsOnResolution() {
        var state = eval(60).state.acknowledge(AlarmType.LOW)
        state = eval(120, state).state
        assertTrue(state.acknowledged.isEmpty())
        assertEquals(AlarmType.LOW, eval(60, state).sound)
    }

    @Test fun snoozeSilencesUntilExpiryThenRefires() {
        val t0 = now
        val snoozed = eval(60).state.snooze(AlarmType.LOW, t0, settings)
        assertNull(eval(60, snoozed, at = t0 + 9 * 60_000L).sound)
        assertEquals(AlarmType.LOW, eval(60, snoozed, at = t0 + 10 * 60_000L).sound)
    }

    @Test fun snoozeExpiryClearsSnoozeEntries() {
        val snoozed = eval(60).state.snooze(AlarmType.LOW, now, settings)
        val expired = eval(60, snoozed, at = now + 10 * 60_000L).state
        assertTrue(expired.snoozedUntil.isEmpty())
        assertFalse(AlarmType.LOW in expired.acknowledged)
    }

    @Test fun urgentLowPreEmptsLowSnooze() {
        val snoozed = eval(60).state.snooze(AlarmType.LOW, now, settings)
        assertNull(eval(60, snoozed).sound)
        assertEquals(AlarmType.URGENT_LOW, eval(54, snoozed).sound)
    }

    @Test fun urgentLowSnoozeIsCappedAt15Minutes() {
        val s = settings.copy(snoozeMinutes = mapOf(AlarmType.URGENT_LOW to 60))
        assertEquals(15 * 60_000L, s.snoozeMillis(AlarmType.URGENT_LOW))
        val snoozed = eval(50, s = s).state.snooze(AlarmType.URGENT_LOW, now, s)
        assertEquals(now + 15 * 60_000L, snoozed.snoozedUntil[AlarmType.URGENT_LOW])
        assertNull(eval(50, snoozed, at = now + 14 * 60_000L, s = s).sound)
        assertEquals(AlarmType.URGENT_LOW, eval(50, snoozed, at = now + 15 * 60_000L, s = s).sound)
    }

    @Test fun acknowledgeClearsPendingSnooze() {
        val snoozed = eval(60).state.snooze(AlarmType.LOW, now, settings)
        val acked = snoozed.acknowledge(AlarmType.LOW)
        assertTrue(acked.snoozedUntil.isEmpty())
        assertNull(eval(60, acked, at = now + 11 * 60_000L).sound)
    }

    @Test fun repeatedEvaluationIsIdempotent() {
        val first = eval(60)
        val second = eval(60, first.state)
        assertEquals(first, second)
    }

    // --- settings and units ---

    @Test fun thresholdConsistency() {
        assertTrue(AlarmSettings().thresholdsConsistent())
        assertFalse(AlarmSettings(lowMgdl = 55).thresholdsConsistent())
        assertFalse(AlarmSettings(highMgdl = 70).thresholdsConsistent())
        assertFalse(AlarmSettings(staleMinutes = 0).thresholdsConsistent())
    }

    @Test fun unitConversion() {
        assertEquals(3.885, GlucoseUnits.mgdlToMmol(70), 0.001)
    }
}

class UrgentLowDismissTest {
    @org.junit.Test
    fun dismissedUrgentLowRefiresAfterCap() {
        val s = AlarmSettings()
        val r = { t: Long -> GlucoseReading(t, 45) }
        var st = AlarmEvaluator.evaluate(r(0), 0, s, AlarmState()).state.acknowledge(AlarmType.URGENT_LOW)
        st = AlarmEvaluator.evaluate(r(60_000), 60_000, s, st).also { org.junit.Assert.assertNull(it.sound) }.state
        val later = 60_000 + 15 * MINUTE_MILLIS
        org.junit.Assert.assertEquals(AlarmType.URGENT_LOW, AlarmEvaluator.evaluate(r(later), later, s, st).sound)
    }
}
