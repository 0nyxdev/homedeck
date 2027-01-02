package com.homedeck.nerdochat

import org.junit.Assert.assertEquals
import org.junit.Test

class InkTest {
    @Test
    fun paperIsAsTallAsWhatIsOnIt() {
        fun rows(vararg y: Int) = inkedRows(IntArray(PAPER_W * PAPER_H).also { p -> y.forEach { p[it * PAPER_W + 5] = 0xFF shl 24 } })
        assertEquals(listOf(0, 1, 1, 2, 5), listOf(rows(), rows(0), rows(15), rows(3, 16), rows(79)))
    }
}
