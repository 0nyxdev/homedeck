package com.homedeck.media

import com.homedeck.settings.Settings
import org.junit.Assert.assertEquals
import org.junit.Test

class StatusLevelTest {
    private val s = Settings(urgentLowMgDl = 55, lowMgDl = 70, highMgDl = 180)

    /** The same edges as AlarmEvaluator, so the PC never shows "ok" while the Show is alarming. */
    @Test fun aReadingOnAThresholdHasCrossedIt() {
        val levels = listOf(55.0, 55.4, 55.6, 70.0, 70.4, 71.0, 179.4, 179.5, 180.0).map { statusLevel(it, s) }
        assertEquals(listOf("urgent", "urgent", "low", "low", "low", "ok", "ok", "high", "high"), levels)
    }

    @Test
    fun statusNamesTheAlarmsThatAreOff() {
        val s = Settings()
        assertEquals("Alarms on", alarmsOnText(s))
        assertEquals("Alarms on, except high", alarmsOnText(s.copy(alarmHigh = false)))
        assertEquals("Alarms on, except no data", alarmsOnText(s.copy(alarmNoData = false)))
        assertEquals("Alarms on, except high and no data", alarmsOnText(s.copy(alarmHigh = false, alarmNoData = false)))
    }
}
