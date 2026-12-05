package com.homedeck.ui.glucose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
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
import kotlin.math.abs
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.unit.Density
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
import com.homedeck.ui.Palette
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
private val LEFT_WIDTH = 300.dp
private val HEADER_HEIGHT = 36.dp

/**
 * Current reading on the left, a 1/3/6/12/24h chart on the right. Stale, delayed or missing readings
 * are labelled and never shown as current. Long-press and drag the chart to inspect a point.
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
    val valueColor = current?.let { bandColor(bandOf(it.mgdl, settings.lowMgDl, settings.highMgDl), p) } ?: p.muted
    val statusColor = when (freshness) {
        FreshnessState.Live -> p.chartInRange
        FreshnessState.Delayed, FreshnessState.Disconnected,
        FreshnessState.AuthRequired, FreshnessState.NotConfigured -> p.chartHigh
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

    Row(
        modifier = modifier
            .fillMaxSize()
            .background(p.background)
            .padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 28.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Column(modifier = Modifier.width(LEFT_WIDTH).fillMaxHeight()) {
            Row(
                modifier = Modifier.height(HEADER_HEIGHT),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(statusColor))
                Text(
                    text = freshnessLabel(freshness, latest != null),
                    color = statusColor,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    letterSpacing = 1.sp,
                )
                if (glucose.demo) {
                    Text(
                        text = "DEMO",
                        color = p.muted,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.sp,
                        letterSpacing = 1.sp,
                        modifier = Modifier
                            .border(1.dp, p.muted.copy(alpha = 0.5f), RoundedCornerShape(50))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
            message?.let {
                Spacer(Modifier.height(6.dp))
                Text(it, color = p.chartHigh, fontSize = 15.sp)
            }
            glucose.error?.let {
                Spacer(Modifier.height(6.dp))
                Text(it, color = p.chartHigh, fontSize = 15.sp)
            }

            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = current?.let { formatGlucose(it.mgdl, units) } ?: "--",
                    color = valueColor,
                    fontWeight = FontWeight.Medium,
                    fontSize = 120.sp,
                    lineHeight = 120.sp,
                    letterSpacing = (-2).sp,
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.padding(bottom = 22.dp)) {
                    Text(
                        text = current?.let { trendArrow(it.trend) } ?: "",
                        color = valueColor,
                        fontWeight = FontWeight.Medium,
                        fontSize = 44.sp,
                        lineHeight = 44.sp,
                    )
                    Text(unitLabel(units), color = p.muted, fontSize = 18.sp)
                }
            }
            delta?.let { Text("$it per 5 min", color = p.muted, fontSize = 17.sp) }
            age?.let { Text(if (it == 0L) "Just now" else "$it min ago", color = p.muted, fontSize = 17.sp) }
            Spacer(Modifier.weight(1f))
        }

        Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
            Row(modifier = Modifier.fillMaxWidth().height(HEADER_HEIGHT), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                WindowSelector(selected = windowIndex, onSelect = { windowIndex = it })
            }
            Spacer(Modifier.height(6.dp))
            GlucoseChart(
                readings = history,
                fromMs = now - hours * HOUR_MS,
                toMs = now,
                windowHours = hours,
                lowMgdl = settings.lowMgDl,
                highMgdl = settings.highMgDl,
                units = units,
                latest = latest,
                isCurrent = current != null,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun WindowSelector(selected: Int, onSelect: (Int) -> Unit) {
    val p = LocalPalette.current
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(p.muted.copy(alpha = 0.10f))
            .padding(3.dp),
    ) {
        WINDOW_HOURS.forEachIndexed { i, h ->
            val isSelected = i == selected
            Text(
                text = "${h}h",
                color = if (isSelected) p.text else p.muted,
                fontSize = 15.sp,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (isSelected) p.text.copy(alpha = 0.16f) else Color.Transparent)
                    .clickable { onSelect(i) }
                    .padding(horizontal = 12.dp, vertical = 5.dp),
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

private fun bandColor(band: GlucoseBand, p: Palette): Color = when (band) {
    GlucoseBand.Low -> p.chartLow
    GlucoseBand.High -> p.chartHigh
    GlucoseBand.InRange -> p.chartInRange
}

/** One smooth line piece in a single band colour, with its soft area fill. */
private class ChartLayer(val color: Color, val line: Path, val area: Path, val areaBrush: Brush)

/** A text layout placed at a pixel position, measured once when the geometry is built. */
private class PlacedText(val layout: TextLayoutResult, val x: Float, val y: Float)

private class CurrentDot(val center: Offset, val color: Color, val hollow: Boolean)

/** Everything the canvas draws, precomputed off the draw path and keyed on its inputs. */
private class ChartGeometry(
    val map: ChartMap,
    val inWindow: List<GlucoseEntity>,
    val layers: List<ChartLayer>,
    val lineStroke: Stroke,
    val ringStroke: Stroke,
    val bandTop: Float,
    val bandBottom: Float,
    val gridY: List<Float>,
    val gridX: List<Float>,
    val yLabels: List<PlacedText>,
    val xLabels: List<PlacedText>,
    val emptyLabel: PlacedText?,
    val current: CurrentDot?,
)

private fun buildGeometry(
    size: IntSize,
    density: Density,
    points: List<GlucoseEntity>,
    fromMs: Long,
    toMs: Long,
    windowHours: Int,
    lowMgdl: Int,
    highMgdl: Int,
    units: GlucoseUnit,
    latest: GlucoseReading?,
    isCurrent: Boolean,
    palette: Palette,
    measurer: TextMeasurer,
    timeFormat: DateTimeFormatter,
): ChartGeometry {
    val inWindow = points.filter { it.timestamp in fromMs..toMs }
    val scale = chartScale(inWindow.map { it.mgdl }, lowMgdl.toDouble(), highMgdl.toDouble(), units)
    val (padTop, padRight, padBottom) = with(density) { Triple(10.dp.toPx(), 52.dp.toPx(), 28.dp.toPx()) }
    val map = ChartMap(
        left = 0f,
        top = padTop,
        right = size.width - padRight,
        bottom = size.height - padBottom,
        fromMs = fromMs,
        toMs = toMs,
        yMin = scale.yMin,
        yMax = scale.yMax,
    )
    val (lineStroke, ringStroke) = with(density) {
        Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round) to Stroke(width = 2.dp.toPx())
    }

    val layers = mutableListOf<ChartLayer>()
    for (run in splitAtGaps(inWindow)) {
        if (run.size < 2) continue
        val xs = FloatArray(run.size) { map.x(run[it].timestamp) }
        val ys = FloatArray(run.size) { map.y(run[it].mgdl) }
        val tangents = monotoneTangents(xs, ys)
        val bands = run.map { bandOf(it.mgdl, lowMgdl, highMgdl) }
        val segmentBands = List(run.size - 1) { worstBand(bands[it], bands[it + 1]) }
        for ((band, range) in groupRuns(segmentBands)) {
            val line = Path()
            val first = range.first
            line.moveTo(xs[first], ys[first])
            for (i in range) {
                val dx = (xs[i + 1] - xs[i]) / 3f
                line.cubicTo(
                    xs[i] + dx, ys[i] + tangents[i] * dx,
                    xs[i + 1] - dx, ys[i + 1] - tangents[i + 1] * dx,
                    xs[i + 1], ys[i + 1],
                )
            }
            val area = Path().apply {
                addPath(line)
                lineTo(xs[range.last + 1], map.bottom)
                lineTo(xs[first], map.bottom)
                close()
            }
            val color = bandColor(band, palette)
            val brush = Brush.verticalGradient(
                colors = listOf(color.copy(alpha = 0.25f), color.copy(alpha = 0f)),
                startY = map.top,
                endY = map.bottom,
            )
            layers.add(ChartLayer(color, line, area, brush))
        }
    }

    val axis = TextStyle(fontSize = 13.sp, color = palette.muted)
    val labelInset = with(density) { 16.dp.toPx() }
    val yLow = map.y(lowMgdl.toDouble())
    val yHigh = map.y(highMgdl.toDouble())
    val yLabels = mutableListOf<PlacedText>()
    for (t in chartTicks(scale)) {
        val ty = map.y(t)
        if (abs(ty - yLow) < labelInset || abs(ty - yHigh) < labelInset) continue
        if (ty > map.bottom - labelInset / 2) continue
        val layout = measurer.measure(formatGlucose(t, units), axis)
        yLabels.add(PlacedText(layout, map.right + 10f * density.density, ty - layout.size.height / 2f))
    }
    yLabels.add(thresholdLabel(measurer, formatGlucose(highMgdl.toDouble(), units), axis, map.right, yHigh, density))
    yLabels.add(thresholdLabel(measurer, formatGlucose(lowMgdl.toDouble(), units), axis, map.right, yLow, density))

    val xLabels = mutableListOf<PlacedText>()
    val offsetMs = ZoneId.systemDefault().rules.getOffset(Instant.ofEpochMilli(toMs)).totalSeconds * 1000L
    val tickTimes = timeTicks(fromMs, toMs, timeTickStepMs(windowHours), offsetMs)
    for (t in tickTimes) {
        val layout = measurer.measure(timeFormat.format(Instant.ofEpochMilli(t)), axis)
        val x = (map.x(t) - layout.size.width / 2f).coerceIn(0f, size.width - layout.size.width.toFloat())
        xLabels.add(PlacedText(layout, x, map.bottom + 8f * density.density))
    }

    val emptyLabel = if (inWindow.isEmpty()) {
        val layout = measurer.measure("No readings in this window", axis)
        PlacedText(layout, (map.left + map.right - layout.size.width) / 2f, (map.top + map.bottom - layout.size.height) / 2f)
    } else null

    val current = latest?.takeIf { it.timestampMillis in fromMs..toMs }?.let {
        CurrentDot(
            center = Offset(map.x(it.timestampMillis), map.y(it.mgdl)),
            color = bandColor(bandOf(it.mgdl, lowMgdl, highMgdl), palette),
            hollow = !isCurrent,
        )
    }

    return ChartGeometry(
        map = map,
        inWindow = inWindow,
        layers = layers,
        lineStroke = lineStroke,
        ringStroke = ringStroke,
        bandTop = yHigh,
        bandBottom = yLow,
        gridY = chartTicks(scale).map { map.y(it) },
        gridX = tickTimes.map { map.x(it) },
        yLabels = yLabels,
        xLabels = xLabels,
        emptyLabel = emptyLabel,
        current = current,
    )
}

private fun thresholdLabel(
    measurer: TextMeasurer,
    text: String,
    style: TextStyle,
    right: Float,
    y: Float,
    density: Density,
): PlacedText {
    val layout = measurer.measure(text, style)
    return PlacedText(layout, right + 10f * density.density, y - layout.size.height / 2f)
}

@Composable
private fun GlucoseChart(
    readings: List<GlucoseEntity>,
    fromMs: Long,
    toMs: Long,
    windowHours: Int,
    lowMgdl: Int,
    highMgdl: Int,
    units: GlucoseUnit,
    latest: GlucoseReading?,
    isCurrent: Boolean,
    modifier: Modifier,
) {
    val p = LocalPalette.current
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val timeFormat = remember { DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault()) }
    val sorted = remember(readings) { sortedUnique(readings) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var inspectX by remember { mutableStateOf<Float?>(null) }
    val geometry = remember(sorted, fromMs, toMs, size, windowHours, lowMgdl, highMgdl, units, latest, isCurrent, p) {
        if (size.width <= 0 || size.height <= 0) null
        else buildGeometry(
            size = size,
            density = density,
            points = sorted,
            fromMs = fromMs,
            toMs = toMs,
            windowHours = windowHours,
            lowMgdl = lowMgdl,
            highMgdl = highMgdl,
            units = units,
            latest = latest,
            isCurrent = isCurrent,
            palette = p,
            measurer = measurer,
            timeFormat = timeFormat,
        )
    }
    val inspected = remember(geometry, inspectX) {
        val x = inspectX
        val g = geometry
        if (x == null || g == null) null else nearestReading(g.inWindow, g.map.timeAt(x))
    }
    val tooltip = remember(inspected, units, p) {
        inspected?.let {
            val label = "${timeFormat.format(Instant.ofEpochMilli(it.timestamp))} · ${formatGlucose(it.mgdl, units)}"
            measurer.measure(label, TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = p.text))
        }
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
        val grid = p.text.copy(alpha = 0.06f)
        val hairline = 1.dp.toPx()

        // Target band, faint gridlines, then the solid threshold lines.
        drawRect(
            color = p.text.copy(alpha = 0.05f),
            topLeft = Offset(map.left, g.bandTop),
            size = Size(map.right - map.left, g.bandBottom - g.bandTop),
        )
        for (y in g.gridY) drawLine(grid, Offset(map.left, y), Offset(map.right, y), hairline)
        for (x in g.gridX) drawLine(grid, Offset(x, map.top), Offset(x, map.bottom), hairline)
        val threshold = p.text.copy(alpha = 0.2f)
        drawLine(threshold, Offset(map.left, g.bandTop), Offset(map.right, g.bandTop), hairline)
        drawLine(threshold, Offset(map.left, g.bandBottom), Offset(map.right, g.bandBottom), hairline)

        g.emptyLabel?.let { drawText(it.layout, topLeft = Offset(it.x, it.y)) }

        // Soft area under each piece, then the line on top of all areas.
        for (layer in g.layers) drawPath(layer.area, brush = layer.areaBrush)
        for (layer in g.layers) drawPath(layer.line, color = layer.color, style = g.lineStroke)

        for (label in g.yLabels) drawText(label.layout, topLeft = Offset(label.x, label.y))
        for (label in g.xLabels) drawText(label.layout, topLeft = Offset(label.x, label.y))

        // Current reading: a soft halo with a solid dot, or a grey hollow dot when stale.
        g.current?.let { c ->
            if (c.hollow) {
                drawCircle(p.muted, 6.dp.toPx(), c.center, style = g.ringStroke)
            } else {
                drawCircle(c.color.copy(alpha = 0.2f), 14.dp.toPx(), c.center)
                drawCircle(c.color, 5.dp.toPx(), c.center)
            }
        }

        // Inspection: a thin cursor, the nearest real reading, and a tooltip kept inside the plot.
        val tip = tooltip
        val reading = inspected
        if (reading != null && tip != null) {
            val rx = map.x(reading.timestamp)
            val ry = map.y(reading.mgdl)
            drawLine(p.text.copy(alpha = 0.35f), Offset(rx, map.top), Offset(rx, map.bottom), hairline)
            drawCircle(p.background, 7.dp.toPx(), Offset(rx, ry))
            drawCircle(p.text, 4.dp.toPx(), Offset(rx, ry))

            val padX = 10.dp.toPx()
            val padY = 6.dp.toPx()
            val w = tip.size.width + padX * 2
            val h = tip.size.height + padY * 2
            val gap = 12.dp.toPx()
            val lx = minOf(maxOf(rx - w / 2f, map.left), map.right - w)
            var ly = ry - gap - h
            if (ly < map.top) ly = ry + gap
            ly = minOf(maxOf(ly, map.top), map.bottom - h)
            drawRoundRect(
                color = p.text.copy(alpha = 0.16f),
                topLeft = Offset(lx, ly),
                size = Size(w, h),
                cornerRadius = CornerRadius(8.dp.toPx()),
            )
            drawText(tip, topLeft = Offset(lx + padX, ly + padY))
        }
    }
}
