package com.homedeck.ui.glucose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import com.homedeck.glucose.GlucoseEntity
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge

private val WINDOW_HOURS = intArrayOf(1, 3, 6, 12, 24)
private const val DEFAULT_WINDOW_INDEX = 1 // 3 hours
private const val HOUR_MS = 3_600_000L
/** Readings further apart than this are a data gap: the line breaks rather than bridging it. */
private const val GAP_MS = 20 * 60_000L
private const val HISTORY_REFRESH_MS = 30_000L

/**
 * Current reading plus a 1/3/6/12/24h chart. Stale or missing readings are greyed and bannered,
 * never shown as current. Tap the chart to cycle the window.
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
    val stale = latest == null || glucose.isStale(now, settings.staleMinutes.toLong())
    val age = glucose.ageMinutes(now)
    val valueColor = when {
        latest == null || stale -> p.muted
        latest.mgdl < settings.lowMgDl -> p.alarm
        latest.mgdl > settings.highMgDl -> p.warn
        else -> p.ok
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(p.background)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = when {
                    latest == null -> "NO DATA"
                    stale -> "STALE"
                    else -> "LIVE"
                },
                color = if (stale) p.warn else p.ok,
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
            )
            if (age != null) {
                Text("measured $age min ago", color = p.muted, fontSize = 18.sp)
            }
        }

        if (latest == null || stale) {
            Text(
                text = when {
                    latest == null -> "No glucose reading yet"
                    else -> "Last reading is $age min old. Not current."
                },
                color = p.warn,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
            )
        }
        glucose.error?.let { Text(it, color = p.warn, fontSize = 16.sp) }

        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = latest?.let { formatGlucose(it.mgdl, units) } ?: "--",
                color = valueColor,
                fontWeight = FontWeight.Bold,
                fontSize = 96.sp,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.padding(bottom = 12.dp)) {
                Text(
                    text = if (stale) "" else trendArrow(latest?.trend),
                    color = valueColor,
                    fontWeight = FontWeight.Bold,
                    fontSize = 56.sp,
                )
                Text(unitLabel(units), color = p.muted, fontSize = 20.sp)
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clickable { windowIndex = (windowIndex + 1) % WINDOW_HOURS.size },
        ) {
            val nowMs = now
            GlucoseChart(
                readings = history,
                fromMs = nowMs - hours * HOUR_MS,
                toMs = nowMs,
                lowMgdl = settings.lowMgDl,
                highMgdl = settings.highMgDl,
                units = units,
                stale = stale,
                latest = latest,
                modifier = Modifier.fillMaxSize(),
            )
            Text(
                text = "${hours}h  tap to change",
                color = p.muted,
                fontSize = 14.sp,
                modifier = Modifier.align(Alignment.TopEnd),
            )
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

@Composable
private fun GlucoseChart(
    readings: List<GlucoseEntity>,
    fromMs: Long,
    toMs: Long,
    lowMgdl: Int,
    highMgdl: Int,
    units: GlucoseUnit,
    stale: Boolean,
    latest: com.homedeck.glucose.GlucoseReading?,
    modifier: Modifier,
) {
    val p = LocalPalette.current
    val measurer = rememberTextMeasurer()
    val axis = TextStyle(fontSize = 14.sp, color = p.muted)
    val timeFormat = remember { DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault()) }
    val xLabels = remember(fromMs / 60_000L, toMs / 60_000L) {
        listOf(fromMs, (fromMs + toMs) / 2, toMs).map { timeFormat.format(Instant.ofEpochMilli(it)) }
    }
    val inWindow = remember(readings, fromMs, toMs) { readings.filter { it.timestamp in fromMs..toMs } }

    Canvas(modifier) {
        val left = 56.dp.toPx()
        val right = size.width - 8.dp.toPx()
        val top = 22.dp.toPx()
        val bottom = size.height - 26.dp.toPx()
        val plotW = right - left
        val plotH = bottom - top

        if (inWindow.isEmpty()) {
            drawText(measurer, "No readings in this window", Offset(left, top + plotH / 2), axis)
            return@Canvas
        }

        // Axis spans the target band plus margin, widened for out-of-range readings.
        val values = inWindow.map { it.mgdl }
        val yMin = minOf(lowMgdl - 20.0, values.min())
        val yMax = maxOf(highMgdl + 40.0, values.max())
        fun x(t: Long) = left + ((t - fromMs).toFloat() / (toMs - fromMs)) * plotW
        fun y(v: Double) = top + plotH * (1f - ((v - yMin) / (yMax - yMin)).toFloat())

        val yLow = y(lowMgdl.toDouble())
        val yHigh = y(highMgdl.toDouble())
        drawRect(
            color = p.ok.copy(alpha = 0.18f),
            topLeft = Offset(left, yHigh),
            size = Size(plotW, yLow - yHigh),
        )
        val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
        val boundary = 2.dp.toPx()
        drawLine(p.warn, Offset(left, yLow), Offset(right, yLow), boundary, pathEffect = dash)
        drawLine(p.warn, Offset(left, yHigh), Offset(right, yHigh), boundary, pathEffect = dash)

        // Segments break at data gaps; no interpolation between readings.
        val path = Path()
        var prev: GlucoseEntity? = null
        for (r in inWindow) {
            val px = x(r.timestamp)
            val py = y(r.mgdl)
            if (prev == null || r.timestamp - prev.timestamp > GAP_MS) path.moveTo(px, py) else path.lineTo(px, py)
            prev = r
        }
        val lineColor = if (stale) p.muted else p.text
        drawPath(path, lineColor, style = Stroke(width = 3.dp.toPx()))
        val dot = 2.5.dp.toPx()
        for (r in inWindow) drawCircle(lineColor, dot, Offset(x(r.timestamp), y(r.mgdl)))

        if (!stale && latest != null && latest.timestampMillis in fromMs..toMs) {
            val markerColor = when {
                latest.mgdl < lowMgdl -> p.alarm
                latest.mgdl > highMgdl -> p.warn
                else -> p.ok
            }
            drawCircle(markerColor, 7.dp.toPx(), Offset(x(latest.timestampMillis), y(latest.mgdl)))
        }

        drawText(measurer, formatGlucose(highMgdl.toDouble(), units), Offset(0f, yHigh - 9.dp.toPx()), axis)
        drawText(measurer, formatGlucose(lowMgdl.toDouble(), units), Offset(0f, yLow - 9.dp.toPx()), axis)

        val labelY = bottom + 6.dp.toPx()
        val first = xLabels[0]
        val last = xLabels[2]
        drawText(measurer, first, Offset(left, labelY), axis)
        drawText(measurer, xLabels[1], Offset(left + plotW / 2 - measurer.measure(xLabels[1], axis).size.width / 2f, labelY), axis)
        drawText(measurer, last, Offset(right - measurer.measure(last, axis).size.width, labelY), axis)
    }
}
