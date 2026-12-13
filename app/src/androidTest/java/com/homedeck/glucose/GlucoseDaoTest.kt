package com.homedeck.glucose

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GlucoseDaoTest {
    private lateinit var db: HomeDeckDatabase
    private lateinit var dao: GlucoseDao
    private val live = ReadingSource.LIBRE_LINK_UP.name
    private val demo = ReadingSource.DEMO.name

    @Before
    fun open() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, HomeDeckDatabase::class.java).build()
        dao = db.glucoseDao()
    }

    @After
    fun close() = db.close()

    private fun row(ts: Long, mgdl: Double = 100.0, source: String = live) =
        GlucoseEntity(timestamp = ts, mgdl = mgdl, trend = "STABLE", source = source)

    @Test
    fun upsertSameKeyReplacesRow() = runBlocking {
        dao.upsert(listOf(row(1_000L, 100.0)))
        dao.upsert(listOf(row(1_000L, 142.0)))
        val rows = dao.recent(live, 10)
        assertEquals(1, rows.size)
        assertEquals(142.0, rows.single().mgdl, 0.0)
    }

    @Test
    fun sameTimestampDifferentSourceCoexists() = runBlocking {
        dao.upsert(listOf(row(1_000L, source = live), row(1_000L, source = demo)))
        assertEquals(1, dao.recent(live, 10).size)
        assertEquals(1, dao.recent(demo, 10).size)
    }

    @Test
    fun recentIsNewestFirstAndLimitedAndSourceScoped() = runBlocking {
        dao.upsert((1..5).map { row(it * 1_000L) } + row(9_000L, source = demo))
        val recent = dao.recent(live, 3)
        assertEquals(listOf(5_000L, 4_000L, 3_000L), recent.map { it.timestamp })
    }

    @Test
    fun rangeIsInclusiveAscendingAndSourceScoped() = runBlocking {
        dao.upsert((1..5).map { row(it * 1_000L) } + row(3_000L, source = demo))
        val inRange = dao.range(2_000L, 4_000L, live).first()
        assertEquals(listOf(2_000L, 3_000L, 4_000L), inRange.map { it.timestamp })
    }

    @Test
    fun pruneRemovesOnlyOlderRows() = runBlocking {
        dao.upsert(listOf(row(1_000L), row(2_000L), row(3_000L)))
        assertEquals(2, dao.pruneOlderThan(3_000L))
        assertEquals(listOf(3_000L), dao.recent(live, 10).map { it.timestamp })
    }

    @Test
    fun deleteSourceKeepsOtherSources() = runBlocking {
        dao.upsert(listOf(row(1_000L), row(1_000L, source = demo)))
        dao.deleteSource(demo)
        assertEquals(0, dao.recent(demo, 10).size)
        assertEquals(1, dao.recent(live, 10).size)
    }

    @Test
    fun historyBesideLiveIsDroppedLoneHistoryStays() = runBlocking {
        val m = 60_000L
        fun liveRow(ts: Long, mgdl: Double) = row(ts, mgdl).copy(receivedAt = ts + m)
        fun histRow(ts: Long, mgdl: Double) = row(ts, mgdl).copy(receivedAt = ts + 20 * m)
        dao.upsert(listOf(liveRow(10 * m, 100.0), histRow(10 * m + 1_000, 120.0), liveRow(11 * m, 101.0), histRow(40 * m, 130.0), liveRow(70 * m, 140.0)))
        assertEquals(1, dao.dropHistoryBesideLive(live))
        assertEquals(listOf(10 * m, 11 * m, 40 * m, 70 * m), dao.recent(live, 10).map { it.timestamp }.sorted())
    }
}
