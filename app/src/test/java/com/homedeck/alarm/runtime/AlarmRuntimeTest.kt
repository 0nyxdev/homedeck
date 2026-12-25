package com.homedeck.alarm.runtime

import com.homedeck.alarm.AlarmState
import com.homedeck.alarm.AlarmStateStore
import com.homedeck.alarm.AlarmTones
import com.homedeck.alarm.AlarmType
import com.homedeck.alarm.GlucoseReading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlarmRuntimeTest {

    @Test
    fun everyTypeHasADistinctAudibleLoop() {
        val loops = AlarmType.entries.associateWith { AlarmTones.samples(it) }
        loops.forEach { (type, s) ->
            assertEquals("$type length", AlarmTones.RATE * 2, s.size)
            // As loud as the format allows: near full scale, and well above a sine's 0.71 of its peak while sounding.
            val sounding = s.map { it / Short.MAX_VALUE.toDouble() }.filter { it != 0.0 }
            assertTrue("$type peak", sounding.max() > 0.95 && sounding.max() <= 1.0)
            assertTrue("$type is quiet", kotlin.math.sqrt(sounding.sumOf { it * it } / sounding.size) > 0.8)
        }
        for (a in AlarmType.entries) for (b in AlarmType.entries) {
            if (a != b) assertNotEquals("$a and $b share a tone", loops[a]!!.toList(), loops[b]!!.toList())
        }
    }

    @Test
    fun escalationStartsQuietAndReachesCeilingNeverAbove() {
        val start = AlarmTones.escalatedVolume(0, 0.8f)
        val end = AlarmTones.escalatedVolume(AlarmTones.ESCALATE_MILLIS * 3, 0.8f)
        assertTrue("starts below ceiling", start < 0.8f)
        assertEquals(0.8f, end, 1e-6f)
        var previous = 0f
        for (ms in 0L..AlarmTones.ESCALATE_MILLIS step 2_000L) {
            val v = AlarmTones.escalatedVolume(ms, 0.8f)
            assertTrue("never decreases", v >= previous)
            previous = v
        }
    }

    @Test
    fun persistedStateRoundTripsAndDropsUnknownNames() {
        val state = AlarmState(
            active = setOf(AlarmType.LOW),
            acknowledged = setOf(AlarmType.LOW),
            snoozedUntil = mapOf(AlarmType.LOW to 123_456L),
        )
        val snapshot = AlarmStateStore.Snapshot(state, GlucoseReading(99L, 64))
        val decoded = AlarmStateStore.decode(AlarmStateStore.encode(snapshot))
        assertEquals(snapshot, decoded)

        val legacy = AlarmStateStore.decode(
            """{"active":["LOW","GONE"],"snoozedUntil":{"NOPE":5}}""",
        )
        assertEquals(setOf(AlarmType.LOW), legacy.state.active)
        assertEquals(emptyMap<AlarmType, Long>(), legacy.state.snoozedUntil)
        assertNull(legacy.reading)
    }
}
