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
import kotlin.math.sqrt

/** Pure helpers for the glucose panel. No Compose state, so they are unit tested on the JVM. */

/** Readings this far apart are a data gap: the chart breaks rather than bridging them. */
const val CHART_GAP_MS = 20 * 60_000L

private const val MIN_MS = 60_000L
private const val LIVE_DELAY_MS = 2 * MIN_MS
private const val BESIDE_MS = 30_000L
private const val SMOOTH_MS = 5 * MIN_MS
private const val PAD_FRACTION = 0.12

/** Sorts by time and drops duplicate timestamps (first one wins). Handles out-of-order input. */
fun sortedUnique(readings: List<GlucoseEntity>): List<GlucoseEntity> =
    readings.sortedBy { it.timestamp }.distinctBy { it.timestamp }

/**
 * LibreLinkUp sends each moment twice: a live reading within about a minute, unsmoothed, and a smoothed history point
 * 15 or more minutes later. The two can differ by over 0.5 mmol/L, so a line or slope through both zigzags.
 */
private fun isLive(r: GlucoseEntity): Boolean = r.receivedAt == null || r.receivedAt - r.timestamp <= LIVE_DELAY_MS

/** Live readings, plus history only where no live reading covers it: for the rate, which must not lag. */
internal fun liveReadings(points: List<GlucoseEntity>): List<GlucoseEntity> {
    val live = points.filter(::isLive)
    return points.filter { p -> isLive(p) || live.none { abs(it.timestamp - p.timestamp) < BESIDE_MS } }
}

/**
 * What the chart draws, like the Libre app: smoothed history wherever there is any, then the live readings since,
 * averaged over a few minutes. The newest reading keeps its exact value, so the line ends on the number shown.
 * Display only: alarms, the value and the arrow use live readings.
 */
fun chartReadings(points: List<GlucoseEntity>): List<GlucoseEntity> {
    val sorted = sortedUnique(points)
    val (live, history) = sorted.partition(::isLive)
    if (live.isEmpty()) return history
    val covered = { t: Long ->
        val next = history.firstOrNull { it.timestamp >= t }
        val before = history.lastOrNull { it.timestamp <= t }
        next != null && (before == null && next.timestamp - t <= CHART_GAP_MS || before != null && next.timestamp - before.timestamp <= CHART_GAP_MS)
    }
    val newest = live.last().timestamp
    val oldest = live.first().timestamp
    val smoothed = live.filterNot { covered(it.timestamp) }.map { r ->
        // Symmetric, so a slope is not shifted in time; it narrows to nothing at either end.
        val reach = minOf(SMOOTH_MS, newest - r.timestamp, maxOf(r.timestamp - oldest, MIN_MS))
        var sum = 0.0
        var weights = 0.0
        for (n in live) {
            val w = 1.0 - abs(n.timestamp - r.timestamp) / (reach + MIN_MS).toDouble()
            if (w > 0) { sum += w * n.mgdl; weights += w }
        }
        if (r.timestamp == newest) r else r.copy(mgdl = sum / weights)
    }
    return sortedUnique(history + smoothed)
}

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

/** Where the reading sits against the configured alarm thresholds. */
enum class GlucoseBand { Low, High, InRange }

fun bandOf(mgdl: Double, lowMgdl: Int, highMgdl: Int): GlucoseBand = when {
    mgdl.roundToInt() <= lowMgdl -> GlucoseBand.Low
    mgdl.roundToInt() >= highMgdl -> GlucoseBand.High
    else -> GlucoseBand.InRange
}

/** Value axis: padded bounds that always include the target band and every value, and a tick step. */
data class ChartScale(val yMin: Double, val yMax: Double, val step: Double)

/** How many multiples of [step] lie within [lo]..[hi]. */
fun tickCount(lo: Double, hi: Double, step: Double): Int =
    (floor(hi / step) - ceil(lo / step) + 1).toInt().coerceAtLeast(0)

/** Round step (in the user's unit) giving three to five ticks over [lo]..[hi]; falls back to the nearest that fits. */
fun tickStepMgdl(lo: Double, hi: Double, units: GlucoseUnit): Double {
    val candidates = if (units == GlucoseUnit.MG_DL) listOf(50.0, 100.0, 200.0)
    else listOf(1.0, 2.0, 3.0, 4.0, 5.0, 10.0).map { it * MGDL_PER_MMOL }
    return candidates.firstOrNull { tickCount(lo, hi, it) in 3..5 }
        ?: candidates.firstOrNull { tickCount(lo, hi, it) <= 6 }
        ?: candidates.last()
}

/**
 * Fits the axis to the data and the target band plus padding. Bounds are not rounded to the
 * tick step, so the chart never starts at zero and the top and bottom values sit near the edges.
 */
fun chartScale(values: List<Double>, lowMgdl: Double, highMgdl: Double, units: GlucoseUnit): ChartScale {
    // Fit the data so the curve uses the chart's height; colour (not a band) shows the range.
    // A minimum span stops a flat night from turning sensor noise into dramatic waves.
    val dataLo = values.minOrNull() ?: lowMgdl
    val dataHi = values.maxOrNull() ?: highMgdl
    val mid = (dataLo + dataHi) / 2
    val half = maxOf(dataHi - dataLo, MIN_SPAN_MGDL) / 2 * (1 + PAD_FRACTION * 2)
    val rawMin = maxOf(mid - half, AXIS_FLOOR_MGDL)
    val rawMax = maxOf(mid + half, rawMin + MIN_SPAN_MGDL)
    val step = tickStepMgdl(rawMin, rawMax, units)
    return ChartScale(rawMin, rawMax, step)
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
    mgdl.roundToInt() <= urgentLowMgdl -> "Urgent low"
    else -> when (bandOf(mgdl, lowMgdl, highMgdl)) {
        GlucoseBand.Low -> "Low"
        GlucoseBand.High -> "High"
        GlucoseBand.InRange -> "In range"
    }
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

/** True when the reading may be shown as current (not stale, not delayed past the threshold). */
fun isCurrent(state: FreshnessState): Boolean =
    state == FreshnessState.Live || state == FreshnessState.Delayed

private const val AXIS_FLOOR_MGDL = 36.0
private const val MIN_SPAN_MGDL = 126.0 // 7 mmol/L: normal daily swings read as calm, not dramatic

/** Share of readings below, inside and above the consensus target range (AGP: 70–180 mg/dL). */
data class TimeInRange(val below: Float, val inRange: Float, val above: Float)

/** Weighted by time, not count: history points are 15 minutes apart and live ones a minute. [points] sorted by time. */
fun timeInRange(points: List<GlucoseEntity>, lowMgdl: Double, highMgdl: Double): TimeInRange? {
    if (points.isEmpty()) return null
    val weights = points.indices.map { i ->
        val before = if (i > 0) minOf(points[i].timestamp - points[i - 1].timestamp, CHART_GAP_MS) else 0L
        val after = if (i < points.lastIndex) minOf(points[i + 1].timestamp - points[i].timestamp, CHART_GAP_MS) else 0L
        (before + after).coerceAtLeast(1L).toDouble()
    }
    val total = weights.sum()
    val below = points.indices.sumOf { if (points[it].mgdl < lowMgdl) weights[it] else 0.0 } / total
    val above = points.indices.sumOf { if (points[it].mgdl > highMgdl) weights[it] else 0.0 } / total
    return TimeInRange(below.toFloat(), (1 - below - above).toFloat(), above.toFloat())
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
