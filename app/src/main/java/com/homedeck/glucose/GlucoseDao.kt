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

    /**
     * Removes LibreLinkUp history points (fetched long after their time) that sit beside a live reading.
     * The history value is smoothed and can differ from the live one by 0.5 mmol/L a second apart, which
     * drew a spike on the chart and bent the trend. Lone history points, filling gaps, stay.
     */
    @Query(
        """DELETE FROM glucose WHERE source = :source AND receivedAt - timestamp > $LIVE_DELAY_MILLIS AND EXISTS (
            SELECT 1 FROM glucose AS live WHERE live.source = glucose.source AND live.timestamp != glucose.timestamp
            AND abs(live.timestamp - glucose.timestamp) < $BESIDE_MILLIS AND live.receivedAt - live.timestamp <= $LIVE_DELAY_MILLIS)"""
    )
    suspend fun dropHistoryBesideLive(source: String): Int

    @Query("DELETE FROM glucose WHERE timestamp < :cutoffMillis")
    suspend fun pruneOlderThan(cutoffMillis: Long): Int

    @Query("DELETE FROM glucose WHERE source = :source")
    suspend fun deleteSource(source: String)

    @Query("DELETE FROM glucose")
    suspend fun deleteAll()

    companion object {
        /** A live reading arrives within about a minute; history points 15+ minutes late. */
        const val LIVE_DELAY_MILLIS = 120_000L
        /** History and live copies of one moment are about a second apart; live readings a minute. */
        const val BESIDE_MILLIS = 30_000L
    }
}
