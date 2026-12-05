package com.homedeck.ui.glucose

import com.homedeck.alarm.MGDL_PER_MMOL
import com.homedeck.glucose.FreshnessState
import com.homedeck.glucose.GlucoseEntity
import com.homedeck.settings.GlucoseUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import androidx.compose.ui.geometry.Offset

/** Pure helpers for the glucose panel. No Compose state, so they are unit tested on the JVM. */

/** Readings this far apart are a data gap: the chart breaks rather than bridging them. */
const val CHART_GAP_MS = 20 * 60_000L

/** Sorts by time and drops duplicate timestamps (first one wins). Handles out-of-order input. */
fun sortedUnique(readings: List<GlucoseEntity>): List<GlucoseEntity> =
    readings.sortedBy { it.timestamp }.distinctBy { it.timestamp }

/** Splits time-sorted, unique readings into runs with no gap longer than [gapMs]. */
fun splitAtGaps(points: List<GlucoseEntity>, gapMs: Long = CHART_GAP_MS): List<List<GlucoseEntity>> {
    val runs = mutableListOf<MutableList<GlucoseEntity>>()
    var prev: GlucoseEntity? = null
    for (p in points) {
        if (prev == null || p.timestamp - prev.timestamp > gapMs) runs.add(mutableListOf(p))
        else runs.last().add(p)
        prev = p
    }
    return runs
}

/** Nearest reading by time in a time-sorted list, or null when empty. */
fun nearestReading(sorted: List<GlucoseEntity>, timeMs: Long): GlucoseEntity? {
    if (sorted.isEmpty()) return null
    var lo = 0
    var hi = sorted.size - 1
    while (lo < hi) {
        val mid = (lo + hi) / 2
        if (sorted[mid].timestamp < timeMs) lo = mid + 1 else hi = mid
    }
    val candidate = sorted[lo]
    val before = sorted.getOrNull(lo - 1)
    return if (before != null && abs(before.timestamp - timeMs) <= abs(candidate.timestamp - timeMs)) before else candidate
}

/** Value axis in mg/dL with a step that is a round number in the user's unit. */
data class ChartScale(val yMin: Double, val yMax: Double, val step: Double)

/** Smallest round step (in the user's unit) that gives at most five ticks over [spanMgdl]. */
fun tickStepMgdl(spanMgdl: Double, units: GlucoseUnit): Double {
    val candidates = if (units == GlucoseUnit.MG_DL) listOf(25.0, 50.0, 100.0)
    else listOf(1.0, 2.0, 5.0).map { it * MGDL_PER_MMOL }
    return candidates.firstOrNull { spanMgdl / it <= 5.0 } ?: candidates.last()
}

/**
 * Auto-scales to fit the target band and every value in the window, with padding,
 * rounded outward to whole tick steps.
 */
fun chartScale(values: List<Double>, lowMgdl: Double, highMgdl: Double, units: GlucoseUnit): ChartScale {
    val lo = minOf(lowMgdl, values.minOrNull() ?: lowMgdl)
    val hi = maxOf(highMgdl, values.maxOrNull() ?: highMgdl)
    val pad = maxOf(10.0, (hi - lo) * 0.1)
    val paddedLo = lo - pad
    val paddedHi = hi + pad
    val step = tickStepMgdl(paddedHi - paddedLo, units)
    val yMin = floor(paddedLo / step) * step
    val yMax = ceil(paddedHi / step) * step
    return ChartScale(yMin, yMax, step)
}

/** Tick values (mg/dL) that lie on multiples of the scale step within its range. */
fun chartTicks(scale: ChartScale): List<Double> {
    val first = ceil(scale.yMin / scale.step).toInt()
    val last = floor(scale.yMax / scale.step).toInt()
    return (first..last).map { it * scale.step }
}

/** Maps time and mg/dL onto pixels inside the plot rectangle. */
class ChartMap(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val fromMs: Long,
    val toMs: Long,
    val yMin: Double,
    val yMax: Double,
) {
    private val plotW get() = right - left
    private val plotH get() = bottom - top

    fun x(timeMs: Long): Float =
        left + ((timeMs - fromMs).toDouble() / (toMs - fromMs)).toFloat() * plotW

    fun y(mgdl: Double): Float =
        top + plotH * (1f - ((mgdl - yMin) / (yMax - yMin)).toFloat())

    /** Time at a pixel x, clamped to the window. */
    fun timeAt(px: Float): Long {
        val frac = ((px - left) / plotW).coerceIn(0f, 1f)
        return fromMs + (frac * (toMs - fromMs)).toLong()
    }
}

/** Calculated change over five minutes in the user's unit, signed. Null when unknown. */
fun formatDelta(perMinuteMgdl: Double?, units: GlucoseUnit): String? {
    if (perMinuteMgdl == null || !perMinuteMgdl.isFinite()) return null
    val per5 = perMinuteMgdl * 5
    val shown = if (units == GlucoseUnit.MG_DL) per5.roundToInt().toDouble()
    else (per5 / MGDL_PER_MMOL * 10).roundToInt() / 10.0
    val sign = when {
        shown > 0 -> "+"
        shown < 0 -> "-"
        else -> ""
    }
    val magnitude = abs(shown)
    val text = if (units == GlucoseUnit.MG_DL) magnitude.roundToInt().toString()
    else String.format(Locale.UK, "%.1f", magnitude)
    return sign + text
}

/** Short status word shown beside LIVE / DELAYED / STALE / NO DATA. Each state reads differently. */
fun freshnessLabel(state: FreshnessState, hasReading: Boolean): String = when (state) {
    FreshnessState.Live -> "LIVE"
    FreshnessState.Delayed -> "DELAYED"
    FreshnessState.Stale -> "STALE"
    FreshnessState.Connecting -> "CONNECTING"
    FreshnessState.Disconnected -> "OFFLINE"
    FreshnessState.AuthRequired -> "SIGN-IN NEEDED"
    FreshnessState.NotConfigured -> "NOT SET UP"
    FreshnessState.Error -> if (hasReading) "STALE" else "NO DATA"
}

/** True when the reading may be shown as current (not stale, not delayed past the threshold). */
fun isCurrent(state: FreshnessState): Boolean =
    state == FreshnessState.Live || state == FreshnessState.Delayed

/** Offsets for a run of readings, in pixels. */
fun runToOffsets(run: List<GlucoseEntity>, map: ChartMap): List<Offset> =
    run.map { Offset(map.x(it.timestamp), map.y(it.mgdl)) }
