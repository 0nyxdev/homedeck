package com.homedeck.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsRulesTest {
    @Test fun defaultsAreValid() {
        assertNull(Settings().validationError())
    }

    @Test fun thresholdsMustBeOrdered() {
        assertNotNull(Settings(urgentLowMgDl = 70, lowMgDl = 70).validationError())
        assertNotNull(Settings(lowMgDl = 260, highMgDl = 250).validationError())
        assertNull(thresholdsError(55, 70, 250))
    }

    @Test fun phoneCheckDefaultsToFiveMinutesWithinOneToTen() {
        assertEquals(5, Settings().alarmPhoneCheckMinutes)
        assertNull(Settings(alarmPhoneCheckMinutes = 10).validationError())
        assertNotNull(Settings(alarmPhoneCheckMinutes = 0).validationError())
        assertNotNull(Settings(alarmPhoneCheckMinutes = 11).validationError())
    }

    @Test fun thresholdsMustBeInRange() {
        assertNotNull(Settings(urgentLowMgDl = 10).validationError())
        assertNotNull(Settings(highMgDl = 700).validationError())
    }

    @Test fun mmolInputConvertsToMgdl() {
        assertEquals(70, displayToMgdl("3.9", GlucoseUnit.MMOL))
        assertEquals(70, displayToMgdl("3,9", GlucoseUnit.MMOL))
        assertEquals(70, displayToMgdl("70", GlucoseUnit.MG_DL))
        assertEquals("3.9", mgdlToDisplay(70, GlucoseUnit.MMOL))
        assertEquals("70", mgdlToDisplay(70, GlucoseUnit.MG_DL))
    }

    @Test fun badNumericInputIsRejected() {
        assertNull(displayToMgdl("", GlucoseUnit.MMOL))
        assertNull(displayToMgdl("abc", GlucoseUnit.MMOL))
        assertNull(displayToMgdl("NaN", GlucoseUnit.MMOL))
        assertNull(displayToMgdl("Infinity", GlucoseUnit.MG_DL))
    }

    @Test fun httpUrlNeedsScheme() {
        assertNotNull(Settings(haBaseUrl = "ha.local:8123").validationError())
        assertNull(Settings(haBaseUrl = "http://ha.local:8123").validationError())
        assertNull(Settings(haBaseUrl = "https://ha.local").validationError())
    }

    @Test fun numericRangesAreEnforced() {
        assertNotNull(Settings(pollIntervalSeconds = 29).validationError())
        assertNull(Settings(pollIntervalSeconds = 30).validationError())
        assertNotNull(Settings(alarmSnoozeMinutes = 0).validationError())
        assertNotNull(Settings(nightDimStartHour = 24).validationError())
        assertNotNull(Settings(dayBrightnessPercent = 0).validationError())
        assertNotNull(Settings(hysteresisMgDl = 31).validationError())
    }

    @Test fun clockColourIsRgbOrNull() {
        assertNull(Settings(clockColorRgb = null).validationError())
        assertNull(Settings(clockColorRgb = 0xFFFFFF).validationError())
        assertNotNull(Settings(clockColorRgb = -1).validationError())
    }

    @Test fun panelRulesHold() {
        assertNotNull(Settings(enabledPanels = setOf(Panel.GLUCOSE), defaultPanel = Panel.CLOCK).validationError())
        assertNotNull(Settings(enabledPanels = emptySet()).validationError())
        assertNotNull(Settings(panelOrder = listOf(Panel.CLOCK, Panel.CLOCK, Panel.DECK)).validationError())
        assertTrue(Settings(panelOrder = listOf(Panel.DECK, Panel.CLOCK, Panel.GLUCOSE)).validationError() == null)
    }
}
