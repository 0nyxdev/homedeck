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
    fun forcedModesIgnoreQuietHoursAndAutoFollowsThem() {
        assertFalse(resolveNight(ThemeMode.DAY, quiet = true))
        assertTrue(resolveNight(ThemeMode.NIGHT, quiet = false))
        assertTrue(resolveNight(ThemeMode.AUTO, quiet = true))
        assertFalse(resolveNight(ThemeMode.AUTO, quiet = false))
    }

    @Test
    fun tickWaitsUntilNextBoundary() {
        assertEquals(20_000L, msUntilNextBoundary(1_000_000L, 60_000L))
        assertEquals(60_000L, msUntilNextBoundary(120_000L, 60_000L))
    }
}
