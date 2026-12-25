package com.homedeck.glucose.store

import com.homedeck.glucose.GlucoseDao
import com.homedeck.glucose.GlucoseEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

/** In-memory stand-in for the Room DAO, keyed like the real (timestamp, source) primary key. */
class FakeGlucoseDao : GlucoseDao {
    /** Every call fails, as with a full disk or a damaged database. */
    var broken = false
    val rows = mutableMapOf<Pair<Long, String>, GlucoseEntity>()

    override suspend fun upsert(readings: List<GlucoseEntity>) {
        if (broken) throw IllegalStateException("disk full")
        readings.forEach { rows[it.timestamp to it.source] = it }
    }

    override suspend fun recent(source: String, limit: Int, connectionId: String?): List<GlucoseEntity> =
        if (broken) throw IllegalStateException("disk full") else rows.values.filter { it.source == source && (connectionId == null || it.connectionId == connectionId) }.sortedByDescending { it.timestamp }.take(limit)

    override fun range(fromMillis: Long, toMillis: Long, source: String): Flow<List<GlucoseEntity>> =
        if (broken) flow { throw IllegalStateException("disk full") }
        else flowOf(rows.values.filter { it.source == source && it.timestamp in fromMillis..toMillis }.sortedBy { it.timestamp })

    override suspend fun pruneOlderThan(cutoffMillis: Long): Int {
        if (broken) throw IllegalStateException("disk full")
        val old = rows.filterValues { it.timestamp < cutoffMillis }.keys
        old.forEach { rows.remove(it) }
        return old.size
    }

    override suspend fun deleteSource(source: String) {
        rows.entries.removeAll { it.value.source == source }
    }

    override suspend fun deleteAll() = if (broken) throw IllegalStateException("disk full") else rows.clear()
}
