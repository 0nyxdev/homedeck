package com.homedeck.ui.glucose

import com.homedeck.alarm.MGDL_PER_MMOL
import com.homedeck.glucose.FreshnessState
import com.homedeck.glucose.GlucoseEntity
import com.homedeck.settings.GlucoseUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GlucoseMathTest {
    private val min = 60_000L
    private fun r(minute: Long, mgdl: Double = 100.0) = GlucoseEntity(minute * min, mgdl, null)

    @Test
    fun outOfOrderAndDuplicatesAreNormalised() {
        val out = sortedUnique(listOf(r(5), r(1), r(5, 999.0), r(3)))
        assertEquals(listOf(1L, 3L, 5L), out.map { it.timestamp / min })
        assertEquals(100.0, out.last().mgdl, 0.0) // first duplicate wins after sort (stable)
    }

    @Test
    fun gapBreaksRunsInsteadOfBridging() {
        val runs = splitAtGaps(listOf(r(0), r(1), r(2), r(40), r(41)), gapMs = 20 * min)
        assertEquals(listOf(3, 2), runs.map { it.size })
    }

    @Test
    fun singleAndEmptyInputs() {
        assertEquals(1, splitAtGaps(listOf(r(0))).size)
        assertEquals(0, splitAtGaps(emptyList()).size)
        assertNull(nearestReading(emptyList(), 0L))
    }

    @Test
    fun nearestReadingPicksClosestInTime() {
        val s = listOf(r(0), r(10), r(20))
        assertEquals(0L, nearestReading(s, 4 * min)!!.timestamp / min)
        assertEquals(10L, nearestReading(s, 6 * min)!!.timestamp / min)
        assertEquals(20L, nearestReading(s, 999 * min)!!.timestamp / min)
    }

    @Test
    fun scaleCoversBandAndExtremesWithRoundTicks() {
        val scale = chartScale(listOf(40.0, 250.0), lowMgdl = 70.0, highMgdl = 180.0, units = GlucoseUnit.MMOL)
        assertTrue(scale.yMin <= 40.0)
        assertTrue(scale.yMax >= 250.0)
        val ticks = chartTicks(scale)
        assertTrue(ticks.size in 2..7)
        // mmol/L ticks are whole mmol/L multiples.
        ticks.forEach { assertEquals(0.0, (it / MGDL_PER_MMOL) % 1.0, 1e-6) }
    }

    @Test
    fun scaleWithNoValuesStillCoversTargetBand() {
        val scale = chartScale(emptyList(), 70.0, 180.0, GlucoseUnit.MG_DL)
        assertTrue(scale.yMin < 70.0 && scale.yMax > 180.0)
    }

    @Test
    fun chartMapMapsWindowEdgesAndValues() {
        val map = ChartMap(left = 0f, top = 0f, right = 100f, bottom = 50f, fromMs = 0L, toMs = 60 * min, yMin = 0.0, yMax = 100.0)
        assertEquals(0f, map.x(0L), 0.001f)
        assertEquals(100f, map.x(60 * min), 0.001f)
        assertEquals(0f, map.y(100.0), 0.001f) // top of plot is high value
        assertEquals(50f, map.y(0.0), 0.001f)
        assertEquals(30 * min, map.timeAt(50f))
        assertEquals(60 * min, map.timeAt(500f)) // clamped
    }

    @Test
    fun deltaFormatsSignedFiveMinuteChange() {
        // 1 mg/dL per minute is 5 mg/dL per 5 min.
        assertEquals("+5", formatDelta(1.0, GlucoseUnit.MG_DL))
        assertEquals("-5", formatDelta(-1.0, GlucoseUnit.MG_DL))
        assertEquals("0", formatDelta(0.0, GlucoseUnit.MG_DL))
        assertEquals("+0.3", formatDelta(1.0, GlucoseUnit.MMOL))
        assertNull(formatDelta(null, GlucoseUnit.MG_DL))
        assertNull(formatDelta(Double.NaN, GlucoseUnit.MMOL))
    }

    @Test
    fun freshnessLabelsAreDistinct() {
        val labels = FreshnessState.entries.map { freshnessLabel(it, hasReading = false) }
        assertEquals(labels.size, labels.toSet().size)
        assertEquals("LIVE", freshnessLabel(FreshnessState.Live, true))
        assertEquals("DELAYED", freshnessLabel(FreshnessState.Delayed, true))
        assertEquals("STALE", freshnessLabel(FreshnessState.Stale, true))
        assertEquals("NO DATA", freshnessLabel(FreshnessState.Error, hasReading = false))
    }

    @Test
    fun onlyLiveAndDelayedAreCurrent() {
        assertEquals(true, isCurrent(FreshnessState.Live))
        assertEquals(true, isCurrent(FreshnessState.Delayed))
        assertEquals(false, isCurrent(FreshnessState.Stale))
        assertEquals(false, isCurrent(FreshnessState.Disconnected))
    }

    private fun assertTrue(b: Boolean) = assertEquals(true, b)
}
