package com.homedeck.ui.clock

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homedeck.settings.ClockSeason
import com.homedeck.ui.DayPalette
import com.homedeck.ui.LocalPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

private const val FRAME_MS = 50L
/** How deep it gets at the bottom of the screen, and where the readings and the bell are. */
private const val DEEP = 46f
private const val SHALLOW = 8f

/** For tests: how many seconds have already gone by when it starts. */
internal var seasonHeadStart = 0

internal fun seasonOf(chosen: ClockSeason, date: LocalDate): ClockSeason = if (chosen != ClockSeason.AUTO) chosen else when (date.monthValue) {
    in 3..5 -> ClockSeason.SPRING
    in 6..8 -> ClockSeason.SUMMER
    in 9..11 -> ClockSeason.AUTUMN
    else -> ClockSeason.WINTER
}

/** Where the time is on the clock page and what it looks like, for things to land on. */
internal class TimeShape(val layer: GraphicsLayer) {
    var at by mutableStateOf(Offset.Zero)
    var size by mutableStateOf(IntSize.Zero)

    /** Goes on the time itself. */
    val modifier = Modifier.onGloballyPositioned { at = it.positionInRoot(); size = it.size }.drawWithContent {
        layer.record { this@drawWithContent.drawContent() }
        drawLayer(layer)
    }
}

@Composable
internal fun rememberTimeShape(): TimeShape {
    val layer = rememberGraphicsLayer()
    return remember(layer) { TimeShape(layer) }
}

/** The highest drawn pixel in each column of [picture], placed [at] on the page. */
private fun ledgeOf(picture: Bitmap, at: Offset, cells: Int): FloatArray {
    val (w, h) = picture.width to picture.height
    val pixels = IntArray(w * h).also { picture.getPixels(it, 0, w, 0, 0, w, h) }
    return FloatArray(cells) { c ->
        val x = (c * SeasonDrift.CELL - at.x).toInt()
        // Fainter than half is a glow or an unlit part.
        val y = if (x !in 0 until w) -1 else (0 until h).firstOrNull { pixels[it * w + x].let { p -> p ushr 24 > 128 && maxOf(p shr 16 and 255, p shr 8 and 255, p and 255) > 90 } } ?: -1
        if (y < 0) SeasonDrift.NONE else at.y + y
    }
}

/** Behind the clock. By day only: it has no place in a dark bedroom. [minute] changes when the time does; [swiped] is how far the page is off the screen. */
@Composable
internal fun SeasonLayer(chosen: ClockSeason, shape: TimeShape, minute: Int, still: Boolean, visible: () -> Boolean, swiped: () -> Float, modifier: Modifier) {
    if (LocalPalette.current.text != DayPalette.text) return
    val season = seasonOf(chosen, LocalDate.now())
    val density = LocalDensity.current
    var size by remember { mutableStateOf(IntSize.Zero) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val frame = remember { mutableIntStateOf(0) }
    // Leaves and petals that have landed are drawn once, here, however many there are.
    val heap = remember(size, season) { if (size == IntSize.Zero || season == ClockSeason.WINTER || season == ClockSeason.SUMMER) null else ImageBitmap(size.width, size.height) }
    val drift = remember(size, season) {
        if (size == IntSize.Zero) return@remember null
        val onto = heap?.let(::Canvas)
        val scope = CanvasDrawScope()
        val (w, d) = size.width.toFloat() to density.density
        SeasonDrift(season, w, size.height.toFloat(), d, deepest = { x ->
            if (season == ClockSeason.SUMMER) 30 * d else {
                // Uneven, and low in the right-hand corner.
                val part = x / w
                val right = ((part - .66f) / .14f).coerceIn(0f, 1f)
                d * (DEEP * (.72f + .28f * sin(part * 9f + 1f)) * (1 - right) + SHALLOW * right)
            }
        }, onSettled = { f ->
            if (onto != null) scope.draw(Density(d), LayoutDirection.Ltr, onto, Size(w, size.height.toFloat())) { bit(season, f) }
        }, onSwept = { from, to -> onto?.nativeCanvas?.drawRect(from, 0f, to, size.height.toFloat(), android.graphics.Paint().apply { blendMode = android.graphics.BlendMode.CLEAR }) }).apply { repeat(seasonHeadStart * 20) { step(FRAME_MS / 1000f) } }
    }
    LaunchedEffect(drift, shape.size, minute, still) {
        if (drift == null || still || shape.size == IntSize.Zero) return@LaunchedEffect
        // After the digits have turned.
        delay(650)
        val at = shape.at - origin
        val picture = shape.layer.toImageBitmap().asAndroidBitmap()
        val top = withContext(Dispatchers.Default) { ledgeOf(picture.copy(Bitmap.Config.ARGB_8888, false), at, drift.cells) }
        val moved = at - (drift.timeAt ?: at)
        drift.timeAt = at
        drift.newLedge(top, moved.x, moved.y)
        if (seasonHeadStart > 0) repeat(60 * 20) { drift.step(FRAME_MS / 1000f) }
    }
    LaunchedEffect(drift) {
        if (drift == null) return@LaunchedEffect
        snapshotFlow { visible() || abs(swiped()) in .001f.. .999f }.collectLatest { shown ->
            while (shown) {
                // As smooth as the finger while swiping, and easy on the power otherwise.
                val ms = if (swiped() != 0f) 16L else FRAME_MS
                delay(ms)
                drift.sweep(swiped())
                drift.step(ms / 1000f)
                frame.intValue++
            }
            drift.sweep(swiped())
            frame.intValue++
        }
    }
    val path = remember { Path() }
    Canvas(modifier.onSizeChanged { size = it }.onGloballyPositioned { origin = it.positionInRoot() }.graphicsLayer(clip = true)) {
        frame.intValue
        if (drift == null) return@Canvas
        when (season) {
            ClockSeason.SUMMER -> rain(drift, path)
            ClockSeason.SPRING, ClockSeason.AUTUMN -> {
                heap?.let { drawImage(it) }
                drift.resting.forEach { bit(season, it) }
                drift.air.forEach { bit(season, it) }
            }
            else -> snow(drift, path)
        }
    }
}

private fun DrawScope.snow(s: SeasonDrift, path: Path) {
    for (f in s.air) drawCircle(Color.White.copy(alpha = if (f.loose) .95f else .45f + .5f * f.luck), f.size, Offset(f.x, f.y))
    // On the time: a soft rounded strip over each part that has some.
    var from = -1
    for (c in 0..s.cells) {
        val has = c < s.cells && s.cap[c] > .6f && (from < 0 || abs(s.ledge[c] - s.ledge[c - 1]) < 8 * density)
        if (has && from < 0) from = c
        if (!has && from >= 0) {
            path.reset()
            path.moveTo((from - .6f) * SeasonDrift.CELL, s.ledge[from] + 2 * density)
            for (i in from until c) path.lineTo(i * SeasonDrift.CELL, s.ledge[i] - s.cap[i])
            path.lineTo((c - .4f) * SeasonDrift.CELL, s.ledge[c - 1] + 2 * density)
            for (i in c - 1 downTo from) path.lineTo(i * SeasonDrift.CELL, s.ledge[i] + 2.5f * density)
            path.close()
            drawPath(path, SNOW)
            drawPath(path, SHADE, style = Stroke(1f))
            from = -1
        }
    }
    path.reset()
    path.moveTo(0f, size.height)
    for (c in 0 until s.cells) path.lineTo(c * SeasonDrift.CELL, size.height - s.ground[c])
    path.lineTo(size.width, size.height)
    path.close()
    // Darker lower down, where the page dots are.
    drawPath(path, Brush.verticalGradient(listOf(SNOW, Color(0xFF7088AE)), size.height - DEEP * density, size.height))
}

private val SNOW = Color(0xFFF1F6FF)
private val SHADE = Color(0xFF9DB2D3)
private val WATER = Color(0xFF3E7CB8)

private fun DrawScope.rain(s: SeasonDrift, path: Path) {
    for (f in s.air) if (!f.loose) drawLine(Color(0xFF8FC3F5).copy(alpha = .25f + .35f * f.luck), Offset(f.x, f.y), Offset(f.x, f.y - (10 + 10 * f.luck) * density), 1.3f * density, StrokeCap.Round)
    for ((x, y, age) in s.splashes) {
        val part = age / .35f
        drawArc(Color(0xFFBFE0FF).copy(alpha = .7f * (1 - part)), 200f, 140f, false, Offset(x - 8 * density * part, y - 4 * density * part), Size(16 * density * part, 8 * density * part), style = Stroke(1.2f * density))
    }
    // Spray, when it is swept away.
    for (f in s.air) if (f.loose) drawCircle(Color(0xFF8FC3F5).copy(alpha = .8f), f.size, Offset(f.x, f.y))
    for ((i, alpha) in listOf(.35f, .6f).withIndex()) {
        path.reset()
        path.moveTo(0f, size.height)
        var x = 0f
        while (x <= size.width + 12) {
            val deep = s.ground[(x / SeasonDrift.CELL).toInt().coerceAtMost(s.cells - 1)]
            path.lineTo(x, size.height - deep + (if (i == 0) -2 else 1) * density + minOf(deep * .2f, 2.4f * density) * sin(x / size.width * (if (i == 0) 9 else 7) * 2 * PI.toFloat() + s.seconds * (if (i == 0) 1.1f else -.8f)))
            x += 12
        }
        path.lineTo(size.width, size.height)
        path.close()
        drawPath(path, WATER.copy(alpha = alpha))
    }
}

private val LEAVES = listOf(Color(0xFFD9542B), Color(0xFFE88A2E), Color(0xFFC23B22), Color(0xFFE3B23C), Color(0xFF8C5A2B))
private val PETALS = listOf(Color(0xFFFFC4DA), Color(0xFFFFADCB), Color(0xFFFFDCE8), Color(0xFFF79BBF), Color(0xFFFFF0F5))

/** One leaf or petal. */
private fun DrawScope.bit(season: ClockSeason, f: Flake) {
    val colour = (if (season == ClockSeason.AUTUMN) LEAVES else PETALS)[f.look]
    val r = f.size / 2
    withTransform({ translate(f.x, f.y); rotate(f.turn, Offset.Zero) }) {
        if (season == ClockSeason.AUTUMN) {
            drawPath(LEAF.scaled(r), colour)
            drawLine(lerp(colour, Color.Black, .4f), Offset(-r * 1.35f, 0f), Offset(r * .75f, 0f), r * .12f, StrokeCap.Round)
            for (side in listOf(-1, 1)) for (at in listOf(-.35f, .1f)) drawLine(lerp(colour, Color.Black, .3f), Offset(r * at, 0f), Offset(r * (at + .3f), side * r * .36f), r * .07f)
        } else {
            drawPath(PETAL.scaled(r), colour)
            drawCircle(lerp(colour, Color(0xFFE0558A), .5f), r * .16f, Offset(-r * .6f, 0f))
        }
    }
}

private class Outline(private val build: Path.(Float) -> Unit) {
    private val made = HashMap<Int, Path>()
    fun scaled(r: Float): Path = made.getOrPut((r * 2).toInt()) { Path().apply { build(r) } }
}

private val LEAF = Outline { r ->
    moveTo(-r, 0f)
    cubicTo(-r * .5f, -r * .85f, r * .45f, -r * .7f, r, 0f)
    cubicTo(r * .45f, r * .7f, -r * .5f, r * .85f, -r, 0f)
    close()
}
private val PETAL = Outline { r ->
    moveTo(-r, 0f)
    cubicTo(-r * .5f, -r * .9f, r * .7f, -r * .9f, r, -r * .25f)
    lineTo(r * .72f, 0f)
    lineTo(r, r * .25f)
    cubicTo(r * .7f, r * .9f, -r * .5f, r * .9f, -r, 0f)
    close()
}

/** Turns the season on and off. It shows for a while after the clock is tapped. */
@Composable
internal fun SeasonButton(chosen: ClockSeason, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    if (LocalPalette.current.text != DayPalette.text) return // nothing falls at night
    val (sign, name) = when (seasonOf(chosen, LocalDate.now())) {
        ClockSeason.SPRING -> "🌸" to "Petals"
        ClockSeason.SUMMER -> "🌧️" to "Rain"
        ClockSeason.AUTUMN -> "🍂" to "Leaves"
        else -> "❄️" to "Snow"
    }
    Row(
        modifier.height(44.dp).clip(CircleShape).background(Color(0xCC1C1C22)).border(1.5.dp, if (on) Color.White.copy(alpha = .7f) else Color.White.copy(alpha = .15f), CircleShape)
            .clickable(role = Role.Switch, onClick = onClick).semantics(mergeDescendants = true) { contentDescription = "$name ${if (on) "on" else "off"}" }.padding(horizontal = 16.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        Text(sign, fontSize = 18.sp)
        Text(if (on) "$name on" else "$name off", color = Color.White, fontSize = 16.sp)
    }
}
