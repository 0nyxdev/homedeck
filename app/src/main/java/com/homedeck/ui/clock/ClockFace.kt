package com.homedeck.ui.clock

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homedeck.R
import com.homedeck.settings.ClockStyle
import com.homedeck.ui.Inter
import com.homedeck.ui.NightPalette
import com.homedeck.ui.Palette
import java.time.LocalTime
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val Chunky = FontFamily(Font(R.font.lilita_one, FontWeight.Bold))
private val Pixels = FontFamily(Font(R.font.pixel_operator))
private val CHUNKY_COLOURS = listOf(Color(0xFFFF6B5E), Color(0xFFFFC93C), Color(0xFF3DDBB0), Color(0xFF5B9DFF), Color(0xFFFF8AD0), Color(0xFFA98BFF))

/** Small when only as high as a line of digits, so they get more where nothing is below the clock. */
internal val TALL = setOf(ClockStyle.ANALOGUE, ClockStyle.RINGS, ClockStyle.WORD_GRID, ClockStyle.BINARY)

/** Styles that say morning or afternoon themselves, or leave it out. */
internal val WITHOUT_AM_PM = setOf(ClockStyle.ANALOGUE, ClockStyle.WORDS, ClockStyle.WORD_GRID)

/** A style's own colours, as bright as the palette's text: night stays dim, and all red in the red look. */
private class Ink(private val palette: Palette, private val chosen: Color?) {
    private val level = maxOf(palette.text.red, palette.text.green, palette.text.blue)
    private val red = palette.text == NightPalette.text

    /** A colour that is always the style's. */
    fun fixed(c: Color): Color = if (red) lerp(Color.Black, palette.text, maxOf(c.red, c.green, c.blue)) else lerp(Color.Black, c, level).copy(alpha = c.alpha)

    /** The colour of the time: the one chosen in Settings, or the style's. */
    fun main(own: Color): Color = if (red) palette.text else lerp(Color.Black, chosen ?: own, level)
    fun each(own: List<Color>): List<Color> = own.map(::main)
}

/**
 * The time in any style but the plain one. [time] is as Settings wants it written; the drawn styles fit [height] and
 * [maxWidth], and get smaller when the seconds need the room.
 */
@Composable
internal fun ClockFace(style: ClockStyle, now: LocalTime, time: String, seconds: Boolean, height: Dp, maxWidth: Dp, palette: Palette, chosen: Color?, animate: Boolean) {
    val ink = remember(palette, chosen) { Ink(palette, chosen) }
    val said = Modifier.clearAndSetSemantics { contentDescription = time }
    // Drawn to the edge, unlike text, so they keep clear of the date themselves.
    val drawn = said.padding(bottom = height * .07f)
    val high = height * .93f
    when (style) {
        ClockStyle.PLAIN -> Unit
        ClockStyle.FLIP -> Flip(time, high, maxWidth, ink, animate, drawn)
        ClockStyle.ANALOGUE -> Canvas(drawn.size(high)) { analogue(now, seconds, ink) }
        ClockStyle.SEGMENTS -> Digits(time, .56f, .2f, .09f, high, maxWidth, drawn) { c, x, w -> segments(c, x, w, ink.main(Color(0xFFFF3B30)), ink.fixed(Color(0xFF241210))) }
        ClockStyle.DOTS -> Digits(time, .66f, .2f, .1f, high, maxWidth, drawn) { c, x, w -> dots(c, x, w, ink.main(Color(0xFFFFB43A)), ink.fixed(Color(0xFF221C14))) }
        // Five pixels wide and seven high, and one of each for the shadow.
        ClockStyle.PIXEL -> Digits(time, 5 / 7.5f, 1 / 7.5f, 1 / 7.5f, high, maxWidth, drawn) { c, x, w -> pixels(c, x, w, ink) }
        ClockStyle.NIXIE -> {
            val measurer = rememberTextMeasurer(32)
            Digits(time, .58f, .16f, .06f, high, maxWidth, drawn) { c, x, w -> nixie(measurer, c, x, w, ink) }
        }
        ClockStyle.BINARY -> {
            val measurer = rememberTextMeasurer(16)
            Digits(time.replace(":", " "), .3f, .16f, .06f, high, maxWidth, drawn) { c, x, w -> binary(measurer, c, x, w, ink) }
        }
        ClockStyle.RINGS -> {
            val measurer = rememberTextMeasurer(8)
            Canvas(drawn.size(high)) { rings(measurer, now, time.split(':').take(2).joinToString(":"), seconds, ink) }
        }
        ClockStyle.WORD_GRID -> {
            val measurer = rememberTextMeasurer(64)
            Canvas(drawn.size(high * 1.75f, high)) { wordGrid(measurer, now, ink) }
        }
        ClockStyle.WORDS -> Column(said, horizontalAlignment = Alignment.CenterHorizontally) {
            val (hour, minute) = timeInWords(now)
            val size = height.value * .4f
            Text(hour, color = ink.main(Color.White), fontFamily = Inter, fontWeight = FontWeight.Bold, fontSize = size.sp, lineHeight = (size * 1.15f).sp, maxLines = 1)
            Text(minute, color = ink.main(Color(0xFF9CC7FF)), fontFamily = Inter, fontWeight = FontWeight.Light, fontSize = size.sp, lineHeight = (size * 1.15f).sp, maxLines = 1)
        }
        ClockStyle.BUBBLE -> Box(said) {
            val size = height.value * .9f
            val colours = ink.each(CHUNKY_COLOURS)
            // The same digits lower down and darker, as on the game wheel's buttons.
            for (under in listOf(true, false)) Row(Modifier.offset(y = if (under) height * .045f else 0.dp)) {
                time.forEachIndexed { i, c ->
                    val colour = colours[i % colours.size]
                    Text("$c", color = if (under) lerp(colour, Color.Black, .5f) else colour, fontFamily = Chunky, fontSize = size.sp, maxLines = 1)
                }
            }
        }
        ClockStyle.NEON -> Box(said) {
            val colour = ink.main(Color(0xFFFF4FD8))
            val size = height.value * .8f
            for (blur in listOf(48f, 14f)) Text(
                time, color = colour, maxLines = 1,
                style = TextStyle(fontFamily = Chunky, fontSize = size.sp, drawStyle = Stroke(5f, join = StrokeJoin.Round), shadow = Shadow(colour, blurRadius = blur)),
            )
            Text(time, color = lerp(colour, Color.White, if (chosen == null) .75f else .6f).copy(alpha = colour.alpha * .9f), maxLines = 1, style = TextStyle(fontFamily = Chunky, fontSize = size.sp, drawStyle = Stroke(2f, join = StrokeJoin.Round)))
        }
        ClockStyle.OUTLINE -> Text(
            time, said, color = ink.main(Color.White), maxLines = 1,
            style = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Black, fontSize = (height.value * .82f).sp, drawStyle = Stroke(4f, join = StrokeJoin.Round)),
        )
        ClockStyle.DUO -> Row(said) {
            val parts = time.split(':')
            val colours = listOf(ink.main(Color.White), ink.main(Color(0xFFFF8A3D)), ink.fixed(Color(0xFF9E9E9E)))
            parts.forEachIndexed { i, part ->
                Text(
                    part, Modifier.padding(start = if (i == 0) 0.dp else height * .07f), color = colours[i], maxLines = 1, fontFamily = Inter,
                    fontWeight = if (i == 0) FontWeight.Bold else FontWeight.Light, fontSize = (height.value * if (i < 2) .86f else .5f).sp,
                )
            }
        }
        ClockStyle.TERMINAL -> Row(said, verticalAlignment = Alignment.CenterVertically) {
            val colour = ink.main(Color(0xFF4AF626))
            val size = height.value * if (seconds) .56f else .7f
            val text = TextStyle(fontFamily = FontFamily.Monospace, fontSize = size.sp, shadow = Shadow(colour, blurRadius = 12f))
            Text(">", Modifier.padding(end = height * .12f), color = lerp(colour, Color.Black, .45f), style = text, maxLines = 1)
            Text(time, color = colour, style = text, maxLines = 1)
            Box(Modifier.padding(start = 8.dp).size((size * .5f).dp, (size * .8f).dp).background(colour))
        }
        ClockStyle.HANDHELD -> Column(
            said.padding(vertical = height * .04f).clip(RoundedCornerShape(10.dp)).background(ink.fixed(Color(0xFF30BAF3))).padding(5.dp).clip(RoundedCornerShape(6.dp))
                .background(ink.fixed(Color(0xFFF4F4F4))).width(height * if (seconds) 3.1f else 2.3f),
            Arrangement.Top, Alignment.CenterHorizontally,
        ) {
            Box(Modifier.fillMaxWidth().height(height * .1f).background(ink.main(Color(0xFF30BAF3))))
            Text(time, Modifier.height(height * .74f), color = ink.fixed(Color(0xFF1B1B1F)), fontFamily = Pixels, fontSize = (height.value * .8f).sp, lineHeight = (height.value * .74f).sp, maxLines = 1)
        }
    }
}

/** "four", "twenty-two"; "four", "o'clock"; "four", "oh five". */
internal fun timeInWords(t: LocalTime): Pair<String, String> {
    val small = listOf("twelve", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen")
    val tens = listOf("", "", "twenty", "thirty", "forty", "fifty")
    val m = t.minute
    return small[t.hour % 12] to when {
        m == 0 -> "o'clock"
        m < 10 -> "oh ${small[m]}"
        m < 20 -> small[m]
        m % 10 == 0 -> tens[m / 10]
        else -> "${tens[m / 10]}-${small[m % 10]}"
    }
}

internal val WORD_GRID = listOf(
    "ITLISASAMPM", "ACQUARTERDC", "TWENTYFIVEX", "HALFSTENFTO", "PASTERUNINE",
    "ONESIXTHREE", "FOURFIVETWO", "EIGHTELEVEN", "SEVENTWELVE", "TENSEOCLOCK",
)

/** Which letters of [WORD_GRID] are lit, as row, first column and length: the last five minutes in words. */
internal fun litWords(t: LocalTime): List<Triple<Int, Int, Int>> {
    val hours = listOf(
        Triple(8, 5, 6), Triple(5, 0, 3), Triple(6, 8, 3), Triple(5, 6, 5), Triple(6, 0, 4), Triple(6, 4, 4),
        Triple(5, 3, 3), Triple(8, 0, 5), Triple(7, 0, 5), Triple(4, 7, 4), Triple(9, 0, 3), Triple(7, 5, 6),
    )
    val five = t.minute / 5
    val steps = if (five <= 6) five else 12 - five
    return buildList {
        add(Triple(0, 0, 2))
        add(Triple(0, 3, 2))
        when (steps) {
            1 -> add(Triple(2, 6, 4))
            2 -> add(Triple(3, 5, 3))
            3 -> { add(Triple(1, 0, 1)); add(Triple(1, 2, 7)) }
            4 -> add(Triple(2, 0, 6))
            5 -> add(Triple(2, 0, 10))
            6 -> add(Triple(3, 0, 4))
        }
        if (five in 1..6) add(Triple(4, 0, 4))
        if (five > 6) add(Triple(3, 9, 2))
        add(hours[(t.hour + if (five > 6) 1 else 0) % 12])
        if (five == 0) add(Triple(9, 5, 6))
    }
}

/** A row of characters, each [digit] of the height wide and a colon or space [colon], with [gap] between them. */
@Composable
private fun Digits(time: String, digit: Float, colon: Float, gap: Float, height: Dp, maxWidth: Dp, modifier: Modifier, draw: DrawScope.(Char, Float, Float) -> Unit) {
    fun wide(c: Char) = if (c.isDigit()) digit else colon
    val units = time.sumOf { wide(it).toDouble() }.toFloat() + gap * (time.length - 1)
    val h = minOf(height, maxWidth / units)
    Canvas(modifier.size(h * units, h)) {
        var x = 0f
        for (c in time) {
            val w = wide(c) * size.height
            draw(c, x, w)
            x += w + gap * size.height
        }
    }
}

private fun DrawScope.glyph(measurer: TextMeasurer, text: String, centre: Offset, px: Float, colour: Color, family: FontFamily, weight: FontWeight = FontWeight.Normal, shadow: Shadow? = null) {
    val laid = measurer.measure(text, TextStyle(colour, px.toSp(), weight, fontFamily = family, shadow = shadow), maxLines = 1, softWrap = false)
    drawText(laid, topLeft = centre - Offset(laid.size.width / 2f, laid.size.height / 2f))
}

private fun DrawScope.colon(x: Float, w: Float, colour: Color, round: Boolean = true, radius: Float = size.height * .045f) {
    for (y in listOf(.34f, .66f)) {
        val c = Offset(x + w / 2, size.height * y)
        if (round) drawCircle(colour, radius, c) else drawRect(colour, c - Offset(radius, radius), Size(radius * 2, radius * 2))
    }
}

@Composable
private fun Flip(time: String, height: Dp, maxWidth: Dp, ink: Ink, animate: Boolean, modifier: Modifier) {
    val measurer = rememberTextMeasurer(32)
    var from by remember { mutableStateOf(time) }
    var to by remember { mutableStateOf(time) }
    val turn = remember { Animatable(1f) }
    LaunchedEffect(time) {
        if (time == to) return@LaunchedEffect
        if (animate) turn.snapTo(0f)
        from = to
        to = time
        if (animate) turn.animateTo(1f, tween(500, easing = FastOutSlowInEasing))
    }
    val card = ink.fixed(Color(0xFF26262B))
    val upper = ink.fixed(Color(0xFF2F2F35))
    val colour = ink.main(Color(0xFFF2F0EA))
    val crease = Color.Black
    var i = 0
    Digits(to, .68f, .18f, .05f, height, maxWidth, modifier) { c, x, w ->
        if (x == 0f) i = 0
        val old = from.takeIf { it.length == to.length }?.get(i) ?: c
        i++
        if (!c.isDigit()) return@Digits colon(x, w, colour)
        val middle = size.height / 2
        fun half(digit: Char, top: Boolean, squash: Float = 1f) = withTransform({ scale(1f, squash, Offset(x, middle)) }) {
            clipRect(x, if (top) 0f else middle, x + w, if (top) middle else size.height) {
                drawRoundRect(if (top) upper else card, Offset(x, 0f), Size(w, size.height), CornerRadius(size.height * .07f))
                glyph(measurer, "$digit", Offset(x + w / 2, middle), size.height * .88f, colour, Inter, FontWeight.Bold)
            }
        }
        val t = turn.value
        if (old == c || t >= 1f) {
            half(c, true)
            half(c, false)
        } else {
            half(c, true)
            half(old, false)
            if (t < .5f) half(old, true, 1 - 2 * t) else half(c, false, 2 * t - 1)
        }
        drawLine(crease, Offset(x, middle), Offset(x + w, middle), size.height * .014f)
    }
}

private fun DrawScope.analogue(now: LocalTime, seconds: Boolean, ink: Ink) {
    val r = size.minDimension / 2
    fun at(turn: Float, length: Float) = center + Offset(sin(turn * 2 * PI.toFloat()), -cos(turn * 2 * PI.toFloat())) * (r * length)
    val white = ink.main(Color.White)
    drawCircle(ink.fixed(Color(0xFF17171B)), r)
    drawCircle(ink.fixed(Color(0xFF55555E)), r - 1.5f, style = Stroke(3f))
    for (i in 0 until 60) {
        val hour = i % 5 == 0
        drawLine(if (hour) white else ink.fixed(Color(0xFF6A6A74)), at(i / 60f, if (hour) .8f else .88f), at(i / 60f, .93f), if (hour) r * .035f else r * .014f, StrokeCap.Round)
    }
    val minute = (now.minute + if (seconds) now.second / 60f else 0f) / 60f
    drawLine(white, at((now.hour % 12 + now.minute / 60f) / 12f + .5f, .1f), at((now.hour % 12 + now.minute / 60f) / 12f, .5f), r * .075f, StrokeCap.Round)
    drawLine(white, at(minute + .5f, .1f), at(minute, .76f), r * .045f, StrokeCap.Round)
    val accent = ink.fixed(Color(0xFFFF8A3D))
    if (seconds) drawLine(accent, at(now.second / 60f + .5f, .18f), at(now.second / 60f, .84f), r * .018f, StrokeCap.Round)
    drawCircle(accent, r * .055f)
}

/** Top, top right, bottom right, bottom, bottom left, top left, middle. */
private val SEGMENTS = listOf("1111110", "0110000", "1101101", "1111001", "0110011", "1011011", "1011111", "1110000", "1111111", "1111011")

private fun DrawScope.segments(c: Char, x: Float, w: Float, on: Color, off: Color) {
    if (!c.isDigit()) return colon(x, w, on, round = false)
    val t = size.height * .1f
    val top = size.height * .04f
    val bottom = size.height - top
    val middle = size.height / 2
    val gap = t * .12f
    fun bar(a: Offset, b: Offset, lit: Boolean) {
        val along = (b - a) / (b - a).getDistance()
        val across = Offset(-along.y, along.x) * (t / 2)
        val (from, to) = a + along * gap to b - along * gap
        drawPath(Path().apply {
            moveTo(from.x, from.y)
            for (p in listOf(from + along * (t / 2) + across, to - along * (t / 2) + across, to, to - along * (t / 2) - across, from + along * (t / 2) - across)) lineTo(p.x, p.y)
            close()
        }, if (lit) on else off)
    }
    val (l, r) = x + t / 2 to x + w - t / 2
    val (u, d) = top + t / 2 to bottom - t / 2
    val ends = listOf(
        Offset(l, u) to Offset(r, u), Offset(r, u) to Offset(r, middle), Offset(r, middle) to Offset(r, d), Offset(l, d) to Offset(r, d),
        Offset(l, middle) to Offset(l, d), Offset(l, u) to Offset(l, middle), Offset(l, middle) to Offset(r, middle),
    )
    val lit = SEGMENTS[c - '0']
    for (want in listOf('0', '1')) ends.forEachIndexed { i, (a, b) -> if (lit[i] == want) bar(a, b, want == '1') }
}

/** Seven rows of five dots for each digit, a row in each number. */
private val DOT_DIGITS = listOf(
    listOf(14, 17, 17, 17, 17, 17, 14), listOf(4, 12, 4, 4, 4, 4, 14), listOf(14, 17, 1, 2, 4, 8, 31), listOf(31, 2, 4, 2, 1, 17, 14), listOf(2, 6, 10, 18, 31, 2, 2),
    listOf(31, 16, 30, 1, 1, 17, 14), listOf(6, 8, 16, 30, 17, 17, 14), listOf(31, 1, 2, 4, 8, 8, 8), listOf(14, 17, 17, 14, 17, 17, 14), listOf(14, 17, 17, 15, 1, 2, 12),
)

private fun DrawScope.dots(c: Char, x: Float, w: Float, on: Color, off: Color) {
    val step = size.height / 7
    if (!c.isDigit()) {
        for (row in listOf(2, 4)) drawCircle(on, step * .42f, Offset(x + w / 2, (row + .5f) * step))
        return
    }
    val across = w / 5
    for (row in 0 until 7) for (col in 0 until 5) {
        drawCircle(if (DOT_DIGITS[c - '0'][row] shr (4 - col) and 1 == 1) on else off, step * .42f, Offset(x + (col + .5f) * across, (row + .5f) * step))
    }
}

/** As on an old games console: square pixels, lit from the top, with a hard shadow. */
private fun DrawScope.pixels(c: Char, x: Float, w: Float, ink: Ink) {
    val px = size.height / 7.5f
    val rows = if (c.isDigit()) DOT_DIGITS[c - '0'] else listOf(0, 0, 1, 0, 1, 0, 0)
    val wide = if (c.isDigit()) 5 else 1
    val main = ink.main(Color(0xFFFFD23F))
    val colours = listOf(lerp(main, ink.fixed(Color.White), .55f), main, lerp(main, ink.fixed(Color(0xFFE8402A)), .55f))
    val shadow = ink.fixed(Color(0xFF3B2FA8))
    for (under in listOf(true, false)) rows.forEachIndexed { row, bits ->
        for (col in 0 until wide) if (bits shr (wide - 1 - col) and 1 == 1) {
            val at = Offset(x + col * px, row * px) + if (under) Offset(px / 2, px / 2) else Offset.Zero
            // A hair larger, or lines show between them.
            drawRect(if (under) shadow else colours[if (row < 2) 0 else if (row < 5) 1 else 2], at, Size(px + .6f, px + .6f))
        }
    }
}

private fun DrawScope.nixie(measurer: TextMeasurer, c: Char, x: Float, w: Float, ink: Ink) {
    val glow = ink.main(Color(0xFFFF7A1A))
    if (!c.isDigit()) return colon(x, w, glow, radius = size.height * .03f)
    val h = size.height
    val tube = CornerRadius(w * .46f)
    drawRoundRect(Brush.radialGradient(listOf(glow.copy(alpha = .28f), glow.copy(alpha = .05f)), Offset(x + w / 2, h / 2), h * .55f), Offset(x, 0f), Size(w, h * .94f), tube)
    drawRoundRect(ink.fixed(Color(0xFF6B5A50)), Offset(x + 1, 1f), Size(w - 2, h * .94f - 2), tube, style = Stroke(2f))
    drawRoundRect(ink.fixed(Color(0xFF3A2A20)), Offset(x + w * .12f, h * .9f), Size(w * .76f, h * .1f), CornerRadius(h * .02f))
    val at = Offset(x + w / 2, h * .48f)
    glyph(measurer, "$c", at, h * .66f, glow, Inter, FontWeight.Light, Shadow(glow, blurRadius = h * .12f))
    glyph(measurer, "$c", at, h * .66f, lerp(glow, Color.White, .45f), Inter, FontWeight.Light, Shadow(glow, blurRadius = h * .03f))
}

/** Each digit as eight, four, two and one, from the top, with the digit itself underneath. */
private fun DrawScope.binary(measurer: TextMeasurer, c: Char, x: Float, w: Float, ink: Ink) {
    if (!c.isDigit()) return
    val step = size.height * .205f
    val on = ink.main(Color(0xFF4CC9F0))
    for (row in 0 until 4) {
        val lit = (c - '0') shr (3 - row) and 1 == 1
        val at = Offset(x + w / 2, step * (row + .5f))
        if (lit) drawCircle(on.copy(alpha = .25f), step * .48f, at)
        drawCircle(if (lit) on else ink.fixed(Color(0xFF22262B)), step * .38f, at)
    }
    glyph(measurer, "$c", Offset(x + w / 2, size.height * .92f), size.height * .13f, ink.fixed(Color(0xFF9E9E9E)), Inter, FontWeight.Medium)
}

private fun DrawScope.rings(measurer: TextMeasurer, now: LocalTime, time: String, seconds: Boolean, ink: Ink) {
    val w = size.height * .065f
    val rings = listOfNotNull(
        ink.main(Color(0xFFFF375F)) to (now.hour % 12 + now.minute / 60f) / 12f,
        ink.main(Color(0xFF30D158)) to now.minute / 60f,
        if (seconds) ink.main(Color(0xFF40C8E0)) to now.second / 60f else null,
    )
    rings.forEachIndexed { i, (colour, part) ->
        val inset = w / 2 + i * w * 1.3f
        val (at, box) = Offset(inset, inset) to Size(size.width - 2 * inset, size.height - 2 * inset)
        drawArc(colour.copy(alpha = .2f), 0f, 360f, false, at, box, style = Stroke(w))
        drawArc(colour, -90f, (360 * part).coerceAtLeast(.5f), false, at, box, style = Stroke(w, cap = StrokeCap.Round))
    }
    glyph(measurer, time, center, size.height * if (seconds) .165f else .24f, ink.fixed(Color.White), Inter, FontWeight.SemiBold)
}

private fun DrawScope.wordGrid(measurer: TextMeasurer, now: LocalTime, ink: Ink) {
    val lit = litWords(now)
    val rowStep = size.height / WORD_GRID.size
    val colStep = size.width * .94f / 11
    val (on, off) = ink.main(Color.White) to ink.fixed(Color(0xFF3A3A42))
    WORD_GRID.forEachIndexed { row, letters ->
        letters.forEachIndexed { col, c ->
            val shines = lit.any { (r, from, n) -> r == row && col in from until from + n }
            glyph(measurer, "$c", Offset((col + .5f) * colStep, (row + .5f) * rowStep), rowStep * .92f, if (shines) on else off, Inter, if (shines) FontWeight.Bold else FontWeight.Medium)
        }
    }
    // The minutes since.
    for (i in 0 until 4) drawCircle(if (i < now.minute % 5) on else off, rowStep * .16f, Offset(size.width * .98f, size.height * (.32f + i * .12f)))
}
