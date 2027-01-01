package com.homedeck.home

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import java.time.OffsetDateTime

/** A sensor's number from [at] on, until the next one. */
internal data class Reading(val at: Long, val value: Float)

/** How far back a tile's graph goes, in this many points: few enough that a load that jitters is still a calm line. */
internal const val GRAPH_MS = 3_600_000L
private const val POINTS = 20

/** A graph never shows less than this share of its highest value from top to bottom, so noise doesn't look like a mountain. */
private const val LEAST_SPAN = 0.4f

/** The readings in a /api/history/period answer for one sensor. Times it was unavailable are left out. */
internal fun readings(body: String): List<Reading> = (Json.parseToJsonElement(body).jsonArray.firstOrNull()?.jsonArray).orEmpty().mapNotNull {
    val json = it as? JsonObject ?: return@mapNotNull null
    fun text(key: String) = (json[key] as? JsonPrimitive)?.contentOrNull
    val value = text("state")?.toFloatOrNull()?.takeIf(Float::isFinite) ?: return@mapNotNull null
    val at = runCatching { OffsetDateTime.parse(text("last_changed")).toInstant().toEpochMilli() }.getOrNull() ?: return@mapNotNull null
    Reading(at, value)
}.sortedBy { it.at }

/**
 * The hour before [now] as evenly spaced heights, 0 to 1, each the average of its few minutes. Those without a
 * reading keep the last one. Null before the first reading; empty when there is too little to draw.
 */
internal fun graph(readings: List<Reading>, now: Long): List<Float?> {
    val from = now - GRAPH_MS
    val slots = readings.groupBy { ((it.at - from) * POINTS / GRAPH_MS).toInt().coerceIn(0, POINTS - 1) }
    var last: Float? = null
    val values = List(POINTS) { n -> slots[n]?.let { m -> m.map { it.value }.average().toFloat() }?.also { last = it } ?: last }
    val known = values.filterNotNull()
    if (known.size < 2) return emptyList()
    val low = known.min()
    val high = known.max()
    val span = maxOf(high - low, maxOf(high, -low) * LEAST_SPAN).takeIf { it > 0 } ?: 1f
    val bottom = (low + high - span) / 2
    return values.map { v -> v?.let { ((it - bottom) / span).coerceIn(0f, 1f) } }
}
