package com.homedeck.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomSensorsTest {
    @Test
    fun brightnessFollowsRoomLight() {
        assertEquals(1f, roomScale(30f), 0f)
        assertEquals(1f, roomScale(5000f), 0f)
        assertEquals(0.1f, roomScale(0f), 0f)
        // A dim living room (about 16 lux) keeps most of the brightness, in 5% steps.
        assertEquals(0.85f, roomScale(16f), 0.001f)
        assertTrue(roomScale(2f) < roomScale(10f))
    }

    @Test
    fun darknessHasHysteresis() {
        assertTrue(nextDark(false, 0.5f))
        assertFalse(nextDark(false, 2f))
        assertTrue(nextDark(true, 2f))
        assertTrue(nextDark(true, 3f))
        assertFalse(nextDark(true, 4f))
    }
}

class AlarmHoursTest {
    @Test
    fun alarmHoursWrapMidnightAndDefaultToAllDay() {
        assertTrue(com.homedeck.alarm.inAlarmHours(false, 12, 22, 7))
        assertTrue(com.homedeck.alarm.inAlarmHours(true, 23, 22, 7))
        assertTrue(com.homedeck.alarm.inAlarmHours(true, 6, 22, 7))
        assertFalse(com.homedeck.alarm.inAlarmHours(true, 7, 22, 7))
        assertFalse(com.homedeck.alarm.inAlarmHours(true, 12, 22, 7))
        assertTrue(com.homedeck.alarm.inAlarmHours(true, 9, 8, 20))
        assertTrue("same start and end means all day", com.homedeck.alarm.inAlarmHours(true, 3, 9, 9))
    }
}
