package com.homedeck.ui.glucose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.clip
import kotlin.math.abs
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homedeck.glucose.FreshnessState
import com.homedeck.glucose.GlucoseEntity
import com.homedeck.glucose.GlucoseReading
import com.homedeck.glucose.GlucoseRepository
import com.homedeck.glucose.GlucoseState
import com.homedeck.settings.GlucoseUnit
import com.homedeck.settings.Settings
import com.homedeck.ui.LocalPalette
import com.homedeck.ui.formatGlucose
import com.homedeck.ui.rememberNowMillis
import com.homedeck.ui.trendArrow
import com.homedeck.ui.unitLabel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge

private val WINDOW_HOURS = intArrayOf(1, 3, 6, 12, 24)
private const val DEFAULT_WINDOW_INDEX = 1 // 3 hours
private const val HOUR_MS = 3_600_000L
private const val HISTORY_REFRESH_MS = 30_000L

/**
 * Current reading plus a 1/3/6/12/24h chart. Stale, delayed or missing readings are labelled and
 * never shown as current. Long-press and drag the chart to inspect a point.
 */
@Composable
fun GlucosePanel(
    repo: GlucoseRepository,
    glucose: GlucoseState,
    settings: Settings,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val now by rememberNowMillis()
    var windowIndex by rememberSaveable { mutableIntStateOf(DEFAULT_WINDOW_INDEX) }
    val hours = WINDOW_HOURS[windowIndex]
    val history by remember(repo, hours) { chartHistory(repo, hours) }.collectAsState(emptyList())

    val units = settings.units
    val latest = glucose.latest
    val freshness = glucose.freshness(now, settings.staleMinutes.toLong())
    val current = latest?.takeIf { isCurrent(freshness) }
    val age = glucose.ageMinutes(now)
    val valueColor = when {
        current == null -> p.muted
        current.mgdl < settings.lowMgDl -> p.alarm
        current.mgdl > settings.highMgDl -> p.warn
        else -> p.ok
    }
    val statusColor = when (freshness) {
        FreshnessState.Live -> p.ok
        FreshnessState.Delayed, FreshnessState.Disconnected,
        FreshnessState.AuthRequired, FreshnessState.NotConfigured -> p.warn
        else -> p.muted
    }
    val message = when (freshness) {
        FreshnessState.Live -> null
        FreshnessState.Delayed -> "Latest reading is $age min old."
        FreshnessState.Stale -> "Last reading is $age min old. Not current."
        FreshnessState.Connecting -> "Connecting to LibreLinkUp."
        FreshnessState.Disconnected -> "Cannot reach LibreLinkUp. Last reading is $age min old."
        FreshnessState.AuthRequired -> "LibreLinkUp rejected the sign-in. Check the credentials in settings."
        FreshnessState.NotConfigured -> "LibreLinkUp is not set up. Add it in settings."
        FreshnessState.Error -> if (latest == null) "No glucose reading yet." else "Last reading is $age min old. Not current."
    }
    val delta = current?.let { formatDelta(glucose.deltaPerMinute(), units) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(p.background)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = freshnessLabel(freshness, latest != null),
                    color = statusColor,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                )
                if (glucose.demo) {
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "DEMO - SIMULATED",
                        color = p.background,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        modifier = Modifier.background(p.warn).padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            if (age != null) {
                Text("measured $age min ago", color = p.muted, fontSize = 18.sp)
            }
        }

        message?.let { Text(it, color = p.warn, fontWeight = FontWeight.Bold, fontSize = 18.sp) }
        glucose.error?.let { Text(it, color = p.warn, fontSize = 16.sp) }

        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = current?.let { formatGlucose(it.mgdl, units) } ?: "--",
                color = valueColor,
                fontWeight = FontWeight.Bold,
                fontSize = 96.sp,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.padding(bottom = 12.dp)) {
                Text(
                    text = current?.let { trendArrow(it.trend) } ?: "",
                    color = valueColor,
                    fontWeight = FontWeight.Bold,
                    fontSize = 56.sp,
                )
                Text(unitLabel(units), color = p.muted, fontSize = 20.sp)
                delta?.let { Text("$it per 5 min (calc)", color = p.muted, fontSize = 18.sp) }
            }
        }

        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            GlucoseChart(
                readings = history,
                fromMs = now - hours * HOUR_MS,
                toMs = now,
                lowMgdl = settings.lowMgDl,
                highMgdl = settings.highMgDl,
                units = units,
                latest = current,
                modifier = Modifier.fillMaxSize(),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            WINDOW_HOURS.forEachIndexed { i, h ->
                val selected = i == windowIndex
                Text(
                    text = "${h}h",
                    color = if (selected) p.background else p.text,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    modifier = Modifier
                        .heightIn(min = 36.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (selected) p.text else p.muted.copy(alpha = 0.2f))
                        .clickable { windowIndex = i }
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                )
            }
        }
    }
}

/** Initial query plus a refresh on each new reading and every [HISTORY_REFRESH_MS] (keeps the window moving). */
@OptIn(ExperimentalCoroutinesApi::class)
private fun chartHistory(repo: GlucoseRepository, hours: Int): Flow<List<GlucoseEntity>> {
    val ticks = flow {
        while (true) {
            emit(Unit)
            delay(HISTORY_REFRESH_MS)
        }
    }
    val newReadings = repo.state.map { it.latest?.timestampMillis }.distinctUntilChanged().map { Unit }
    return merge(ticks, newReadings).flatMapLatest {
        repo.history(System.currentTimeMillis() - hours * HOUR_MS, Long.MAX_VALUE)
    }
}

/** Everything the canvas draws, precomputed off the draw path and keyed on its inputs. */
private class ChartGeometry(
    val map: ChartMap,
    val ticks: List<Double>,
    val path: Path,
    val dots: List<Offset>,
    val gaps: List<Pair<Float, Float>>,
    val inWindow: List<GlucoseEntity>,
)

private fun buildGeometry(
    size: IntSize,
    padding: FloatArray, // left, top, right, bottom in px
    points: List<GlucoseEntity>,
    fromMs: Long,
    toMs: Long,
    lowMgdl: Int,
    highMgdl: Int,
    units: GlucoseUnit,
): ChartGeometry {
    val inWindow = points.filter { it.timestamp in fromMs..toMs }
    val scale = chartScale(inWindow.map { it.mgdl }, lowMgdl.toDouble(), highMgdl.toDouble(), units)
    val map = ChartMap(
        left = padding[0],
        top = padding[1],
        right = size.width - padding[2],
        bottom = size.height - padding[3],
        fromMs = fromMs,
        toMs = toMs,
        yMin = scale.yMin,
        yMax = scale.yMax,
    )
    val runs = splitAtGaps(inWindow)
    val path = Path()
    val gaps = mutableListOf<Pair<Float, Float>>()
    val dots = ArrayList<Offset>(inWindow.size)
    runs.forEachIndexed { i, run ->
        val offsets = runToOffsets(run, map)
        dots.addAll(offsets)
        path.moveTo(offsets[0].x, offsets[0].y)
        for (k in 1 until offsets.size) path.lineTo(offsets[k].x, offsets[k].y)
        if (i > 0) gaps.add(map.x(runs[i - 1].last().timestamp) to map.x(run.first().timestamp))
    }
    return ChartGeometry(map, chartTicks(scale), path, dots, gaps, inWindow)
}

@Composable
private fun GlucoseChart(
    readings: List<GlucoseEntity>,
    fromMs: Long,
    toMs: Long,
    lowMgdl: Int,
    highMgdl: Int,
    units: GlucoseUnit,
    latest: GlucoseReading?,
    modifier: Modifier,
) {
    val p = LocalPalette.current
    val measurer = rememberTextMeasurer()
    val axis = TextStyle(fontSize = 14.sp, color = p.muted)
    val timeFormat = remember { DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault()) }
    val sorted = remember(readings) { sortedUnique(readings) }
    val padPx = with(LocalDensity.current) { floatArrayOf(56.dp.toPx(), 22.dp.toPx(), 8.dp.toPx(), 26.dp.toPx()) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var inspectX by remember { mutableStateOf<Float?>(null) }
    val geometry = remember(sorted, fromMs, toMs, size, lowMgdl, highMgdl, units) {
        if (size.width <= 0 || size.height <= 0) null
        else buildGeometry(
            size = size,
            padding = padPx,
            points = sorted,
            fromMs = fromMs,
            toMs = toMs,
            lowMgdl = lowMgdl,
            highMgdl = highMgdl,
            units = units,
        )
    }
    val xLabels = remember(fromMs / 60_000L, toMs / 60_000L) {
        listOf(fromMs, (fromMs + toMs) / 2, toMs).map { timeFormat.format(Instant.ofEpochMilli(it)) }
    }

    Canvas(
        modifier
            .onSizeChanged { size = it }
            .pointerInput(Unit) {
                // Long press starts inspection; the drag is consumed so the pager does not swipe.
                detectDragGesturesAfterLongPress(
                    onDragStart = { inspectX = it.x },
                    onDrag = { change, _ ->
                        inspectX = change.position.x
                        change.consume()
                    },
                    onDragEnd = { inspectX = null },
                    onDragCancel = { inspectX = null },
                )
            },
    ) {
        val g = geometry ?: return@Canvas
        val map = g.map
        val lineColor = if (latest == null) p.muted else p.text
        val yLow = map.y(lowMgdl.toDouble())
        val yHigh = map.y(highMgdl.toDouble())

        if (g.inWindow.isEmpty()) {
            drawText(measurer, "No readings in this window", Offset(map.left, map.top + (map.bottom - map.top) / 2), axis)
        }

        // Target band, then the low and high boundaries.
        drawRect(
            color = p.ok.copy(alpha = 0.18f),
            topLeft = Offset(map.left, yHigh),
            size = Size(map.right - map.left, yLow - yHigh),
        )
        for (t in g.ticks) {
            val ty = map.y(t)
            drawLine(p.muted.copy(alpha = 0.2f), Offset(map.left, ty), Offset(map.right, ty), 1.dp.toPx())
        }
        val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
        val boundary = 2.dp.toPx()
        drawLine(p.warn, Offset(map.left, yLow), Offset(map.right, yLow), boundary, pathEffect = dash)
        drawLine(p.warn, Offset(map.left, yHigh), Offset(map.right, yHigh), boundary, pathEffect = dash)

        // Missing-data gaps: a muted dotted run along the bottom, no line across them.
        val gapDash = PathEffect.dashPathEffect(floatArrayOf(4f, 6f))
        val gapY = map.bottom - 2.dp.toPx()
        for ((x1, x2) in g.gaps) {
            drawLine(p.muted, Offset(x1, gapY), Offset(x2, gapY), 3.dp.toPx(), pathEffect = gapDash)
        }

        drawPath(g.path, lineColor, style = Stroke(width = 3.dp.toPx()))
        val dot = 2.5.dp.toPx()
        for (o in g.dots) drawCircle(lineColor, dot, o)

        // Now marker: the right edge of the window.
        drawLine(p.muted, Offset(map.right, map.top), Offset(map.right, map.bottom), 1.dp.toPx())

        if (latest != null && latest.timestampMillis in fromMs..toMs) {
            val markerColor = when {
                latest.mgdl < lowMgdl -> p.alarm
                latest.mgdl > highMgdl -> p.warn
                else -> p.ok
            }
            drawCircle(markerColor, 7.dp.toPx(), Offset(map.x(latest.timestampMillis), map.y(latest.mgdl)))
        }

        // Y axis in user units, skipping ticks that would sit on the low/high labels.
        val labelInset = 16.dp.toPx()
        for (t in g.ticks) {
            val ty = map.y(t)
            if (abs(ty - yLow) < labelInset || abs(ty - yHigh) < labelInset) continue
            drawText(measurer, formatGlucose(t, units), Offset(0f, ty - 9.dp.toPx()), axis)
        }
        val warnAxis = TextStyle(fontSize = 14.sp, color = p.warn, fontWeight = FontWeight.Bold)
        drawText(measurer, formatGlucose(highMgdl.toDouble(), units), Offset(0f, yHigh - 9.dp.toPx()), warnAxis)
        drawText(measurer, formatGlucose(lowMgdl.toDouble(), units), Offset(0f, yLow - 9.dp.toPx()), warnAxis)

        // Time axis: window start, middle, now.
        val labelY = map.bottom + 6.dp.toPx()
        drawText(measurer, xLabels[0], Offset(map.left, labelY), axis)
        drawText(
            measurer, xLabels[1], Offset(map.left + (map.right - map.left) / 2 - measurer.measure(xLabels[1], axis).size.width / 2f, labelY), axis,
        )
        drawText(measurer, xLabels[2], Offset(map.right - measurer.measure(xLabels[2], axis).size.width, labelY), axis)

        // Inspection: the nearest real reading, with its own time and value.
        inspectX?.let { px ->
            val r = nearestReading(g.inWindow, map.timeAt(px)) ?: return@let
            val rx = map.x(r.timestamp)
            val ry = map.y(r.mgdl)
            drawLine(p.text.copy(alpha = 0.6f), Offset(rx, map.top), Offset(rx, map.bottom), 1.dp.toPx())
            drawCircle(p.text, 6.dp.toPx(), Offset(rx, ry))
            val label = "${timeFormat.format(Instant.ofEpochMilli(r.timestamp))}  " +
                "${formatGlucose(r.mgdl, units)} ${unitLabel(units)}"
            val style = TextStyle(fontSize = 18.sp, color = p.text, fontWeight = FontWeight.Bold)
            val w = measurer.measure(label, style).size
            val lx = (rx - w.width / 2f).coerceIn(map.left, map.right - w.width)
            drawRect(p.background, Offset(lx - 4.dp.toPx(), map.top), Size(w.width + 8.dp.toPx(), w.height.toFloat()))
            drawText(measurer, label, Offset(lx, map.top), style)
        }
    }
}

