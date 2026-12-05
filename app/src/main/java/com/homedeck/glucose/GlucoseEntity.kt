package com.homedeck.glucose

import androidx.room.Entity

/**
 * One row per (timestamp, source). The composite key lets demo and real readings share a
 * timestamp without overwriting each other. Schema changes need a migration in HomeDeckDatabase.
 */
@Entity(tableName = "glucose", primaryKeys = ["timestamp", "source"])
data class GlucoseEntity(
    val timestamp: Long,
    val mgdl: Double,
    val trend: String?, // Trend.name, null when the provider gave no arrow
    val source: String = ReadingSource.LIBRE_LINK_UP.name, // ReadingSource.name
    val connectionId: String? = null,
    val receivedAt: Long? = null,
)

internal fun GlucoseReading.toEntity() = GlucoseEntity(
    timestamp = timestampMillis,
    mgdl = mgdl,
    trend = trend?.name,
    source = source.name,
    connectionId = connectionId,
    receivedAt = receivedAt,
)

internal fun GlucoseEntity.toReading() = GlucoseReading(
    timestampMillis = timestamp,
    mgdl = mgdl,
    trend = trend?.let { Trend.valueOf(it) },
    connectionId = connectionId,
    receivedAt = receivedAt,
    source = ReadingSource.valueOf(source),
)
