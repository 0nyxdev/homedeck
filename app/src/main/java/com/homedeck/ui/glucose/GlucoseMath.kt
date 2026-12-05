package com.homedeck.ui.glucose

import com.homedeck.alarm.MGDL_PER_MMOL
import com.homedeck.glucose.FreshnessState
import com.homedeck.glucose.GlucoseEntity
import com.homedeck.settings.GlucoseUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Pure helpers for the glucose panel. No Compose state, so they are unit tested on the JVM. */

/** Readings this far apart are a data gap: the chart breaks rather than bridging them. */
const val CHART_GAP_MS = 20 * 60_000L

private const val MIN_MS = 60_000L
private const val MIN_PAD_MGDL = 12.0
private const val PAD_FRACTION = 0.12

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

/** Where a value sits against the target range. Declared most urgent first, so [worstBand] is `minOf`. */
enum class GlucoseBand { Low, High, InRange }

fun bandOf(mgdl: Double, lowMgdl: Int, highMgdl: Int): GlucoseBand = when {
    mgdl < lowMgdl -> GlucoseBand.Low
    mgdl > highMgdl -> GlucoseBand.High
    else -> GlucoseBand.InRange
}

/** The more urgent of two bands (Low beats High beats InRange). */
fun worstBand(a: GlucoseBand, b: GlucoseBand): GlucoseBand = minOf(a, b)

/** Value axis: padded bounds that always include the target band and every value, and a tick step. */
data class ChartScale(val yMin: Double, val yMax: Double, val step: Double)

/** How many multiples of [step] lie within [lo]..[hi]. */
fun tickCount(lo: Double, hi: Double, step: Double): Int =
    (floor(hi / step) - ceil(lo / step) + 1).toInt().coerceAtLeast(0)

/** Round step (in the user's unit) giving three to five ticks over [lo]..[hi]; falls back to the nearest that fits. */
fun tickStepMgdl(lo: Double, hi: Double, units: GlucoseUnit): Double {
    val candidates = if (units == GlucoseUnit.MG_DL) listOf(50.0, 100.0, 200.0)
    else listOf(1.0, 2.0, 3.0, 4.0, 5.0, 10.0).map { it * MGDL_PER_MMOL }
    return candidates.firstOrNull { tickCount(lo, hi, it) in 4..8 }
        ?: candidates.firstOrNull { tickCount(lo, hi, it) <= 8 }
        ?: candidates.last()
}

/**
 * Fits the axis to the data and the target band plus padding. Bounds are not rounded to the
 * tick step, so the chart never starts at zero and the top and bottom values sit near the edges.
 */
fun chartScale(values: List<Double>, lowMgdl: Double, highMgdl: Double, units: GlucoseUnit): ChartScale {
    val lo = minOf(lowMgdl, values.minOrNull() ?: lowMgdl)
    val hi = maxOf(highMgdl, values.maxOrNull() ?: highMgdl)
    // Fixed, calm axis like a CGM app: floor near 2 mmol/L (40 mg/dL), headroom above the high
    // threshold so the target band reads as a band, not the whole chart. Bounds snap to the step.
    val rawMin = minOf(lo, AXIS_FLOOR_MGDL)
    val rawMax = maxOf(hi, highMgdl + AXIS_HEADROOM_MGDL)
    val step = tickStepMgdl(rawMin, rawMax, units)
    val snappedMin = floor(rawMin / step) * step
    return ChartScale(if (snappedMin > 0) snappedMin else rawMin, ceil(rawMax / step) * step, step)
}

/** Tick values (mg/dL) on multiples of the step inside the scale range. */
fun chartTicks(scale: ChartScale): List<Double> {
    val first = ceil(scale.yMin / scale.step).toInt()
    val last = floor(scale.yMax / scale.step).toInt()
    return (first..last).map { it * scale.step }
}

/** Minutes before now for the x-axis labels, oldest first, ending at 0 ("Now"). */
fun relativeTickMinutes(windowHours: Int): List<Long> {
    val stepMinutes = when (windowHours) {
        1 -> 20L
        3 -> 60L
        6 -> 120L
        12 -> 180L
        else -> 360L
    }
    return (windowHours * 60L downTo 0L step stepMinutes).toList()
}

/** "60m ago" on the 1h window, "3h ago" otherwise, and "Now" for the live end. */
fun relativeTimeLabel(minutesAgo: Long, windowHours: Int): String = when {
    minutesAgo == 0L -> "Now"
    windowHours == 1 -> "${minutesAgo}m ago"
    else -> "${minutesAgo / 60}h ago"
}

/** Y-axis tick label: whole mg/dL, or whole mmol/L (ticks are whole mmol/L multiples). */
fun axisLabel(mgdl: Double, units: GlucoseUnit): String =
    if (units == GlucoseUnit.MG_DL) mgdl.roundToInt().toString()
    else (mgdl / MGDL_PER_MMOL).roundToInt().toString()

/** Short word under the value. No current reading reads as "Stale" (history exists) or "No reading". */
fun statusWord(mgdl: Double?, hasReading: Boolean, lowMgdl: Int, highMgdl: Int, urgentLowMgdl: Int): String = when {
    mgdl == null -> if (hasReading) "Stale" else "No reading"
    mgdl <= urgentLowMgdl -> "Urgent low"
    mgdl < lowMgdl -> "Low"
    mgdl > highMgdl -> "High"
    else -> "In range"
}

/**
 * Fritsch-Carlson monotone tangents for points with increasing x. Joining cubic segments with these
 * tangents gives a smooth curve that never overshoots its neighbouring points.
 */
fun monotoneTangents(xs: FloatArray, ys: FloatArray): FloatArray {
    val n = xs.size
    val m = FloatArray(n)
    if (n < 2) return m
    // A zero-width step (two readings in one pixel) gets a flat slope rather than infinity.
    val d = FloatArray(n - 1) { i ->
        val dx = xs[i + 1] - xs[i]
        if (dx <= 0f) 0f else (ys[i + 1] - ys[i]) / dx
    }
    m[0] = d[0]
    m[n - 1] = d[n - 2]
    for (i in 1 until n - 1) m[i] = if (d[i - 1] * d[i] <= 0f) 0f else (d[i - 1] + d[i]) / 2f
    for (k in 0 until n - 1) {
        if (d[k] == 0f) {
            m[k] = 0f
            m[k + 1] = 0f
            continue
        }
        val a = m[k] / d[k]
        val b = m[k + 1] / d[k]
        val s = a * a + b * b
        if (s > 9f) {
            val t = 3f / sqrt(s)
            m[k] = t * a * d[k]
            m[k + 1] = t * b * d[k]
        }
    }
    return m
}

/** Consecutive equal items as (item, index range). Empty input gives an empty list. */
fun <T> groupRuns(items: List<T>): List<Pair<T, IntRange>> {
    val out = mutableListOf<Pair<T, IntRange>>()
    var start = 0
    for (i in 1..items.size) {
        if (i == items.size || items[i] != items[start]) {
            out.add(items[start] to (start until i))
            start = i
        }
    }
    return out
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
        shown < 0 -> "−" // true minus sign, not a hyphen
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

private const val AXIS_FLOOR_MGDL = 36.0
private const val AXIS_HEADROOM_MGDL = 18.0

/** Share of readings below, inside and above the consensus target range (AGP: 70–180 mg/dL). */
data class TimeInRange(val below: Float, val inRange: Float, val above: Float)

fun timeInRange(mgdl: List<Double>, lowMgdl: Double = 70.0, highMgdl: Double = 180.0): TimeInRange? {
    if (mgdl.isEmpty()) return null
    val n = mgdl.size.toFloat()
    val below = mgdl.count { it < lowMgdl } / n
    val above = mgdl.count { it > highMgdl } / n
    return TimeInRange(below, 1f - below - above, above)
}

/**
 * Averages consecutive readings into at most [maxPoints] buckets (time and value), so dense
 * windows (12h/24h: hundreds of whole-mg/dL points in a few hundred pixels) don't draw as
 * stair-steps. Short runs are returned unchanged.
 */
fun downsample(run: List<GlucoseEntity>, maxPoints: Int): List<GlucoseEntity> {
    if (maxPoints < 2 || run.size <= maxPoints) return run
    val per = ceil(run.size / maxPoints.toDouble()).toInt()
    return run.chunked(per).map { c -> c.last().copy(timestamp = c.sumOf { it.timestamp } / c.size, mgdl = c.sumOf { it.mgdl } / c.size) }
}
