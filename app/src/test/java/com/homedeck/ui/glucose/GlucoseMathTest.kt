package com.homedeck.ui.glucose

import com.homedeck.glucose.FreshnessState
import com.homedeck.glucose.GlucoseBand
import com.homedeck.glucose.GlucoseEntity
import com.homedeck.glucose.GlucoseUnit
import com.homedeck.glucose.MGDL_PER_MMOL
import com.homedeck.glucose.bandOf
import com.homedeck.glucose.isCurrent
import com.homedeck.glucose.ratePerMinute
import com.homedeck.glucose.sortedUnique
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
        assertTrue(ticks.size in 2..6)
        // mmol/L ticks are whole mmol/L multiples.
        ticks.forEach { assertEquals(0.0, (it / MGDL_PER_MMOL) % 1.0, 1e-6) }
    }

    @Test
    fun scaleNeverStartsAtZeroAndTicksStayInRange() {
        val scale = chartScale(listOf(120.0, 130.0, 150.0), 70.0, 180.0, GlucoseUnit.MG_DL)
        assertTrue(scale.yMin > 0.0)
        assertTrue(scale.yMin < 120.0)
        assertTrue(scale.yMax > 150.0)
        val ticks = chartTicks(scale)
        assertTrue(ticks.size in 2..8)
        assertTrue(ticks.all { it >= scale.yMin && it <= scale.yMax })
    }

    @Test
    fun tickStepKeepsThreeOrFourLabelsForTypicalRanges() {
        listOf(GlucoseUnit.MG_DL, GlucoseUnit.MMOL).forEach { units ->
            for (span in listOf(120.0, 150.0, 200.0, 260.0, 400.0)) {
                val lo = 50.0
                val count = tickCount(lo, lo + span, tickStepMgdl(lo, lo + span, units))
                assertTrue("span $span $units gave $count", count in 2..8)
            }
        }
    }

    @Test
    fun relativeTicksEndAtNowAndLabelAgo() {
        assertEquals(listOf(180L, 120L, 60L, 0L), relativeTickMinutes(3))
        assertEquals(listOf(60L, 40L, 20L, 0L), relativeTickMinutes(1))
        assertEquals(listOf(1440L, 1080L, 720L, 360L, 0L), relativeTickMinutes(24))
        assertEquals("60m ago", relativeTimeLabel(60, 1))
        assertEquals("3h ago", relativeTimeLabel(180, 3))
        assertEquals("18h ago", relativeTimeLabel(1080, 24))
        assertEquals("Now", relativeTimeLabel(0, 24))
    }

    @Test
    fun axisLabelsAreWholeUnits() {
        assertEquals("6", axisLabel(6 * MGDL_PER_MMOL, GlucoseUnit.MMOL))
        assertEquals("150", axisLabel(150.0, GlucoseUnit.MG_DL))
    }

    @Test
    fun statusWordNamesTheBandOrWhyThereIsNoCurrentValue() {
        assertEquals("In range", statusWord(6.4 * MGDL_PER_MMOL, true, 70, 180, 55))
        assertEquals("High", statusWord(250.0, true, 70, 180, 55))
        assertEquals("Low", statusWord(65.0, true, 70, 180, 55))
        assertEquals("Urgent low", statusWord(50.0, true, 70, 180, 55))
        assertEquals("Stale", statusWord(null, true, 70, 180, 55))
        assertEquals("No reading", statusWord(null, false, 70, 180, 55))
    }

    @Test
    fun monotoneCurveNeverOvershootsNeighbours() {
        val xs = floatArrayOf(0f, 10f, 20f, 30f, 40f, 50f)
        val ys = floatArrayOf(10f, 10f, 80f, 20f, 20f, 60f)
        val m = monotoneTangents(xs, ys)
        for (i in 0 until xs.size - 1) {
            val dx = (xs[i + 1] - xs[i]) / 3f
            val c1 = ys[i] + m[i] * dx
            val c2 = ys[i + 1] - m[i + 1] * dx
            val lo = minOf(ys[i], ys[i + 1]) - 1e-3f
            val hi = maxOf(ys[i], ys[i + 1]) + 1e-3f
            for (k in 0..20) {
                val t = k / 20f
                val u = 1 - t
                val y = u * u * u * ys[i] + 3 * u * u * t * c1 + 3 * u * t * t * c2 + t * t * t * ys[i + 1]
                assertTrue("segment $i overshoots at t=$t: $y", y in lo..hi)
            }
        }
        // Flat at local extremes so the curve does not bulge past them.
        assertEquals(0f, m[1], 0f)
        assertEquals(0f, m[3], 0f)
    }

    @Test
    fun bandsIncludeTheExactAlarmThresholds() {
        assertEquals(GlucoseBand.Low, bandOf(60.0, 70, 180))
        assertEquals(GlucoseBand.Low, bandOf(70.0, 70, 180))
        assertEquals(GlucoseBand.High, bandOf(180.0, 70, 180))
        assertEquals(GlucoseBand.InRange, bandOf(179.0, 70, 180))
        assertEquals("Low", statusWord(70.0, true, 70, 180, 55))
        assertEquals("High", statusWord(180.0, true, 70, 180, 55))
        assertEquals(GlucoseBand.High, bandOf(200.0, 70, 180))
        assertEquals(GlucoseBand.InRange, bandOf(100.0, 70, 180))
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
        assertEquals("−5", formatDelta(-1.0, GlucoseUnit.MG_DL))
        assertEquals("0", formatDelta(0.0, GlucoseUnit.MG_DL))
        assertEquals("+0.3", formatDelta(1.0, GlucoseUnit.MMOL))
        assertNull(formatDelta(null, GlucoseUnit.MG_DL))
        assertNull(formatDelta(Double.NaN, GlucoseUnit.MMOL))
    }

    @Test
    fun onlyLiveAndDelayedAreCurrent() {
        assertEquals(true, isCurrent(FreshnessState.Live))
        assertEquals(true, isCurrent(FreshnessState.Delayed))
        assertEquals(false, isCurrent(FreshnessState.Stale))
        assertEquals(false, isCurrent(FreshnessState.Disconnected))
    }

    private fun assertTrue(b: Boolean) = assertEquals(true, b)
    private fun assertTrue(message: String, b: Boolean) = org.junit.Assert.assertTrue(message, b)

    @Test
    fun rateFitsTheWholeWindow() {
        // A steady 2 mg/dL/min rise.
        val rise = (0..9).map { r(it.toLong(), 100.0 + 2 * it) }
        assertEquals(2.0, ratePerMinute(rise, 10 * min, 120.0)!!, 1e-9)
        // Today's live feed at 14:00-14:05: a swing up then down reads as a single arrow at most, not a double.
        val zigzag = listOf(6.2, 6.3, 6.8, 7.1, 7.2, 7.3, 7.2, 7.1, 6.9, 6.7, 6.5, 6.2, 6.0, 5.9, 5.8)
            .mapIndexed { i, mmol -> r(i.toLong(), mmol * 18) }
        assertTrue(ratePerMinute(zigzag, 15 * min, 5.8 * 18)!! >= -2.0)
        assertNull(ratePerMinute(listOf(r(7), r(8), r(9)), 10 * min, 120.0)) // too few
        assertNull(ratePerMinute((6..9).map { r(it.toLong()) } + r(9), 10 * min, 120.0)) // under five minutes
    }

    @org.junit.Test
    fun arrowFollowsAbbottBands() {
        assertEquals(com.homedeck.glucose.Trend.RISING_QUICKLY, com.homedeck.glucose.Trend.forRate(3.5)) // tonight's 4.2 -> 5.8 mmol/L in 9 minutes
        assertEquals(com.homedeck.glucose.Trend.RISING, com.homedeck.glucose.Trend.forRate(1.0))
        assertEquals(com.homedeck.glucose.Trend.STABLE, com.homedeck.glucose.Trend.forRate(0.9))
        assertEquals(com.homedeck.glucose.Trend.STABLE, com.homedeck.glucose.Trend.forRate(-0.9))
        assertEquals(com.homedeck.glucose.Trend.FALLING, com.homedeck.glucose.Trend.forRate(-2.0))
        assertEquals(com.homedeck.glucose.Trend.FALLING_QUICKLY, com.homedeck.glucose.Trend.forRate(-2.1))
    }
}

class FittedAxisTest {
    @org.junit.Test
    fun axisFitsDataWithMinimumSpan() {
        val s = chartScale(listOf(110.0, 130.0), 70.0, 180.0, GlucoseUnit.MMOL)
        // Fits the data (no forced target band) but never narrower than 4 mmol/L.
        org.junit.Assert.assertTrue(s.yMin > 40.0 && s.yMin < 110.0 && s.yMax > 130.0)
        org.junit.Assert.assertTrue(s.yMax - s.yMin >= 72.0)
    }
}

class TimeInRangeTest {
    @org.junit.Test
    fun splitsReadingsByTargetRange() {
        fun at(minute: Int, mgdl: Double) = com.homedeck.glucose.GlucoseEntity(minute * 60_000L, mgdl, null)
        // An hour in range as 5 points, then 20 minutes low as 21: a quarter of the time, not four fifths of the points.
        val points = (0..60 step 15).map { at(it, 100.0) } + (61..80).map { at(it, 60.0) }
        val t = timeInRange(points, 70.0, 180.0)!!
        org.junit.Assert.assertEquals(0.25f, t.below, 0.01f)
        org.junit.Assert.assertEquals(0.75f, t.inRange, 0.01f)
        org.junit.Assert.assertEquals(0f, t.above, 1e-6f)
        org.junit.Assert.assertNull(timeInRange(emptyList(), 70.0, 180.0))
    }
}

class DownsampleTest {
    @org.junit.Test
    fun averagesDenseRunsAndKeepsShortOnes() {
        val run = (0 until 10).map { com.homedeck.glucose.GlucoseEntity(timestamp = it * 300_000L, mgdl = if (it % 2 == 0) 100.0 else 102.0, trend = null) }
        val d = downsample(run, 5)
        org.junit.Assert.assertEquals(5, d.size)
        d.forEach { org.junit.Assert.assertEquals(101.0, it.mgdl, 1e-9) }
        org.junit.Assert.assertSame(run, downsample(run, 20))
    }
}

class ChartReadingsTest {
    private val min = 60_000L
    private fun live(m: Int, mgdl: Double) = com.homedeck.glucose.GlucoseEntity(m * min, mgdl, null, receivedAt = m * min + 30_000)
    private fun history(m: Int, mgdl: Double) = com.homedeck.glucose.GlucoseEntity(m * min + 1_000, mgdl, null, receivedAt = (m + 20) * min)
    private fun truth(m: Int) = 120.0 + m / 2.0
    private fun jitter(m: Int) = if (m % 2 == 0) 12.0 else -12.0
    private fun roughness(p: List<com.homedeck.glucose.GlucoseEntity>) =
        p.maxOf { kotlin.math.abs(it.mgdl - (120.0 + it.timestamp / min / 2.0)) }

    @org.junit.Test
    fun drawsHistoryThenASmoothedTailEndingOnTheLatest() {
        val raw = (0..70).map { live(it, truth(it) + jitter(it)) }
        val drawn = chartReadings(raw + (0..45 step 15).map { history(it, truth(it)) })
        // Where history exists it is all that is drawn.
        org.junit.Assert.assertEquals(listOf(0, 15, 30, 45).map { it * min + 1_000 }, drawn.filter { it.timestamp in 1L..46 * min }.map { it.timestamp }.take(4))
        // The tail is smoothed, apart from its last couple of minutes, which close on the exact latest value.
        val tail = drawn.filter { it.timestamp > 46 * min }
        org.junit.Assert.assertTrue(roughness(tail.filter { it.timestamp <= 66 * min }) < 3.0)
        org.junit.Assert.assertEquals(raw.last(), drawn.last())
        org.junit.Assert.assertEquals(drawn.map { it.timestamp }.distinct().sorted(), drawn.map { it.timestamp })
    }

    @org.junit.Test
    fun liveFillsGapsInHistoryAndHistoryAloneIsUntouched() {
        val old = listOf(history(0, 100.0), history(15, 110.0), history(90, 120.0))
        org.junit.Assert.assertEquals(old, chartReadings(old))
        val drawn = chartReadings(old + (40..60).map { live(it, 115.0) } + live(95, 121.0))
        org.junit.Assert.assertEquals(21, drawn.count { it.timestamp in 40 * min..60 * min })
        org.junit.Assert.assertTrue(chartReadings(emptyList()).isEmpty())
    }

    @org.junit.Test
    fun theRateIgnoresHistoryBesideLive() {
        val raw = (0..14).map { live(it, 100.0 + 2 * it) }
        org.junit.Assert.assertEquals(2.0, ratePerMinute(raw + history(5, 150.0), 15 * min, 130.0)!!, 1e-9)
    }
}
