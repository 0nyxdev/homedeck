package com.homedeck.ui.clock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

class ClockFormatTest {
    @Test
    fun twentyFourHourWithAndWithoutLeadingZero() {
        assertEquals("09:05", formatClockTime(LocalTime.of(9, 5), true, false, true))
        assertEquals("9:05", formatClockTime(LocalTime.of(9, 5), true, false, false))
        assertEquals("21:07:33", formatClockTime(LocalTime.of(21, 7, 33), true, true, true))
    }

    @Test
    fun twelveHourMapsMidnightAndNoon() {
        assertEquals("12:05", formatClockTime(LocalTime.of(0, 5), false, false, true))
        assertEquals("12:00", formatClockTime(LocalTime.of(12, 0), false, false, true))
        assertEquals("1:05", formatClockTime(LocalTime.of(13, 5), false, false, false))
        assertEquals("01:05", formatClockTime(LocalTime.of(13, 5), false, false, true))
    }

    @Test
    fun burnInShiftStaysWithinBounds() {
        for (m in 0 until 1440) {
            val (x, y) = burnInShift(m)
            assertTrue(x in -9..9)
            assertTrue(y in -6..6)
        }
        assertEquals(-9 to -6, burnInShift(0))
    }
}
