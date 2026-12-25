package com.homedeck.media

import org.junit.Assert.assertEquals
import org.junit.Test

class PackRowsTest {
    /** The same tiles as the companion's `half_width_tiles_share_rows_and_wrap`, so its preview matches the Show. */
    @Test
    fun halfTilesShareRowsAndWideOnesWrap() {
        assertEquals(listOf(listOf(0, 1, 2), listOf(3, 4), listOf(5)), packRows(listOf(true, true, false, false, true, false), 4))
        assertEquals(listOf((0..5).toList(), listOf(6)), packRows(List(7) { true }, 6))
        assertEquals(emptyList<List<Int>>(), packRows(emptyList(), 4))
    }
}
