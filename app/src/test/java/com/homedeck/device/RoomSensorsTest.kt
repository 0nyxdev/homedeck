package com.homedeck.device

import com.homedeck.settings.alarmHoursMode
import com.homedeck.settings.alarmHoursText
import com.homedeck.settings.alarmsQuietUntil
import com.homedeck.settings.inAlarmHours
import com.homedeck.settings.inQuietHours
import com.homedeck.settings.screenOffHours
import com.homedeck.settings.withAlarmHoursMode
import kotlinx.coroutines.flow.toList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import kotlinx.coroutines.flow.toList
import org.junit.Test

class RoomSensorsTest {
    @Test
    fun theCameraCoverIsReadFromItsPin() {
        fun pins(level: String) = " gpio-467 (                    |volume-up           ) in  lo IRQ\n" +
            " gpio-499 (                    |Camera Lens Cover   ) in  $level IRQ\n"
        assertEquals(true, coverClosed(pins("lo")))
        assertEquals(false, coverClosed(pins("hi")))
        assertEquals(null, coverClosed(" gpio-467 (                    |volume-up           ) in  lo IRQ\n"))
        val none = java.io.File("no-such-file")
        assertEquals("unreadable counts as open, and ends", listOf(false), kotlinx.coroutines.runBlocking { cameraCovered(none).toList() })
    }

    @Test
    fun brightnessFollowsRoomLight() {
        assertEquals(1f, roomScale(30f, 30), 0f)
        assertEquals(1f, roomScale(5000f, 30), 0f)
        assertEquals(0.1f, roomScale(0f, 30), 0f)
        // A dim living room (about 16 lux) keeps most of the brightness, in 5% steps.
        assertEquals(0.85f, roomScale(16f, 30), 0.001f)
        assertTrue(roomScale(2f, 30) < roomScale(10f, 30))
    }

    /** As read on a real Show when the lamp went off: the last reading is the last there is. */
    @Test
    fun theLightSettlesOnTheLastReading() = kotlinx.coroutines.runBlocking {
        val seen = kotlinx.coroutines.flow.flowOf(29f, 4f, 3f, 1f, 0f).settling(stepMs = 1).toList()
        assertEquals(0f, seen.last(), 0f)
        assertTrue("gently: $seen", seen.zipWithNext().all { (a, b) -> b <= a && a - b < 10f })
    }

    @Test
    fun darknessHasHysteresis() {
        assertTrue(nextDark(false, 0.5f, 1))
        assertFalse(nextDark(false, 2f, 1))
        assertTrue(nextDark(true, 2f, 1))
        assertTrue(nextDark(true, 3f, 1))
        assertFalse(nextDark(true, 4f, 1))
        assertFalse("0 never counts as dark", nextDark(false, 0f, 0))
        assertFalse("nor stays dark", nextDark(true, 0f, 0))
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

class QuietHoursTest {
    private fun at(day: Int, hour: Int) = java.time.LocalDateTime.of(2026, 12, 7 + day, hour, 30) // 7 Dec 2026 is a Monday
    private val s = com.homedeck.settings.Settings() // 22:00 to 07:00 every night

    @Test
    fun quietHoursFollowTheChosenNights() {
        assertTrue(s.inQuietHours(at(0, 23)))
        assertTrue(s.inQuietHours(at(1, 3)))
        assertFalse(s.inQuietHours(at(1, 12)))
        assertFalse("equal start and end means none", s.copy(nightDimStartHour = 7).inQuietHours(at(1, 7)))
        // No Saturday: Saturday night is awake, but early Saturday still belongs to Friday night.
        val noSat = s.copy(quietDays = com.homedeck.settings.ALL_DAYS and (1 shl 5).inv())
        assertFalse(noSat.inQuietHours(at(5, 23)))
        assertFalse(noSat.inQuietHours(at(6, 3)))
        assertTrue(noSat.inQuietHours(at(5, 3)))
        assertFalse(s.copy(quietDays = 0).inQuietHours(at(0, 23)))
    }

    @Test
    fun theScreenIsOffOnlyInItsOwnHours() {
        assertFalse("off by default", s.screenOffHours(at(1, 3)))
        val off = s.copy(offHours = true, offStartHour = 0, offEndHour = 7)
        assertFalse("still only dimmed", off.screenOffHours(at(0, 23)))
        assertTrue(off.screenOffHours(at(1, 0)))
        assertFalse(off.screenOffHours(at(1, 7)))
        assertTrue("past midnight", off.copy(offStartHour = 23).screenOffHours(at(1, 3)))
        assertFalse("equal start and end means none", off.copy(offEndHour = 0).screenOffHours(at(1, 0)))
        assertTrue("quiet hours can be off hours too", s.copy(blankDuringQuietHours = true).screenOffHours(at(0, 23)))
    }

    @Test
    fun weekendQuietHoursAndAlarmsOutsideThem() {
        val w = s.copy(quietWeekendSeparate = true, quietWeekendStartHour = 23, quietWeekendEndHour = 9)
        assertFalse(w.inQuietHours(at(4, 22)))
        assertTrue(w.inQuietHours(at(5, 8)))
        assertFalse("Sunday night is a weekday night", w.inQuietHours(at(7, 8)))

        val a = com.homedeck.settings.Settings().withAlarmHoursMode(com.homedeck.settings.AlarmHoursMode.OUTSIDE_QUIET)
        assertFalse(a.inAlarmHours(at(0, 23)))
        assertTrue(a.inAlarmHours(at(1, 12)))
        assertEquals("07:00", a.alarmsQuietUntil(at(1, 3)))
        assertEquals("outside quiet hours", a.alarmHoursText(at(1, 12)))
        assertEquals(com.homedeck.settings.AlarmHoursMode.OUTSIDE_QUIET, a.alarmHoursMode)
    }
}
