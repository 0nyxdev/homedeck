package com.homedeck.alarm

import com.homedeck.glucose.GlucoseState
import com.homedeck.glucose.Trend
import com.homedeck.settings.Settings
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.homedeck.glucose.GlucoseReading as StoredReading

class GlucoseCalmTest {
    private val now = 1_800_000_000_000L
    private val watching = Settings(onboardingComplete = true, lluEmailPresent = true, lowMgDl = 70, highMgDl = 250)

    private fun calm(mgdl: Double, trend: Trend? = Trend.STABLE, ageMinutes: Int = 1, s: Settings = watching) =
        glucoseCalm(GlucoseState(latest = StoredReading(now - ageMinutes * 60_000L, mgdl, trend, connectionId = "a")), s, now)

    @Test
    fun onlyWellInsideTheLevels() {
        assertTrue(calm(140.0))
        for (close in listOf(50.0, 70.0, 88.0, 232.0, 250.0, 300.0)) assertFalse("$close", calm(close))
        assertTrue(calm(89.0))
        assertTrue(calm(231.0))
    }

    @Test
    fun furtherWhenHeadingForOne() {
        assertFalse(calm(115.0, Trend.FALLING))
        assertTrue(calm(115.0, Trend.RISING))
        assertFalse(calm(130.0, Trend.FALLING_QUICKLY))
        assertFalse(calm(205.0, Trend.RISING))
        assertFalse(calm(190.0, Trend.RISING_QUICKLY))
    }

    @Test
    fun notWithoutARecentReadingOfTheRightPerson() {
        assertFalse(calm(140.0, ageMinutes = 21, s = watching.copy(staleMinutes = 240)))
        assertFalse(calm(140.0, s = watching.copy(lluPatientId = "b")))
        assertFalse(glucoseCalm(GlucoseState(), watching, now))
    }

    @Test
    fun switchedOffAlarmsChangeNothingButNoGlucoseDoes() {
        assertFalse(calm(300.0, s = watching.copy(alarmEnabled = false)))
        assertTrue(calm(300.0, s = watching.copy(glucoseEnabled = false)))
        assertTrue(glucoseCalm(GlucoseState(), Settings(onboardingComplete = true), now))
    }
}
