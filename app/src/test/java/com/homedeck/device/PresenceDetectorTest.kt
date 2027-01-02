package com.homedeck.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PresenceDetectorTest {
    private val room = FloatArray(192) { 20f + it }
    private val person = room.copyOf().also { for (i in 80..83) it[i] += 30f }
    private val yes = { 0.9f }
    private val no = { 0.1f }

    private fun settled() = PresenceDetector(60_000).apply { repeat(PresenceDetector.SETTLE_FRAMES) { update(0, room, yes) } }
    private fun occupied() = settled().apply { update(500, person, yes); update(1_000, person, yes) }

    @Test
    fun `a moving person is here at the second look`() {
        val d = settled()
        assertFalse(d.update(500, person, yes))
        assertTrue(d.update(1_000, person, yes))
    }

    @Test
    fun `movement that isn't a person doesn't count`() {
        val d = settled()
        for (i in 1..20) assertFalse(d.update(i * 500L, if (i % 2 == 0) room else person, no))
    }

    @Test
    fun `a still room asks the model only once a minute, and never counts as someone`() {
        var asked = 0
        val d = settled()
        for (i in 1..240) d.update(i * 500L, room) { asked++; 1f }
        assertEquals(2, asked)
        assertFalse(d.here)
    }

    @Test
    fun `someone at a desk stays here, and the screen goes back once they leave`() {
        val d = occupied()
        for (t in 3_000L..300_000L step 2_000) assertTrue(d.update(t, if (t % 4_000 == 1_000L) room else person, yes))
        // Gone: the room is still, even if the model would mistake the chair for a person.
        assertTrue(d.update(350_000, room, no))
        assertFalse(d.update(361_000, room, yes))
    }

    /** Someone who came into a room that scores [empty] with nobody in it, and sat down at 2 s. */
    private fun satDown(empty: Float) = settled().apply {
        update(500, room) { empty }
        update(1_000, person, yes)
        assertTrue(update(1_500, person, yes))
    }

    @Test
    fun `someone sitting completely still stays here until they leave`() {
        val d = satDown(empty = 0.24f)
        for (t in 3_000L..1_200_000L step 2_000) assertTrue(d.update(t, person, yes))
        assertTrue(d.update(1_210_000, room) { 0.24f })
        assertFalse(d.update(1_270_000, room) { 0.24f })
    }

    @Test
    fun `an empty room that looks like a person doesn't keep them here`() {
        val d = satDown(empty = 0.6f)
        for (t in 3_000L..59_000L step 2_000) assertTrue(d.update(t, person) { 0.65f })
        assertFalse(d.update(70_000, person) { 0.65f })
    }

    @Test
    fun `nothing moving for over half an hour is not a person`() {
        val d = satDown(empty = 0.24f)
        for (t in 3_000L..1_799_000L step 2_000) assertTrue(d.update(t, person, yes))
        for (t in 1_801_000L..1_870_000L step 2_000) d.update(t, person, yes)
        assertFalse(d.here)
    }

    @Test
    fun `a pet after they leave doesn't keep them here`() {
        val d = occupied()
        assertTrue(d.update(30_000, room, no))
        assertFalse(d.update(61_000, person, no))
    }

    @Test
    fun `the screen dimming as someone leaves does not bring them back`() {
        val d = occupied()
        assertFalse(d.update(61_000, person, no))
        assertFalse(d.update(61_500, room, yes))
        repeat(PresenceDetector.SETTLE_FRAMES + 2) { assertFalse(d.update(62_000L + it * 500, room, yes)) }
    }

    @Test
    fun `sensor noise and exposure changes are not movement`() {
        val noisy = FloatArray(192) { room[it] + if (it % 2 == 0) 1.5f else -1.5f }
        assertFalse(PresenceDetector.moved(room, noisy))
        assertFalse(PresenceDetector.moved(room, FloatArray(192) { room[it] * 1.3f }))
        assertFalse("one cell is a glitch", PresenceDetector.moved(room, room.copyOf().also { it[5] += 40f }))
        assertTrue("but movement during one is", PresenceDetector.moved(room, FloatArray(192) { person[it] * 1.2f }))
    }
}
