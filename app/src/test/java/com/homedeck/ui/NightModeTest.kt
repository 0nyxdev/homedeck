package com.homedeck.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NightModeTest {
    @Test fun windowWrapsMidnight() {
        assertTrue(isNightAt(23, 22, 7))
        assertTrue(isNightAt(0, 22, 7))
        assertTrue(isNightAt(6, 22, 7))
        assertFalse(isNightAt(7, 22, 7))
        assertFalse(isNightAt(12, 22, 7))
    }

    @Test fun windowWithinOneDay() {
        assertTrue(isNightAt(13, 12, 14))
        assertFalse(isNightAt(14, 12, 14))
        assertFalse(isNightAt(11, 12, 14))
    }

    @Test fun equalStartAndEndMeansNever() {
        assertFalse(isNightAt(3, 5, 5))
    }
}
