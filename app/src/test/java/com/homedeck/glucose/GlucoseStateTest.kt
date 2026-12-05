package com.homedeck.glucose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GlucoseStateTest {
    private val now = 1_765_000_000_000L
    private val minute = 60_000L

    private fun stateAgedMinutes(minutes: Long) = GlucoseState(
        latest = GlucoseReading(now - minutes * minute, 6.0 * 18, Trend.STABLE),
    )

    @Test
    fun noReadingIsStale() {
        val state = GlucoseState()
        assertNull(state.ageMinutes(now))
        assertTrue(state.isStale(now))
    }

    @Test
    fun freshReadingIsNotStale() {
        val state = stateAgedMinutes(14)
        assertEquals(14L, state.ageMinutes(now))
        assertFalse(state.isStale(now))
    }

    @Test
    fun readingOlderThanFifteenMinutesIsStale() {
        assertFalse(stateAgedMinutes(15).isStale(now))
        assertTrue(stateAgedMinutes(16).isStale(now))
    }

    @Test
    fun thresholdIsConfigurable() {
        assertTrue(stateAgedMinutes(10).isStale(now, thresholdMinutes = 5))
    }

    @Test
    fun clearlyFutureTimestampIsStale() {
        assertTrue(stateAgedMinutes(-10).isStale(now))
        assertFalse(stateAgedMinutes(-2).isStale(now))
    }
}
