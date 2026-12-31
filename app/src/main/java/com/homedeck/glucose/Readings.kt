package com.homedeck.glucose

import kotlin.math.abs
import kotlin.math.roundToInt

private const val LIVE_DELAY_MS = 2 * 60_000L
private const val BESIDE_MS = 30_000L

/** Sorts by time and drops duplicate timestamps (first one wins). Handles out-of-order input. */
fun sortedUnique(readings: List<GlucoseEntity>): List<GlucoseEntity> =
    readings.sortedBy { it.timestamp }.distinctBy { it.timestamp }

/**
 * LibreLinkUp sends each moment twice: a live reading within about a minute, unsmoothed, and a smoothed history point
 * 15 or more minutes later. The two can differ by over 0.5 mmol/L, so a line or slope through both zigzags.
 */
internal fun isLive(r: GlucoseEntity): Boolean = r.receivedAt == null || r.receivedAt - r.timestamp <= LIVE_DELAY_MS

/** Live readings, plus history only where no live reading covers it: for the rate, which must not lag. */
internal fun liveReadings(points: List<GlucoseEntity>): List<GlucoseEntity> {
    val live = points.filter(::isLive)
    return points.filter { p -> isLive(p) || live.none { abs(it.timestamp - p.timestamp) < BESIDE_MS } }
}

/**
 * Rate of change in mg/dL per minute: the least-squares slope through the last 15 minutes of readings,
 * ending at [mgdl] at [at]. Live readings jitter by a mmol/L or more minute to minute, so a slope between
 * two of them flips the arrow to a false double arrow; fitting the whole window is how a smoothed trend
 * reads. Null with fewer than five readings or under five minutes of history.
 */
fun ratePerMinute(points: List<GlucoseEntity>, at: Long, mgdl: Double): Double? {
    val window = liveReadings(points.filter { it.timestamp in at - 15 * 60_000L until at })
        .map { it.timestamp to it.mgdl } + (at to mgdl)
    if (window.size < 5 || window.minOf { it.first } > at - 5 * 60_000L) return null
    val meanT = window.sumOf { (t, _) -> (t - at) / 60_000.0 } / window.size
    val meanG = window.sumOf { it.second } / window.size
    val cov = window.sumOf { (t, g) -> ((t - at) / 60_000.0 - meanT) * (g - meanG) }
    val varT = window.sumOf { (t, _) -> ((t - at) / 60_000.0 - meanT).let { it * it } }
    return cov / varT
}

/** True when the reading may be shown as current (not stale, not delayed past the threshold). */
fun isCurrent(state: FreshnessState): Boolean =
    state == FreshnessState.Live || state == FreshnessState.Delayed

/** Where the reading sits against the configured alarm thresholds. */
enum class GlucoseBand { Low, High, InRange }

fun bandOf(mgdl: Double, lowMgdl: Int, highMgdl: Int): GlucoseBand = when {
    mgdl.roundToInt() <= lowMgdl -> GlucoseBand.Low
    mgdl.roundToInt() >= highMgdl -> GlucoseBand.High
    else -> GlucoseBand.InRange
}
