package com.homedeck.glucose

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "glucose")
data class GlucoseEntity(
    @PrimaryKey val timestamp: Long,
    val mgdl: Double,
    val trend: String?, // Trend.name, null when the provider gave no arrow
)

internal fun GlucoseReading.toEntity() = GlucoseEntity(timestampMillis, mgdl, trend?.name)

internal fun GlucoseEntity.toReading() = GlucoseReading(
    timestampMillis = timestamp,
    mgdl = mgdl,
    trend = trend?.let { Trend.valueOf(it) },
)
