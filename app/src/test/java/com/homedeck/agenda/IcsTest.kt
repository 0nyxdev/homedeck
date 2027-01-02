package com.homedeck.agenda

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
class IcsTest {
    private val london = ZoneId.of("Europe/London")
    private fun at(text: String) = LocalDateTime.parse(text).atZone(london).toInstant().toEpochMilli()

    private fun read(vararg events: String, from: String = "2027-03-22T00:00", until: String = "2027-04-05T00:00") = readCalendar(
        ("BEGIN:VCALENDAR\n" + events.joinToString("") { "BEGIN:VEVENT\n$it\nEND:VEVENT\n" } + "END:VCALENDAR\n").replace("\n", "\r\n"), at(from), at(until), london,
    ).map { it.title to LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(it.start), london).toString() }

    @Test
    fun readsTimesAsGoogleAndOutlookWriteThem() = assertEquals(
        listOf("Dentist, upstairs" to "2027-03-23T09:30", "From Outlook" to "2027-03-23T14:00", "Call" to "2027-03-23T18:00", "Bin day" to "2027-03-24T00:00"),
        read(
            "DTSTART;TZID=Europe/London:20270323T093000\nDTEND;TZID=Europe/London:20270323T100000\nSUMMARY:Dentist\\, up\n stairs\nBEGIN:VALARM\nSUMMARY:no\nEND:VALARM",
            "DTSTART;TZID=\"GMT Standard Time\":20270323T140000\nDURATION:PT1H\nSUMMARY;LANGUAGE=en-GB:From Outlook",
            "DTSTART:20270323T180000Z\nDTEND:20270323T183000Z\nSUMMARY:Call",
            "DTSTART;VALUE=DATE:20270324\nSUMMARY:Bin day",
            "DTSTART:20270323T180000Z\nSTATUS:CANCELLED\nSUMMARY:Called off",
            "DTSTART:nonsense\nSUMMARY:Broken",
            "DTSTART:20270101T180000Z\nSUMMARY:Long gone",
        ),
    )

    /** The clocks go forward on 28 March 2027. */
    @Test
    fun aWeeklyOneKeepsItsHourAndItsExceptions() = assertEquals(
        listOf("Football" to "2027-03-23T19:00", "Football" to "2027-03-30T19:00", "Football, later" to "2027-04-01T20:00"),
        read(
            "UID:f\nDTSTART;TZID=Europe/London:20260106T190000\nDTEND;TZID=Europe/London:20260106T200000\nRRULE:FREQ=WEEKLY;BYDAY=TU,TH;UNTIL=20280101T000000Z\nEXDATE;TZID=Europe/London:20270325T190000\nSUMMARY:Football",
            "UID:f\nRECURRENCE-ID;TZID=Europe/London:20270401T190000\nDTSTART;TZID=Europe/London:20270401T200000\nDTEND;TZID=Europe/London:20270401T210000\nSUMMARY:Football\\, later",
        ),
    )

    @Test
    fun allDayOnesRepeatToo() = assertEquals(
        listOf("Rent" to "2027-04-01T00:00"),
        read("DTSTART;VALUE=DATE:20200101\nDTEND;VALUE=DATE:20200102\nRRULE:FREQ=MONTHLY;BYMONTHDAY=1\nSUMMARY:Rent"),
    )

    @Test
    fun linksAreHttpsOnly() {
        assertEquals(listOf("https://a.test/x.ics", "https://b.test/y.ics"), calendarLinks(" webcal://a.test/x.ics, https://b.test/y.ics\n"))
        assertTrue(calendarLinksSound(""))
        assertFalse(calendarLinksSound("http://a.test/x.ics"))
        assertFalse(calendarLinksSound("hello"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun aWebPageIsNoCalendar() { readCalendar("<html>Sign in</html>", 0, 1) }
}
