package com.homedeck.device

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class PersonModelTest {
    private val model = PersonModel(File("src/main/assets/person.bin").inputStream())
    private fun score(pixel: (x: Int, y: Int) -> Int) = model.score(IntArray(96 * 96) { pixel(it % 96, it / 96) })

    /** Expected scores are from Google's own runtime, printed by scripts/person-model.py. */
    @Test
    fun `agrees with the original network`() {
        assertEquals(0.3125f, score { _, _ -> 90 }, 0.03f)
        assertEquals(0.094f, score { x, y -> (x * 7 + y * 13) % 256 }, 0.03f)
        assertEquals(0.078f, score { x, y -> if ((x - 48) * (x - 48) + (y - 40) * (y - 40) < 500) 200 else 60 }, 0.03f)
    }

    @Test
    fun `the middle square is what the model sees`() {
        val wide = ByteArray(176 * 144) { if (it % 176 in 16 until 160) 200.toByte() else 0 }
        assertArrayEquals(IntArray(96 * 96) { 200 }, shrinkToModel(wide, 176, 144))
    }
}
