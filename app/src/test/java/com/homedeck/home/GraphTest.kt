package com.homedeck.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GraphTest {
    private val now = 1_800_000_000_000L
    private fun ago(minutes: Double, value: Float) = Reading(now - (minutes * 60_000).toLong(), value)

    @Test
    fun readsWhatHomeAssistantSends() {
        val body = """[[{"entity_id":"sensor.pc","state":"120.5","attributes":{},"last_changed":"2027-01-01T20:00:00+00:00"},
            {"state":"unavailable","last_changed":"2027-01-01T20:00:05.1+00:00"},{"state":"130","last_changed":"2027-01-01T20:00:10.500000+00:00"}]]"""
        val got = readings(body)
        assertEquals(listOf(120.5f, 130f), got.map { it.value })
        assertEquals(10_500L, got[1].at - got[0].at)
        assertTrue(readings("[]").isEmpty())
    }

    @Test
    fun anHourBecomesHeights() {
        // Older than the hour: what it was when the hour began. Then twice as much, half an hour ago.
        val g = graph(listOf(ago(90.0, 100f), ago(30.5, 150f), ago(30.2, 250f)), now)
        assertEquals(60, g.size)
        assertEquals(0f, g.first())
        assertEquals("averaged, and kept until the next reading", 1f, g.last())
        assertEquals(0f, g[28])
        assertEquals(1f, g[30])
    }

    @Test
    fun aSensorThatJustStartedHasNoPast() {
        val g = graph(listOf(ago(5.5, 10f), ago(1.5, 20f)), now)
        assertNull(g[53])
        assertEquals(0f, g[54])
        assertEquals(1f, g[59])
        assertTrue(graph(emptyList(), now).isEmpty())
    }

    @Test
    fun noiseStaysFlat() {
        val g = graph(listOf(ago(50.0, 100f), ago(20.0, 101f)), now).filterNotNull()
        assertTrue("$g", g.all { it in 0.4f..0.6f })
        assertTrue("nothing used", graph(listOf(ago(50.0, 0f)), now).filterNotNull().all { it == 0.5f })
    }
}
