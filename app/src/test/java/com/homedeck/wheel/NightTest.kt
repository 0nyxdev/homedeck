package com.homedeck.wheel

import com.homedeck.agenda.CalendarEvent
import com.homedeck.media.Night
import com.homedeck.media.NightGuest
import com.homedeck.media.NightView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class NightTest {
    private val zone = ZoneId.of("Europe/London")
    private fun at(text: String) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()
    private val time = { t: LocalTime -> t.toString() }
    private val friday = at("2027-01-08T20:00")

    private fun view(state: String, mine: Boolean? = null, by: String = "ross") =
        NightView("me", listOf(NightGuest("me", "Matt", mine), NightGuest("ross", "Ross", true)), Night("1-ross", friday, by, state))

    @Test
    fun theBellRingsOncePerStep() {
        val monday = at("2027-01-04T12:00")
        assertEquals("1-ross asked", view("asked").news(monday, zone, null))
        assertNull("seen", view("asked").news(monday, zone, "1-ross asked"))
        assertNull("answered", view("asked", true).news(monday, zone, null))
        assertNull("my own", view("asked", by = "me").news(monday, zone, null))
        assertEquals("1-ross off", view("off", true).news(monday, zone, "1-ross asked"))
        val on = view("on", true)
        assertEquals("1-ross on", on.news(monday, zone, "1-ross asked"))
        assertNull("not before nine", on.news(at("2027-01-08T08:59"), zone, "1-ross on"))
        assertEquals("1-ross today", on.news(at("2027-01-08T09:00"), zone, "1-ross on"))
        assertEquals("1-ross soon", on.news(at("2027-01-08T19:30"), zone, "1-ross today"))
        assertNull("over", on.news(at("2027-01-08T23:00"), zone, null))
    }

    @Test
    fun theClockSaysWhen() {
        fun line(now: String, state: String = "on") = nightLine(view(state), at(now), zone, time)
        assertEquals("Game night Fri 8 Jan 20:00", line("2027-01-01T12:00"))
        assertEquals("Game night Fri 20:00", line("2027-01-04T12:00"))
        assertEquals("Game night tomorrow 20:00", line("2027-01-07T23:00"))
        assertEquals("Game night today 20:00", line("2027-01-08T00:10"))
        assertEquals("Game night in 12 min", line("2027-01-08T19:48"))
        assertEquals("Game night now", line("2027-01-08T20:00"))
        assertNull(line("2027-01-08T23:00"))
        assertNull("not settled", line("2027-01-04T12:00", "asked"))
    }

    @Test
    fun theNextEventAndWhatIsInTheWay() {
        val day = CalendarEvent("Bin day", at("2027-01-08T00:00"), at("2027-01-09T00:00"), allDay = true)
        val film = CalendarEvent("Film", at("2027-01-08T19:00"), at("2027-01-08T21:00"))
        val mine = CalendarEvent("Game night", friday, friday + 1)
        val all = listOf(day, film, mine)
        assertEquals("Film 19:00", agendaLine(all, null, at("2027-01-08T12:00"), zone, time))
        assertEquals("Film tomorrow 19:00", agendaLine(all, null, at("2027-01-07T20:00"), zone, time))
        assertEquals("said already", "Bin day", agendaLine(all, view("on").night, at("2027-01-08T19:30"), zone, time))
        assertEquals("Bin day tomorrow", agendaLine(listOf(day), null, at("2027-01-07T20:00"), zone, time))
        assertNull(agendaLine(all, null, at("2027-01-05T12:00"), zone, time))
        assertEquals(film, busyAt(all, friday))
        assertNull(busyAt(all, at("2027-01-08T21:00")))
        assertNull(busyAt(listOf(film.copy(busy = false)), friday))
    }
}
