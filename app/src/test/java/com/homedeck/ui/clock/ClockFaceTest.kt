package com.homedeck.ui.clock

import com.homedeck.settings.SeasonalTouches
import com.homedeck.settings.Settings
import com.homedeck.settings.parseBirthdays
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class ClockFaceTest {
    private fun grid(h: Int, m: Int) = litWords(LocalTime.of(h, m)).joinToString(" ") { (row, from, n) -> WORD_GRID[row].substring(from, from + n) }

    @Test
    fun theWordGridSaysTheTime() {
        assertEquals("IT IS TWELVE OCLOCK", grid(0, 4))
        assertEquals("IT IS FIVE PAST ONE", grid(13, 5))
        assertEquals("IT IS A QUARTER PAST TWO", grid(2, 17))
        assertEquals("IT IS TWENTYFIVE PAST THREE", grid(3, 29))
        assertEquals("IT IS HALF PAST FOUR", grid(4, 30))
        assertEquals("IT IS TWENTYFIVE TO SIX", grid(5, 35))
        assertEquals("IT IS TWENTY TO SEVEN", grid(6, 40))
        assertEquals("IT IS TEN TO TWELVE", grid(23, 50))
        val hours = (0..11).map { grid(it, 0).split(' ')[2] }
        assertEquals("TWELVE ONE TWO THREE FOUR FIVE SIX SEVEN EIGHT NINE TEN ELEVEN", hours.joinToString(" "))
    }

    @Test
    fun theTimeInWords() {
        assertEquals("twelve" to "o'clock", timeInWords(LocalTime.of(0, 0)))
        assertEquals("four" to "oh five", timeInWords(LocalTime.of(16, 5)))
        assertEquals("three" to "nineteen", timeInWords(LocalTime.of(15, 19)))
        assertEquals("eleven" to "forty", timeInWords(LocalTime.of(23, 40)))
        assertEquals("nine" to "fifty-eight", timeInWords(LocalTime.of(9, 58)))
    }

    private fun on(date: String, s: Settings = Settings()) = touchOn(LocalDate.parse(date), s)

    @Test
    fun touchesGoByTheDate() {
        assertEquals(LocalDate.of(2027, 3, 28), easter(2027))
        assertEquals(LocalDate.of(2024, 3, 31), easter(2024))
        assertEquals(LocalDate.of(2038, 4, 25), easter(2038))
        assertNull(on("2027-01-02"))
        assertEquals(SeasonalTouches.HEARTS, on("2027-02-14"))
        assertEquals(SeasonalTouches.EASTER, on("2027-03-26"))
        assertEquals(SeasonalTouches.BLOSSOM, on("2027-04-10"))
        assertEquals(SeasonalTouches.LEAVES, on("2027-10-23"))
        assertEquals(SeasonalTouches.HALLOWEEN, on("2027-10-31"))
        assertEquals(SeasonalTouches.FIREWORKS, on("2027-11-05"))
        assertEquals(SeasonalTouches.SNOW, on("2027-12-25"))
        assertEquals(SeasonalTouches.FIREWORKS, on("2027-12-31"))
        assertEquals(SeasonalTouches.SNOW, on("2027-07-01", Settings(seasonalTouches = SeasonalTouches.SNOW)))
        assertNull(on("2027-12-25", Settings(seasonalTouches = SeasonalTouches.OFF)))
    }

    @Test
    fun birthdays() {
        val s = Settings(birthdays = "Alex 14 Mar, Mary Ann 2/11; Leap 29 February, Sam 14 march")
        assertEquals("Happy birthday Alex and Sam!", birthdayLine(LocalDate.of(2027, 3, 14), s))
        assertEquals("Happy birthday Mary Ann!", birthdayLine(LocalDate.of(2027, 11, 2), s))
        assertEquals("Happy birthday Leap!", birthdayLine(LocalDate.of(2027, 2, 28), s))
        assertEquals(SeasonalTouches.CONFETTI, on("2027-03-14", s))
        assertNull(birthdayLine(LocalDate.of(2027, 3, 15), s))
        assertEquals(emptyList<Any>(), parseBirthdays(" "))
        for (bad in listOf("Alex", "Alex 32 Mar", "Alex 5 Foo", "Alex 3/13")) assertNull(bad, parseBirthdays(bad))
    }
}
