package com.homedeck.glucose.store

import com.homedeck.glucose.FreshnessState
import com.homedeck.glucose.GlucoseReading
import com.homedeck.glucose.GlucoseRepository
import com.homedeck.glucose.GlucoseState
import com.homedeck.glucose.LibreLinkUpClient
import com.homedeck.glucose.ReadingSource
import com.homedeck.glucose.Trend
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GlucoseStoreTest {
    private val now = 1_765_000_000_000L
    private val min = 60_000L

    private fun reading(ts: Long, mgdl: Double = 100.0) = GlucoseReading(ts, mgdl, Trend.STABLE)

    private fun repo(dao: FakeGlucoseDao) =
        GlucoseRepository(LibreLinkUpClient(), dao, credentials = { null }, clock = { now })

    @Test
    fun deltaUsesLastTwoReadingsAndNullsLargeGaps() = runBlocking {
        val repo = repo(FakeGlucoseDao())
        repo.enterDemo()
        repo.ingestDemo(listOf(reading(now - 5 * min, 100.0), reading(now, 130.0)))
        assertEquals(6.0, repo.state.value.deltaPerMinute()!!, 1e-9)

        repo.ingestDemo(listOf(reading(now + 1 * min, 131.0)))
        assertEquals(1.0, repo.state.value.deltaPerMinute()!!, 1e-9)

        val far = GlucoseState(latest = reading(now), previous = reading(now - 20 * min))
        assertNull(far.deltaPerMinute())
        assertNull(GlucoseState(latest = reading(now)).deltaPerMinute())
    }

    @Test
    fun sameTimestampIsDeduplicated() = runBlocking {
        val dao = FakeGlucoseDao()
        val repo = repo(dao)
        repo.enterDemo()
        repo.ingestDemo(listOf(reading(now, 120.0)))
        repo.ingestDemo(listOf(reading(now, 120.0)))
        assertEquals(1, dao.rows.size)
        assertNull(repo.state.value.previous)
    }

    @Test
    fun retentionDropsRowsOlderThan30Days() = runBlocking {
        val dao = FakeGlucoseDao()
        val repo = repo(dao)
        repo.enterDemo()
        repo.ingestDemo(listOf(reading(now - 31L * 24 * 60 * min), reading(now)))
        assertEquals(listOf(now), dao.rows.values.map { it.timestamp })
    }

    @Test
    fun hydrateSeedsLatestFromStoredRealReadings() = runBlocking {
        val dao = FakeGlucoseDao()
        dao.upsert(listOf(reading(now - 10 * min, 90.0).let { r ->
            com.homedeck.glucose.GlucoseEntity(r.timestampMillis, r.mgdl, r.trend?.name)
        }, com.homedeck.glucose.GlucoseEntity(now - 5 * min, 95.0, Trend.RISING.name)))
        val repo = repo(dao)
        // Poll fails at the credentials step (no network), but hydration has already run.
        runCatching { repo.poll() }
        assertEquals(now - 5 * min, repo.state.value.latest!!.timestampMillis)
        assertEquals(now - 10 * min, repo.state.value.previous!!.timestampMillis)
        assertTrue(repo.state.value.notConfigured)
    }

    @Test
    fun realPollIsNoOpInDemoAndHistoryIsSeparated() = runBlocking {
        val dao = FakeGlucoseDao()
        dao.upsert(listOf(com.homedeck.glucose.GlucoseEntity(now, 80.0, null)))
        val repo = repo(dao)
        repo.enterDemo()
        repo.ingestDemo(listOf(reading(now, 200.0)))
        assertNull(repo.poll())
        val shown = repo.history(0, Long.MAX_VALUE).first()
        assertEquals(1, shown.size)
        assertEquals(ReadingSource.DEMO.name, shown[0].source)
        assertTrue(repo.state.value.demo)

        repo.exitDemo()
        assertEquals(listOf(ReadingSource.LIBRE_LINK_UP.name), dao.rows.values.map { it.source })
        assertEquals(1, repo.history(0, Long.MAX_VALUE).first().size)
        assertTrue(!repo.state.value.demo)
    }

    @Test
    fun freshnessStates() {
        val none = GlucoseState()
        assertEquals(FreshnessState.Connecting, none.freshness(now))
        assertEquals(FreshnessState.Error, none.copy(error = "x").freshness(now))
        assertEquals(FreshnessState.NotConfigured, none.copy(notConfigured = true).freshness(now))
        assertEquals(FreshnessState.AuthRequired, none.copy(authRequired = true).freshness(now))
        val at = { age: Long -> GlucoseState(latest = reading(now - age * min)) }
        assertEquals(FreshnessState.Live, at(2).freshness(now))
        assertEquals(FreshnessState.Delayed, at(8).freshness(now))
        assertEquals(FreshnessState.Stale, at(20).freshness(now))
        assertEquals(FreshnessState.Disconnected, at(20).copy(error = "x").freshness(now))
    }
}
