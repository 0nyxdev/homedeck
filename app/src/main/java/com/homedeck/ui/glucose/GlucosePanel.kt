package com.homedeck.ui.glucose

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxHeight
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import com.homedeck.glucose.Trend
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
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
import com.homedeck.ui.Inter
import com.homedeck.ui.LocalPalette
import com.homedeck.ui.Palette
import com.homedeck.ui.formatGlucose
import com.homedeck.ui.rememberNowMillis
import com.homedeck.ui.trendArrow
import com.homedeck.ui.unitLabel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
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
private const val MIN_MS = 60_000L
private const val HISTORY_REFRESH_MS = 30_000L

/**
 * One calm card: the current value and its change on top, a range tab row, then a 1/3/6/12/24h
 * chart with the target range as a soft band. Stale, delayed or missing readings are labelled and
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
    val band = current?.let { bandOf(it.mgdl, settings.lowMgDl, settings.highMgDl) }
    val valueColor by animateColorAsState(band?.let { bandColor(it, p) } ?: p.muted, tween(600), label = "value")
    val message = when (freshness) {
        FreshnessState.Live -> null
        FreshnessState.Delayed -> "Latest reading is $age min old"
        FreshnessState.Stale -> "Last reading $age min ago · not current"
        FreshnessState.Connecting -> "Connecting to LibreLinkUp…"
        FreshnessState.Disconnected -> "Can't reach LibreLinkUp · last reading $age min ago"
        FreshnessState.AuthRequired -> "LibreLinkUp sign-in rejected · check Settings"
        FreshnessState.NotConfigured -> "LibreLinkUp isn't set up · add it in Settings"
        FreshnessState.Error -> if (latest == null) "No glucose reading yet" else "Last reading $age min ago · not current"
    }
    val delta = current?.let { formatDelta(glucose.deltaPerMinute(), units) }
    val status = statusWord(current?.mgdl, latest != null, settings.lowMgDl, settings.highMgDl, settings.urgentLowMgDl)

    // Inside the target range per AGP (3.9–10 mmol/L), capped by the user's own high alarm.
    val tir = remember(history, hours) {
        val from = System.currentTimeMillis() - hours * HOUR_MS
        timeInRange(history.filter { it.timestamp >= from }.map { it.mgdl }, settings.lowMgDl.toDouble(), minOf(settings.highMgDl, 180).toDouble())
    }

    // Two panes side by side (Material 3: compact height -> don't stack). Left: the reading, sized
    // for 3–10 ft viewing. Right: the chart at full height.
    Row(
        modifier = modifier
            .fillMaxSize()
            .background(p.background)
            .padding(start = 32.dp, top = 24.dp, end = 24.dp, bottom = 32.dp), // bottom clears the page dots
    ) {
        Column(modifier = Modifier.width(332.dp).fillMaxHeight()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusPill(status, band?.let { bandColor(it, p) } ?: p.muted)
                if (glucose.demo) {
                    Spacer(Modifier.width(10.dp))
                    Pill("DEMO", p.muted)
                }
            }
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.CenterVertically) {
                AnimatedContent(
                    targetState = current?.let { formatGlucose(it.mgdl, units) } ?: "––",
                    transitionSpec = {
                        (slideInVertically(tween(450)) { it / 3 } + fadeIn(tween(450))) togetherWith
                            (slideOutVertically(tween(300)) { -it / 3 } + fadeOut(tween(250)))
                    },
                    label = "value",
                ) { text -> Text(text = text, style = DisplayStyle.copy(color = valueColor)) }
                Spacer(Modifier.width(14.dp))
                TrendBadge(current?.trend, valueColor, visible = current != null)
            }
            Text(unitLabel(units), style = SecondaryStyle.copy(color = p.muted))
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                // Proportional figures here: a tabular minus sign leaves a visible gap before the digits.
                Text(delta ?: "––", style = SecondaryStyle.copy(color = p.text, fontWeight = FontWeight.Medium, fontFeatureSettings = null))
                Text("  per 5 min", style = CaptionStyle.copy(color = p.muted, fontSize = 18.sp), modifier = Modifier.padding(bottom = 3.dp))
            }
            Text(
                text = message ?: age?.let { if (it == 0L) "Updated just now" else "Updated $it min ago" } ?: "",
                style = CaptionStyle.copy(color = if (message != null) p.chartHigh else p.muted, fontSize = 18.sp),
                modifier = Modifier.padding(top = 2.dp),
            )
            glucose.error?.let { Text(it, style = CaptionStyle.copy(color = p.chartHigh, fontSize = 16.sp), maxLines = 2) }
            Spacer(Modifier.weight(1f))
            TimeInRangeBar(tir, hours)
        }
        Spacer(Modifier.width(24.dp))
        Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                WindowTabs(selected = windowIndex, onSelect = { windowIndex = it })
            }
            Spacer(Modifier.height(8.dp))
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

/** AGP-style stacked bar: below / in / above target over the visible window, with the in-range %. */
@Composable
private fun TimeInRangeBar(tir: TimeInRange?, hours: Int) {
    val p = LocalPalette.current
    val inRange by animateFloatAsState(tir?.inRange ?: 0f, tween(600), label = "tirIn")
    val below by animateFloatAsState(tir?.below ?: 0f, tween(600), label = "tirBelow")
    Column {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(tir?.let { "${(it.inRange * 100).roundToInt()}%" } ?: "––", style = SecondaryStyle.copy(color = p.text, fontWeight = FontWeight.SemiBold))
            Text("  in range · ${hours}h", style = CaptionStyle.copy(color = p.muted, fontSize = 18.sp), modifier = Modifier.padding(bottom = 3.dp))
        }
        Spacer(Modifier.height(10.dp))
        Canvas(Modifier.fillMaxWidth().height(8.dp)) {
            val r = CornerRadius(size.height / 2f)
            drawRoundRect(p.text.copy(alpha = 0.08f), cornerRadius = r)
            if (tir != null) {
                val gap = 3.dp.toPx()
                val wBelow = size.width * below
                val wIn = size.width * inRange
                if (wBelow > 0f) drawRoundRect(p.chartLow, Offset.Zero, Size(wBelow, size.height), r)
                val inStart = if (wBelow > 0f) wBelow + gap else 0f
                drawRoundRect(p.chartInRange, Offset(inStart, 0f), Size((wIn - (inStart - wBelow)).coerceAtLeast(0f), size.height), r)
                val hiStart = wBelow + wIn + gap
                if (hiStart < size.width - gap) drawRoundRect(p.chartHigh, Offset(hiStart, 0f), Size(size.width - hiStart, size.height), r)
            }
        }
    }
}


/** Tabular figures so digits don't jitter as values change. */
private val DisplayStyle = TextStyle(
    fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 112.sp, lineHeight = 112.sp,
    letterSpacing = (-3).sp, fontFeatureSettings = "tnum",
)
/** Secondary text: 24sp+ so it reads from across a bedroom (Google smart-display guidance). */
private val SecondaryStyle = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 26.sp, letterSpacing = (-0.3).sp, fontFeatureSettings = "tnum")
private val LabelStyle = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Medium, fontSize = 16.sp)
private val CaptionStyle = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 14.sp)
internal val AxisStyle = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 12.sp, fontFeatureSettings = "tnum")
internal val TooltipStyle = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, fontFeatureSettings = "tnum")

/** Libre trend as a drawn arrow in a tinted disc; 2/4 are 45° like the Libre app. Rotation animates. */
@Composable
private fun TrendBadge(trend: Trend?, color: Color, visible: Boolean) {
    val angle by animateFloatAsState(
        when (trend) {
            Trend.FALLING_QUICKLY -> 90f
            Trend.FALLING -> 45f
            Trend.RISING -> -45f
            Trend.RISING_QUICKLY -> -90f
            else -> 0f
        },
        spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessLow),
        label = "trend",
    )
    val alpha by animateFloatAsState(if (visible && trend != null) 1f else 0f, tween(400), label = "trendAlpha")
    Canvas(Modifier.size(56.dp).graphicsLayer { this.alpha = alpha }) {
        drawCircle(color.copy(alpha = 0.16f))
        val r = size.minDimension / 2f
        val stroke = 3.5.dp.toPx()
        rotate(angle) {
            val c = center
            val tail = Offset(c.x - r * 0.42f, c.y)
            val tip = Offset(c.x + r * 0.42f, c.y)
            drawLine(color, tail, tip, stroke, cap = StrokeCap.Round)
            val head = r * 0.26f
            drawLine(color, tip, Offset(tip.x - head, tip.y - head), stroke, cap = StrokeCap.Round)
            drawLine(color, tip, Offset(tip.x - head, tip.y + head), stroke, cap = StrokeCap.Round)
        }
    }
}

@Composable
private fun StatusPill(text: String, color: Color) {
    val bg by animateColorAsState(color.copy(alpha = 0.14f), tween(600), label = "pillBg")
    val fg by animateColorAsState(color, tween(600), label = "pillFg")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 12.dp, vertical = 5.dp),
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(fg))
        Spacer(Modifier.width(7.dp))
        Text(text, style = LabelStyle.copy(color = fg, fontSize = 15.sp))
    }
}

@Composable
private fun Pill(text: String, color: Color) {
    Text(
        text = text,
        style = CaptionStyle.copy(color = color, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.5.sp),
        modifier = Modifier
            .border(1.dp, color.copy(alpha = 0.4f), RoundedCornerShape(50))
            .padding(horizontal = 9.dp, vertical = 3.dp),
    )
}

/** Segmented control with a sliding indicator. */
@Composable
private fun WindowTabs(selected: Int, onSelect: (Int) -> Unit) {
    val p = LocalPalette.current
    val segment = 58.dp
    val offset by animateDpAsState(segment * selected, spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow), label = "tab")
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(p.text.copy(alpha = 0.06f))
            .padding(3.dp),
    ) {
        Box(
            Modifier
                .offset(x = offset)
                .size(segment, 42.dp)
                .clip(RoundedCornerShape(50))
                .background(p.text.copy(alpha = 0.14f)),
        )
        Row {
            WINDOW_HOURS.forEachIndexed { i, h ->
                val color by animateColorAsState(if (i == selected) p.text else p.muted, tween(250), label = "tabText")
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(segment, 42.dp)
                        .clip(RoundedCornerShape(50))
                        .clickable { onSelect(i) },
                ) {
                    Text("${h}h", style = LabelStyle.copy(color = color, fontSize = 15.sp))
                }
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

private fun bandColor(band: GlucoseBand, p: Palette): Color = when (band) {
    GlucoseBand.Low -> p.chartLow
    GlucoseBand.High -> p.chartHigh
    GlucoseBand.InRange -> p.chartInRange
}

/** One smooth line piece in a single band colour. */
private class ChartLayer(val color: Color, val line: Path)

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
): ChartGeometry {
    // Chart shows the consensus target range (3.9–10 mmol/L), not the alarm threshold, like CGM apps.
    val bandHigh = minOf(highMgdl, TARGET_HIGH_MGDL)
    val inWindow = points.filter { it.timestamp in fromMs..toMs }
    val scale = chartScale(inWindow.map { it.mgdl }, lowMgdl.toDouble(), bandHigh.toDouble(), units)
    val padLeft = with(density) { 40.dp.toPx() }
    val padTop = with(density) { 10.dp.toPx() }
    val padRight = with(density) { 12.dp.toPx() }
    val padBottom = with(density) { 26.dp.toPx() }
    val map = ChartMap(
        left = padLeft,
        top = padTop,
        right = size.width - padRight,
        bottom = size.height - padBottom,
        fromMs = fromMs,
        toMs = toMs,
        yMin = scale.yMin,
        yMax = scale.yMax,
    )
    val (lineStroke, ringStroke) = with(density) {
        Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round) to Stroke(width = 1.5.dp.toPx())
    }

    val layers = mutableListOf<ChartLayer>()
    val maxPoints = ((map.right - map.left) / with(density) { 3.dp.toPx() }).toInt()
    for (raw in splitAtGaps(inWindow)) {
        val run = downsample(raw, maxPoints)
        if (run.size < 2) continue
        val xs = FloatArray(run.size) { map.x(run[it].timestamp) }
        val ys = FloatArray(run.size) { map.y(run[it].mgdl) }
        val tangents = monotoneTangents(xs, ys)
        val bands = run.map { bandOf(it.mgdl, lowMgdl, bandHigh) }
        val segmentBands = List(run.size - 1) { worstBand(bands[it], bands[it + 1]) }
        for ((band, range) in groupRuns(segmentBands)) {
            val line = Path()
            line.moveTo(xs[range.first], ys[range.first])
            for (i in range) {
                val dx = (xs[i + 1] - xs[i]) / 3f
                line.cubicTo(
                    xs[i] + dx, ys[i] + tangents[i] * dx,
                    xs[i + 1] - dx, ys[i + 1] - tangents[i + 1] * dx,
                    xs[i + 1], ys[i + 1],
                )
            }
            layers.add(ChartLayer(bandColor(band, palette), line))
        }
    }

    val axis = AxisStyle.copy(color = palette.muted.copy(alpha = 0.85f))
    val gap = with(density) { 8.dp.toPx() }
    val labelInset = with(density) { 16.dp.toPx() }
    val yLow = map.y(lowMgdl.toDouble())
    val yHigh = map.y(bandHigh.toDouble())
    val yLabels = mutableListOf<PlacedText>()
    fun yLabel(text: String, y: Float): PlacedText {
        val layout = measurer.measure(text, axis)
        return PlacedText(layout, map.left - gap - layout.size.width, y - layout.size.height / 2f)
    }
    for (t in chartTicks(scale)) {
        val ty = map.y(t)
        yLabels.add(yLabel(axisLabel(t, units), ty))
    }

    // Relative to now: the oldest label sits on the left edge, "Now" on the right edge.
    val xLabels = mutableListOf<PlacedText>()
    val minutes = relativeTickMinutes(windowHours)
    for (m in minutes) {
        val layout = measurer.measure(relativeTimeLabel(m, windowHours), axis)
        val x = when (m) {
            minutes.first() -> map.left
            0L -> map.right - layout.size.width
            else -> map.x(toMs - m * MIN_MS) - layout.size.width / 2f
        }
        xLabels.add(PlacedText(layout, x, map.bottom + with(density) { 6.dp.toPx() }))
    }

    val emptyLabel = if (inWindow.isEmpty()) {
        val layout = measurer.measure("No readings in this window", axis)
        PlacedText(layout, (map.left + map.right - layout.size.width) / 2f, (map.top + map.bottom - layout.size.height) / 2f)
    } else null

    val current = latest?.takeIf { it.timestampMillis in fromMs..toMs }?.let {
        CurrentDot(
            center = Offset(map.x(it.timestampMillis), map.y(it.mgdl)),
            color = bandColor(bandOf(it.mgdl, lowMgdl, bandHigh), palette),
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
        yLabels = yLabels,
        xLabels = xLabels,
        emptyLabel = emptyLabel,
        current = current,
    )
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
            measurer.measure(label, TooltipStyle.copy(color = p.background))
        }
    }

    // Line draws in left-to-right when the range changes.
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(windowHours) {
        reveal.snapTo(0f)
        reveal.animateTo(1f, tween(750, easing = FastOutSlowInEasing))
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
        val hairline = 1.dp.toPx()

        // Faint gridline per Y label, the target range as a soft band with dashed edges, baseline.
        val near = 6.dp.toPx()
        for (label in g.yLabels) {
            val y = label.y + label.layout.size.height / 2f
            // The dashed band edge replaces a gridline that would sit on top of it (e.g. 4 vs 3.9).
            if (abs(y - g.bandTop) < near || abs(y - g.bandBottom) < near) continue
            drawLine(p.text.copy(alpha = 0.06f), Offset(map.left, y), Offset(map.right, y), hairline)
        }
        drawRect(
            color = p.chartInRange.copy(alpha = 0.13f),
            topLeft = Offset(map.left, g.bandTop),
            size = Size(map.right - map.left, g.bandBottom - g.bandTop),
        )
        val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
        for (y in listOf(g.bandTop, g.bandBottom)) {
            drawLine(p.chartInRange.copy(alpha = 0.35f), Offset(map.left, y), Offset(map.right, y), hairline, pathEffect = dash)
        }
        drawLine(p.text.copy(alpha = 0.12f), Offset(map.left, map.bottom), Offset(map.right, map.bottom), hairline)

        g.emptyLabel?.let { drawText(it.layout, topLeft = Offset(it.x, it.y)) }

        val glow = Stroke(width = 10.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        clipRect(right = map.left + (map.right - map.left) * reveal.value + 12.dp.toPx()) {
            for (layer in g.layers) drawPath(layer.line, color = layer.color.copy(alpha = 0.12f), style = glow)
            for (layer in g.layers) drawPath(layer.line, color = layer.color, style = g.lineStroke)
        }

        for (label in g.yLabels) drawText(label.layout, topLeft = Offset(label.x, label.y))
        for (label in g.xLabels) drawText(label.layout, topLeft = Offset(label.x, label.y))

        // Current reading: a solid dot with a thin dark ring, or a grey hollow dot when stale.
        g.current?.let { c ->
            if (c.hollow) {
                drawCircle(p.muted, 5.dp.toPx(), c.center, style = g.ringStroke)
            } else {
                val a = ((reveal.value - 0.85f) / 0.15f).coerceIn(0f, 1f)
                drawCircle(c.color.copy(alpha = 0.18f * a), 14.dp.toPx(), c.center)
                drawCircle(c.color.copy(alpha = a), 6.dp.toPx(), c.center)
                drawCircle(p.background.copy(alpha = a), 6.dp.toPx(), c.center, style = Stroke(width = 2.dp.toPx()))
            }
        }

        // Inspection: a thin cursor, the nearest real reading, and a tooltip kept inside the plot.
        val tip = tooltip
        val reading = inspected
        if (reading != null && tip != null) {
            val rx = map.x(reading.timestamp)
            val ry = map.y(reading.mgdl)
            drawLine(p.text.copy(alpha = 0.25f), Offset(rx, map.top), Offset(rx, map.bottom), hairline,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())))
            drawCircle(p.background, 7.dp.toPx(), Offset(rx, ry))
            drawCircle(p.text, 5.dp.toPx(), Offset(rx, ry))

            val padX = 14.dp.toPx()
            val padY = 6.dp.toPx()
            val w = tip.size.width + padX * 2
            val h = tip.size.height + padY * 2
            val gap = 12.dp.toPx()
            val lx = minOf(maxOf(rx - w / 2f, map.left), map.right - w)
            var ly = ry - gap - h
            if (ly < map.top) ly = ry + gap
            ly = minOf(maxOf(ly, map.top), map.bottom - h)
            drawRoundRect(
                color = p.text,
                topLeft = Offset(lx, ly),
                size = Size(w, h),
                cornerRadius = CornerRadius(h / 2f),
            )
            drawText(tip, topLeft = Offset(lx + padX, ly + padY))
        }
    }
}

private const val TARGET_HIGH_MGDL = 180
