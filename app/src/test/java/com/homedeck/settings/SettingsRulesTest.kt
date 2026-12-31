package com.homedeck.settings

import com.homedeck.glucose.GlucoseUnit
import com.homedeck.glucose.formatGlucose
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    @Test fun phoneIsCheckedEveryTwoAndAHalfMinutesByDefault() {
        assertEquals(150, Settings().alarmPhoneCheckSeconds)
        assertNull(Settings(alarmPhoneCheckSeconds = 600).validationError())
        assertNotNull(Settings(alarmPhoneCheckSeconds = 59).validationError())
        assertNotNull(Settings(alarmPhoneCheckSeconds = 601).validationError())
    }

    @Test fun thresholdsMustBeInRange() {
        assertNotNull(Settings(urgentLowMgDl = 10).validationError())
        assertNotNull(Settings(highMgDl = 700).validationError())
    }

    @Test fun mmolInputConvertsToMgdl() {
        assertEquals(70, displayToMgdl("3.9", GlucoseUnit.MMOL))
        assertEquals(70, displayToMgdl("3,9", GlucoseUnit.MMOL))
        assertEquals(70, displayToMgdl("70", GlucoseUnit.MG_DL))
        assertEquals("3.9", formatGlucose(70.toDouble(), GlucoseUnit.MMOL))
        assertEquals("70", formatGlucose(70.toDouble(), GlucoseUnit.MG_DL))
    }

    @Test fun badNumericInputIsRejected() {
        assertNull(displayToMgdl("", GlucoseUnit.MMOL))
        assertEquals("3.1 reads back as 56, so an untouched 55 must not be re-read", 55, typedThreshold("3.1", 55, GlucoseUnit.MMOL))
        assertEquals(58, typedThreshold("3.2", 55, GlucoseUnit.MMOL))
        assertNull(typedThreshold("abc", 55, GlucoseUnit.MMOL))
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
        assertNotNull(Settings(mutedBrightnessPercent = 0).validationError())
        assertNotNull(Settings(hysteresisMgDl = 31).validationError())
    }

    @Test fun clockColourIsRgbOrNull() {
        assertNull(Settings(clockColorRgb = null).validationError())
        assertNull(Settings(clockColorRgb = 0xFFFFFF).validationError())
        assertNotNull(Settings(clockColorRgb = -1).validationError())
    }

    @Test fun stepperSnapsAndStopsAtZero() {
        assertEquals("50", step("47", 1, 5))
        assertEquals("45", step("47", -1, 5))
        assertEquals("55", step("50", 1, 5))
        assertEquals("0", step("0", -1, 1))
        assertEquals("4.0", step("3.9", 1, 1))
        assertEquals("abc", step("abc", 1, 1))
    }
}
