package com.homedeck.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.homedeck.settings.alarmHoursText
import com.homedeck.settings.alarmsQuietUntil
import com.homedeck.settings.inAlarmHours

class RoomSensorsTest {
    @Test
    fun brightnessFollowsRoomLight() {
        assertEquals(1f, roomScale(30f, 30), 0f)
        assertEquals(1f, roomScale(5000f, 30), 0f)
        assertEquals(0.1f, roomScale(0f, 30), 0f)
        // A dim living room (about 16 lux) keeps most of the brightness, in 5% steps.
        assertEquals(0.85f, roomScale(16f, 30), 0.001f)
        assertTrue(roomScale(2f, 30) < roomScale(10f, 30))
    }

    @Test
    fun darknessHasHysteresis() {
        assertTrue(nextDark(false, 0.5f, 1))
        assertFalse(nextDark(false, 2f, 1))
        assertTrue(nextDark(true, 2f, 1))
        assertTrue(nextDark(true, 3f, 1))
        assertFalse(nextDark(true, 4f, 1))
        assertFalse("0 never counts as dark", nextDark(false, 0f, 0))
        // A higher dark level from Settings moves both edges.
        assertTrue(nextDark(false, 9f, 10))
        assertTrue(nextDark(true, 29f, 10))
        assertFalse(nextDark(true, 31f, 10))
        assertEquals(1f, roomScale(100f, 100), 0f)
        assertTrue(roomScale(30f, 100) < 1f)
    }
}

class AlarmHoursTest {
    private fun at(day: Int, hour: Int) = java.time.LocalDateTime.of(2026, 12, 7 + day, hour, 30) // 7 Dec 2026 is a Monday
    private val nights = com.homedeck.settings.Settings(alarmHoursLimited = true, alarmFromHour = 22, alarmToHour = 7)

    @Test
    fun alarmHoursWrapMidnightAndDefaultToAllDay() {
        assertTrue(com.homedeck.settings.Settings().inAlarmHours(at(0, 12)))
        assertTrue(nights.inAlarmHours(at(0, 23)))
        assertTrue(nights.inAlarmHours(at(1, 6)))
        assertFalse(nights.inAlarmHours(at(1, 7)))
        assertFalse(nights.inAlarmHours(at(1, 12)))
        assertTrue(nights.copy(alarmFromHour = 8, alarmToHour = 20).inAlarmHours(at(2, 9)))
        assertTrue("same start and end means all day", nights.copy(alarmFromHour = 9, alarmToHour = 9).inAlarmHours(at(2, 3)))
        assertEquals("22:00", nights.alarmsQuietUntil(at(1, 12)))
        assertEquals(null, nights.alarmsQuietUntil(at(1, 23)))
        assertEquals("22:00–07:00", nights.alarmHoursText(at(1, 3)))
    }

    @Test
    fun weekendNightsUseTheirOwnHours() {
        val s = nights.copy(alarmWeekendSeparate = true, alarmWeekendFromHour = 23, alarmWeekendToHour = 9)
        // Friday night (day 4) runs 23 to 9 into Saturday.
        assertFalse(s.inAlarmHours(at(4, 22)))
        assertTrue(s.inAlarmHours(at(4, 23)))
        assertTrue(s.inAlarmHours(at(5, 8)))
        assertEquals("23:00–09:00", s.alarmHoursText(at(5, 8)))
        // Sunday night (day 6) is a weekday night again: 22 to 7 into Monday.
        assertTrue(s.inAlarmHours(at(6, 22)))
        assertFalse(s.inAlarmHours(at(7, 8)))
        // Thursday night ends at 7 on Friday morning.
        assertFalse(s.inAlarmHours(at(4, 7)))
        assertEquals("23:00", s.alarmsQuietUntil(at(4, 12)))
    }
}
