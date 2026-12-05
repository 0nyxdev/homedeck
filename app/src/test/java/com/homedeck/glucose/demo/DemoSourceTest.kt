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
        val a = DemoCurve(DemoScenario.NORMAL).readingAt(now)
        assertEquals(a, DemoCurve(DemoScenario.NORMAL).readingAt(now + 2 * min))
        assertEquals(com.homedeck.glucose.ReadingSource.DEMO, a.source)
    }

    @Test
    fun backfillCovers24HoursOldestFirst() {
        val readings = DemoCurve(DemoScenario.NORMAL).backfill(now)
        assertEquals(289, readings.size)
        assertEquals(24 * 60 * min, readings.last().timestampMillis - readings.first().timestampMillis)
        assertEquals(DemoCurve(DemoScenario.NORMAL).slotOf(now), readings.last().timestampMillis)
        assertTrue(readings.zipWithNext().all { (x, y) -> x.timestampMillis < y.timestampMillis })
    }

    @Test
    fun staleScenarioEndsThirtyMinutesAgo() {
        val last = DemoCurve(DemoScenario.STALE).backfill(now).last()
        assertTrue(now - last.timestampMillis >= 30 * min)
    }

    @Test
    fun scenarioValuesStayInTheirBand() {
        val curve = { s: DemoScenario -> DemoCurve(s).backfill(now).map { it.mgdl } }
        assertTrue(curve(DemoScenario.NORMAL).all { it in 60.0..160.0 })
        assertTrue(curve(DemoScenario.LOW).all { it in 50.0..80.0 })
        assertTrue(curve(DemoScenario.URGENT_LOW).all { it < 55.0 })
        assertTrue(curve(DemoScenario.HIGH).all { it > 180.0 })
    }

    @Test
    fun trendFollowsCurveSlope() {
        // At minute 0 the sine is rising at its steepest (about 2 mg/dL per minute).
        assertEquals(Trend.RISING_QUICKLY, DemoCurve(DemoScenario.NORMAL).readingAt(0).trend)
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
}
