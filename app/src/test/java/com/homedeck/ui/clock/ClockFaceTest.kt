package com.homedeck.ui.clock

import org.junit.Assert.assertEquals
import org.junit.Test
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

    @Test
    fun romanNumerals() {
        assertEquals(listOf("I", "IV", "IX", "XIV", "XXXVIII", "XLIX", "LIX"), listOf(1, 4, 9, 14, 38, 49, 59).map(::roman))
    }
}
