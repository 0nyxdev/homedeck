package com.homedeck.ui.theme

import com.homedeck.settings.ThemeMode
import com.homedeck.ui.msUntilNextBoundary
import com.homedeck.ui.resolveNight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeHelpersTest {
    @Test
    fun forcedModesIgnoreSchedule() {
        assertFalse(resolveNight(ThemeMode.DAY, 23, 22, 7))
        assertTrue(resolveNight(ThemeMode.NIGHT, 12, 22, 7))
    }

    @Test
    fun autoFollowsScheduleIncludingWrap() {
        assertTrue(resolveNight(ThemeMode.AUTO, 23, 22, 7))
        assertFalse(resolveNight(ThemeMode.AUTO, 12, 22, 7))
    }

    @Test
    fun tickWaitsUntilNextBoundary() {
        assertEquals(20_000L, msUntilNextBoundary(1_000_000L, 60_000L))
        assertEquals(60_000L, msUntilNextBoundary(120_000L, 60_000L))
    }
}
