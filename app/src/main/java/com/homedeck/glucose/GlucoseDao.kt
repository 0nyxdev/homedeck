package com.homedeck.glucose

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface GlucoseDao {
    /** Same (timestamp, source) replaces the row, so re-polling the graph is idempotent. */
    @Upsert
    suspend fun upsert(readings: List<GlucoseEntity>)

    @Query("SELECT * FROM glucose WHERE source = :source AND (:connectionId IS NULL OR connectionId = :connectionId) ORDER BY timestamp DESC LIMIT :limit")
    suspend fun recent(source: String, limit: Int, connectionId: String? = null): List<GlucoseEntity>

    @Query("SELECT * FROM glucose WHERE source = :source AND timestamp BETWEEN :fromMillis AND :toMillis ORDER BY timestamp ASC")
    fun range(fromMillis: Long, toMillis: Long, source: String): Flow<List<GlucoseEntity>>

    @Query("DELETE FROM glucose WHERE timestamp < :cutoffMillis")
    suspend fun pruneOlderThan(cutoffMillis: Long): Int

    @Query("DELETE FROM glucose WHERE source = :source")
    suspend fun deleteSource(source: String)

    @Query("DELETE FROM glucose")
    suspend fun deleteAll()
}
