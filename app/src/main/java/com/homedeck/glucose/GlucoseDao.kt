package com.homedeck.glucose

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface GlucoseDao {
    @Upsert
    suspend fun upsert(readings: List<GlucoseEntity>)

    @Query("SELECT * FROM glucose ORDER BY timestamp DESC LIMIT 1")
    fun latest(): Flow<GlucoseEntity?>

    @Query("SELECT * FROM glucose WHERE timestamp BETWEEN :fromMillis AND :toMillis ORDER BY timestamp ASC")
    fun range(fromMillis: Long, toMillis: Long): Flow<List<GlucoseEntity>>

    @Query("DELETE FROM glucose WHERE timestamp < :cutoffMillis")
    suspend fun pruneOlderThan(cutoffMillis: Long): Int

    @Query("DELETE FROM glucose")
    suspend fun deleteAll()
}
