package com.homedeck.ui.theme

import com.homedeck.glucose.GlucoseUnit
import com.homedeck.glucose.formatGlucose
import com.homedeck.settings.ThemeMode
import com.homedeck.ui.msUntilNextBoundary
import com.homedeck.ui.resolveNight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class ThemeHelpersTest {
    @Test
    fun forcedModesIgnoreQuietHoursAndAutoFollowsThem() {
        assertFalse(resolveNight(ThemeMode.DAY, quiet = true))
        assertTrue(resolveNight(ThemeMode.NIGHT, quiet = false))
        assertTrue(resolveNight(ThemeMode.AUTO, quiet = true))
        assertFalse(resolveNight(ThemeMode.AUTO, quiet = false))
    }

    @Test
    fun glucoseReadsTheSameInEveryLanguage() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals("5.5", formatGlucose(99.0, GlucoseUnit.MMOL))
            assertEquals("99", formatGlucose(99.0, GlucoseUnit.MG_DL))
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun tickWaitsUntilNextBoundary() {
        assertEquals(20_000L, msUntilNextBoundary(1_000_000L, 60_000L))
        assertEquals(60_000L, msUntilNextBoundary(120_000L, 60_000L))
    }
}
