package com.homedeck.glucose.demo

import com.homedeck.glucose.GlucoseRepository
import com.homedeck.glucose.LibreLinkUpClient
import com.homedeck.glucose.ReadingSource
import com.homedeck.glucose.Trend
import com.homedeck.glucose.store.FakeGlucoseDao
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoSourceTest {
    private val now = 1_765_000_000_000L
    private val min = 60_000L

    @Test
    fun sameSlotAndScenarioGiveSameReading() {
        val a = DemoCurve(DemoScenario.NORMAL, now).readingAt(now)
        assertEquals(a, DemoCurve(DemoScenario.NORMAL, now).readingAt(now + 2 * min))
        assertEquals(com.homedeck.glucose.ReadingSource.DEMO, a.source)
    }

    @Test
    fun backfillCovers24HoursOldestFirst() {
        val curve = DemoCurve(DemoScenario.NORMAL, now)
        val readings = curve.backfill()
        assertEquals(289, readings.size)
        assertEquals(24 * 60 * min, readings.last().timestampMillis - readings.first().timestampMillis)
        assertEquals(curve.slotOf(now), readings.last().timestampMillis)
        assertTrue(readings.zipWithNext().all { (x, y) -> x.timestampMillis < y.timestampMillis })
    }

    @Test
    fun staleScenarioEndsThirtyMinutesAgo() {
        val last = DemoCurve(DemoScenario.STALE, now).backfill().last()
        assertTrue(now - last.timestampMillis >= 30 * min)
    }

    @Test
    fun scenarioValuesStayInTheirBand() {
        val curve = { s: DemoScenario -> DemoCurve(s, now).backfill().map { it.mgdl } }
        assertTrue(curve(DemoScenario.NORMAL).all { it in 60.0..180.0 })
        assertTrue(curve(DemoScenario.LOW).all { it in 50.0..80.0 })
        assertTrue(curve(DemoScenario.URGENT_LOW).all { it < 55.0 })
        assertTrue(curve(DemoScenario.HIGH).all { it > 180.0 })
    }

    @Test
    fun pinnedScenariosLandOnTheirTargetAtNow() {
        val last = { s: DemoScenario -> DemoCurve(s, now).backfill().last().mgdl }
        assertTrue(last(DemoScenario.HIGH) > 250.0)
        assertEquals(62.0, last(DemoScenario.LOW), 3.0)
        assertEquals(46.0, last(DemoScenario.URGENT_LOW), 3.0)
        assertEquals(110.0, last(DemoScenario.STALE), 3.0)
    }

    @Test
    fun normalCurveHasMealRisesAndFallsNotOneHourSines() {
        val trends = DemoCurve(DemoScenario.NORMAL, now).backfill().map { it.trend }.toSet()
        // Post-meal decay is gentle (under 1 mg/dL per min), so it reads as stable rather than falling.
        assertTrue(Trend.RISING in trends || Trend.RISING_QUICKLY in trends)
        assertTrue(Trend.STABLE in trends)
        // Meal rises are fast but not step changes: at most about 7 mg/dL of clean slope per 5 min, plus noise.
        val values = DemoCurve(DemoScenario.NORMAL, now).backfill().map { it.mgdl }
        assertTrue(values.zipWithNext().all { (x, y) -> kotlin.math.abs(x - y) <= 12.0 })
    }

    @Test
    fun overnightIsFlat() {
        val calendar = java.util.Calendar.getInstance()
        val night = DemoCurve(DemoScenario.NORMAL, now).backfill().filter {
            calendar.timeInMillis = it.timestampMillis
            calendar.get(java.util.Calendar.HOUR_OF_DAY) in 1..4
        }.map { it.mgdl }
        assertTrue(night.size > 10)
        assertTrue(night.max() - night.min() < 10.0)
    }

    @Test
    fun sourceFeedsRepositoryWithoutRealPolling() = runBlocking {
        val dao = FakeGlucoseDao()
        val repo = GlucoseRepository(LibreLinkUpClient(), dao, credentials = { null }, clock = { now })
        repo.enterDemo()
        val source = DemoGlucoseSource(repo, DemoScenario.HIGH, clock = { now }, tickMillis = 3_600_000)
        source.start()
        withTimeout(5_000) { repo.state.first { it.latest != null } }
        source.stop()
        assertEquals(289, dao.rows.size)
        assertTrue(repo.state.value.demo)
        assertEquals(ReadingSource.DEMO, repo.state.value.latest!!.source)
    }

    // Demo should exercise the trend arrow, not sit on STABLE all day.
    @Test
    fun normalDayShowsRisingAndFallingTrends() {
        val trends = DemoCurve(DemoScenario.NORMAL, now).backfill().map { it.trend }.toSet()
        assertTrue(com.homedeck.glucose.Trend.RISING in trends)
        assertTrue(com.homedeck.glucose.Trend.FALLING in trends)
    }
}
