package com.homedeck.ui.clock

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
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
import androidx.compose.ui.graphics.drawscope.translate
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
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homedeck.R
import com.homedeck.settings.ClockStyle
import com.homedeck.ui.Inter
import com.homedeck.ui.NightPalette
import com.homedeck.ui.Palette
import kotlinx.coroutines.delay
import java.time.LocalTime
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val Chunky = FontFamily(Font(R.font.lilita_one, FontWeight.Bold))
private val Pixels = FontFamily(Font(R.font.pixel_operator))
private val CHUNKY_COLOURS = listOf(Color(0xFFFF6B5E), Color(0xFFFFC93C), Color(0xFF3DDBB0), Color(0xFF5B9DFF), Color(0xFFFF8AD0), Color(0xFFA98BFF))

/** Small when only as high as a line of digits, so they get more where nothing is below the clock. */
internal val TALL = setOf(ClockStyle.ORBIT, ClockStyle.DOT_RING, ClockStyle.ONE_HAND, ClockStyle.ANALOGUE, ClockStyle.RINGS, ClockStyle.WORD_GRID, ClockStyle.BINARY)

/** Styles that say morning or afternoon themselves, or leave it out. */
internal val WITHOUT_AM_PM = setOf(ClockStyle.ANALOGUE, ClockStyle.WORDS, ClockStyle.WORD_GRID, ClockStyle.ROMAN, ClockStyle.ONE_HAND)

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
    // Hands move with a small bounce.
    val tick = if (animate) spring<Float>(.42f, 380f) else snap()
    val minutes by animateFloatAsState(now.hour * 60f + now.minute, tick, label = "minutes")
    val second by animateFloatAsState(now.toSecondOfDay().toFloat(), tick, label = "seconds")
    val secs = if (seconds) second else null
    when (style) {
        ClockStyle.PLAIN -> Unit
        ClockStyle.FLIP -> {
            val measurer = rememberTextMeasurer(32)
            Digits(time, .68f, .18f, .05f, high, maxWidth, drawn, animate) { old, c, t, x, w -> flip(measurer, old, c, t, x, w, ink) }
        }
        ClockStyle.ANALOGUE -> Canvas(drawn.size(high)) { analogue(minutes, secs, ink) }
        ClockStyle.SEGMENTS -> Digits(time, .56f, .2f, .09f, high, maxWidth, drawn, animate) { old, c, t, x, w -> segments(old, c, t, x, w, ink.main(Color(0xFFFF3B30)), ink.fixed(Color(0xFF241210))) }
        ClockStyle.DOTS -> Digits(time, .66f, .2f, .1f, high, maxWidth, drawn, animate) { old, c, t, x, w -> dots(old, c, t, x, w, ink.main(Color(0xFFFFB43A)), ink.fixed(Color(0xFF221C14))) }
        // Five pixels wide and seven high, and one of each for the shadow.
        ClockStyle.PIXEL -> Digits(time, 5 / 7.5f, 1 / 7.5f, 1 / 7.5f, high, maxWidth, drawn, animate) { old, c, t, x, _ ->
            val main = ink.main(Color(0xFFFFD23F))
            pixels(old, c, t, x, listOf(lerp(main, ink.fixed(Color.White), .55f), main, lerp(main, ink.fixed(Color(0xFFE8402A)), .55f)), ink.fixed(Color(0xFF3B2FA8)))
        }
        ClockStyle.GREEN_SCREEN -> Box(drawn.clip(RoundedCornerShape(8.dp)).background(ink.fixed(Color(0xFF9BBC0F))).padding(high * .1f)) {
            Digits(time, 5 / 7.5f, 1 / 7.5f, 1 / 7.5f, high * .8f, maxWidth - high * .2f, Modifier, animate) { old, c, t, x, _ -> pixels(old, c, t, x, listOf(Color(0xFF0F380F)), ink.fixed(Color(0xFF7E9E10))) }
        }
        ClockStyle.ARCADE -> Row(drawn, Arrangement.spacedBy(high * .14f), Alignment.CenterVertically) {
            val colour = ink.main(Color(0xFF3BFF6B))
            val small = high * if (seconds) .3f else .5f
            val invaders = listOf(ink.fixed(Color(0xFFFF4FD8)), ink.fixed(Color(0xFF4CC9F0)))
            Canvas(Modifier.size(small * 11 / 8f, small)) { invader(invaders[0]) }
            Digits(time, 5 / 7.5f, 1 / 7.5f, 1 / 7.5f, high * .8f, maxWidth - small * 2.75f - high * .28f, Modifier, animate) { old, c, t, x, _ -> pixels(old, c, t, x, listOf(colour), null) }
            Canvas(Modifier.size(small * 11 / 8f, small)) { invader(invaders[1]) }
        }
        ClockStyle.BRICKS -> {
            val colours = ink.each(CHUNKY_COLOURS)
            var i = 0
            Digits(time, 5 / 7f, 1 / 7f, 1 / 7f, high, maxWidth, drawn, animate) { old, c, t, x, _ ->
                if (x == 0f) i = 0
                bricks(old, c, t, x, colours[i++ % colours.size])
            }
        }
        ClockStyle.DIGITAL_WATCH -> Box(drawn.clip(RoundedCornerShape(12.dp)).background(ink.fixed(Color(0xFFB9C4A7))).border(3.dp, ink.fixed(Color(0xFF6D7466)), RoundedCornerShape(12.dp)).padding(horizontal = high * .16f, vertical = high * .1f)) {
            Digits(time, .54f, .18f, .09f, high * .8f, maxWidth - high * .32f, Modifier, animate) { old, c, t, x, w -> segments(old, c, t, x, w, Color(0xFF1B211A), ink.fixed(Color(0xFFABB69A))) }
        }
        ClockStyle.DRUMS -> {
            val measurer = rememberTextMeasurer(32)
            Digits(time, .6f, .16f, .04f, high, maxWidth, drawn, animate) { old, c, t, x, w -> drum(measurer, old, c, t, x, w, ink) }
        }
        ClockStyle.DICE -> Digits(time, .78f, .16f, .07f, high, maxWidth, drawn, animate, 800) { old, c, t, x, w -> die(old, c, t, x, w, ink) }
        ClockStyle.SYNTHWAVE -> {
            val measurer = rememberTextMeasurer(8)
            val change = rememberChange(time, animate, 500, LinearEasing)
            Canvas(drawn.size(minOf(high * if (seconds) 4.2f else 3.4f, maxWidth), high)) { synthwave(measurer, if (change.turn.value < .5f) change.from else change.to, change.turn.value, ink) }
        }
        ClockStyle.ORBIT -> {
            val measurer = rememberTextMeasurer(8)
            Canvas(drawn.size(high)) { orbit(measurer, minutes, secs, time.split(':').take(2).joinToString(":"), ink) }
        }
        ClockStyle.BARS -> {
            val measurer = rememberTextMeasurer(8)
            Canvas(drawn.size(high * 3.2f, high)) { bars(measurer, minutes, secs, time, ink) }
        }
        ClockStyle.ROMAN -> {
            val measurer = rememberTextMeasurer(8)
            val text = roman((now.hour + 11) % 12 + 1) + if (now.minute == 0) "" else " · ${roman(now.minute)}"
            val change = rememberChange(text, animate, 700)
            Canvas(drawn.size(minOf(high * 3.8f, maxWidth), high)) {
                val t = change.turn.value
                for ((words, part) in listOf(change.from to 1 - t, change.to to t)) if (part > 0f) glyph(measurer, words, center, size.height * .7f, ink.main(Color(0xFFE9CF9A)).copy(alpha = part), FontFamily.Serif, fit = true)
            }
        }
        ClockStyle.NIXIE -> {
            val measurer = rememberTextMeasurer(32)
            Digits(time, .58f, .16f, .06f, high, maxWidth, drawn, animate) { old, c, t, x, w -> nixie(measurer, old, c, t, x, w, ink) }
        }
        ClockStyle.BINARY -> {
            val measurer = rememberTextMeasurer(16)
            Digits(time.replace(":", " "), .3f, .16f, .06f, high, maxWidth, drawn, animate) { old, c, t, x, w -> binary(measurer, old, c, t, x, w, ink) }
        }
        ClockStyle.RINGS -> {
            val measurer = rememberTextMeasurer(8)
            Canvas(drawn.size(high)) { rings(measurer, minutes, secs, time.split(':').take(2).joinToString(":"), ink) }
        }
        ClockStyle.WORD_GRID -> {
            val measurer = rememberTextMeasurer(64)
            val change = rememberChange(now.withSecond(0).withNano(0), animate, 900)
            Canvas(drawn.size(high * 1.75f, high)) { wordGrid(measurer, change.from, change.to, change.turn.value, ink) }
        }
        ClockStyle.WORDS -> Column(said, horizontalAlignment = Alignment.CenterHorizontally) {
            val (hour, minute) = timeInWords(now)
            val size = height.value * .4f
            val text = TextStyle(fontFamily = Inter, fontSize = size.sp, lineHeight = (size * 1.15f).sp)
            val turn: AnimatedContentTransitionScope<String>.() -> ContentTransform = { if (animate) ContentTransform(GLIDE.targetContentEnter, GLIDE.initialContentExit, sizeTransform = SizeTransform(clip = false)) else EnterTransition.None togetherWith ExitTransition.None }
            AnimatedContent(hour, transitionSpec = turn, contentAlignment = Alignment.Center, label = "hour") { Text(it, color = ink.main(Color.White), style = text.copy(fontWeight = FontWeight.Bold), maxLines = 1) }
            AnimatedContent(minute, transitionSpec = turn, contentAlignment = Alignment.Center, label = "minute") { Text(it, color = ink.main(Color(0xFF9CC7FF)), style = text.copy(fontWeight = FontWeight.Light), maxLines = 1) }
        }
        ClockStyle.BUBBLE -> Box(said) {
            val size = height.value * .9f
            val colours = ink.each(CHUNKY_COLOURS)
            // The same digits lower down and darker, as on the game wheel's buttons.
            for (under in listOf(true, false)) Letters(time, animate, Modifier.offset(y = if (under) height * .045f else 0.dp), POP) { i, c ->
                val colour = colours[i % colours.size]
                Text("$c", color = if (under) lerp(colour, Color.Black, .5f) else colour, fontFamily = Chunky, fontSize = size.sp, maxLines = 1)
            }
        }
        ClockStyle.NEON -> Box(said) {
            val colour = ink.main(Color(0xFFFF4FD8))
            val size = height.value * .8f
            for (blur in listOf(48f, 14f)) Letters(time, animate, change = FLICKER) { _, c ->
                Text("$c", color = colour, maxLines = 1, style = TextStyle(fontFamily = Chunky, fontSize = size.sp, drawStyle = Stroke(5f, join = StrokeJoin.Round), shadow = Shadow(colour, blurRadius = blur)))
            }
            Letters(time, animate, change = FLICKER) { _, c -> Text("$c", color = lerp(colour, Color.White, if (chosen == null) .75f else .6f).copy(alpha = colour.alpha * .9f), maxLines = 1, style = TextStyle(fontFamily = Chunky, fontSize = size.sp, drawStyle = Stroke(2f, join = StrokeJoin.Round))) }
        }
        ClockStyle.GLASS -> Row(drawn, Arrangement.spacedBy(high * .07f)) {
            val edge = ink.fixed(Color(0xFFB9C6E4))
            time.split(':').forEach { part ->
                Box(
                    Modifier.size(high * if (seconds) 1.12f else 1.3f, high).clip(RoundedCornerShape(high * .2f))
                        .background(Brush.linearGradient(listOf(edge.copy(alpha = .3f), edge.copy(alpha = .08f))))
                        .border(1.5.dp, Brush.linearGradient(listOf(edge.copy(alpha = .7f), edge.copy(alpha = .1f))), RoundedCornerShape(high * .2f)),
                    Alignment.Center,
                ) { Letters(part, animate, change = GLIDE) { _, c -> Text("$c", color = ink.main(Color.White), fontFamily = Inter, fontWeight = FontWeight.Medium, fontSize = (high.value * .66f).sp, maxLines = 1) } }
            }
        }
        ClockStyle.PILLS -> Row(drawn, Arrangement.spacedBy(high * .06f)) {
            val colours = ink.each(listOf(Color(0xFFBFD7FF), Color(0xFFFFD0BA), Color(0xFFC9F2D9)))
            time.split(':').forEachIndexed { i, part ->
                Box(Modifier.size(high * if (seconds) 1.16f else 1.5f, high).clip(CircleShape).background(colours[i]), Alignment.Center) {
                    Letters(part, animate, change = POP) { _, c -> Text("$c", color = Color(0xFF17171F), fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = (high.value * .6f).sp, maxLines = 1) }
                }
            }
        }
        ClockStyle.HAIRLINE -> Letters(time, animate, said, GLIDE) { _, c -> Text(
            "$c", color = ink.main(Color.White), maxLines = 1,
            style = TextStyle(fontFamily = FontFamily(Typeface.create("sans-serif-thin", Typeface.NORMAL)), fontSize = (height.value * .95f).sp),
        ) }
        ClockStyle.NARROW -> Letters(time, animate, said, GLIDE) { _, c -> Text(
            "$c", color = ink.main(Color(0xFFF4F1EA)), maxLines = 1,
            style = TextStyle(fontFamily = FontFamily(Typeface.create("sans-serif-condensed", Typeface.BOLD)), fontSize = height.value.sp, lineHeight = (height.value * 1.1f).sp, textGeometricTransform = TextGeometricTransform(.72f)),
        ) }
        ClockStyle.DOT_RING -> {
            val measurer = rememberTextMeasurer(8)
            Canvas(drawn.size(high)) { dotRing(measurer, minutes, secs, time.split(':').take(2).joinToString(":"), ink) }
        }
        ClockStyle.ONE_HAND -> {
            val measurer = rememberTextMeasurer(16)
            Canvas(drawn.size(high)) { oneHand(measurer, minutes, ink) }
        }
        ClockStyle.SUNSET -> Letters(time, animate, said, GLIDE) { _, c -> Text(
            "$c", maxLines = 1,
            style = TextStyle(
                Brush.verticalGradient(.22f to ink.main(Color(0xFFFFD36E)), .5f to ink.main(Color(0xFFFF7A59)), .8f to ink.main(Color(0xFF9B4DFF))),
                fontFamily = Inter, fontWeight = FontWeight.Bold, fontSize = (height.value * .86f).sp,
            ),
        ) }
        ClockStyle.STICKER -> Box(said) {
            val text = TextStyle(fontFamily = Chunky, fontSize = (height.value * .84f).sp)
            fun line(width: Float) = text.copy(drawStyle = Stroke(width, join = StrokeJoin.Round))
            Letters(time, animate, change = SLAP) { _, c -> Text("$c", color = ink.fixed(Color.White), style = line(26f), maxLines = 1) }
            Letters(time, animate, change = SLAP) { _, c -> Text("$c", color = ink.fixed(Color(0xFF1B1B2A)), style = line(12f), maxLines = 1) }
            Letters(time, animate, change = SLAP) { _, c -> Text("$c", color = ink.main(Color(0xFFFF6B5E)), style = text, maxLines = 1) }
        }
        ClockStyle.GLITCH -> {
            // Worse for a moment whenever the time changes.
            val change = rememberChange(time, animate, if (seconds) 220 else 600, LinearEasing)
            Box(said.drawWithContent {
            // Bands of the picture slip sideways, others each minute.
            val slips = listOf(0f, 7f, 0f, -9f, 0f, 5f, 0f)
            val t = change.turn.value
            val worse = if (t >= 1f) 1f else 1 + 7 * (1 - t)
            slips.indices.forEach { i ->
                clipRect(-40f, size.height * i / slips.size, size.width + 40f, size.height * (i + 1) / slips.size) {
                    translate(worse * slips[(i + now.minute + if (t >= 1f) 0 else (t * 9).toInt() * 3) % slips.size]) { this@drawWithContent.drawContent() }
                }
            }
        }) {
            val text = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Bold, fontSize = (height.value * .84f).sp)
            Text(if (change.turn.value < .4f) change.from else change.to, Modifier.offset(x = (-4).dp), color = ink.fixed(Color(0xFF00E5FF)).copy(alpha = .8f), style = text, maxLines = 1)
            Text(if (change.turn.value < .4f) change.from else change.to, Modifier.offset(x = 4.dp), color = ink.fixed(Color(0xFFFF2E63)).copy(alpha = .8f), style = text, maxLines = 1)
            Text(if (change.turn.value < .4f) change.from else change.to, color = ink.main(Color.White), style = text, maxLines = 1)
        }
        }
        ClockStyle.FILLING -> Box(said) {
            val text = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Black, fontSize = (height.value * .84f).sp)
            val colour = ink.main(Color(0xFF38BDF8))
            val part = (now.minute + now.second / 60f) / 60f
            // Full on the hour. The digits themselves take the middle of the line's height.
            Letters(time, animate, Modifier.drawWithContent { clipRect(top = size.height * (.77f - .55f * part)) { this@drawWithContent.drawContent() } }, GLIDE) { _, c -> Text("$c", color = colour, style = text, maxLines = 1) }
            Letters(time, animate, change = GLIDE) { _, c -> Text("$c", color = lerp(colour, Color.White, .35f), style = text.copy(drawStyle = Stroke(3f, join = StrokeJoin.Round)), maxLines = 1) }
        }
        ClockStyle.HANDWRITTEN -> Letters(time, animate, said, WRITE) { _, c -> Text("$c", color = ink.main(Color(0xFFF5F0E6)), fontFamily = FontFamily.Cursive, fontWeight = FontWeight.Bold, fontSize = (height.value * .84f).sp, maxLines = 1) }
        ClockStyle.OUTLINE -> Letters(time, animate, said, GLIDE) { _, c -> Text(
            "$c", color = ink.main(Color.White), maxLines = 1,
            style = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Black, fontSize = (height.value * .82f).sp, drawStyle = Stroke(4f, join = StrokeJoin.Round)),
        ) }
        ClockStyle.DUO -> Row(said) {
            val parts = time.split(':')
            val colours = listOf(ink.main(Color.White), ink.main(Color(0xFFFF8A3D)), ink.fixed(Color(0xFF9E9E9E)))
            parts.forEachIndexed { i, part ->
                Letters(part, animate, Modifier.padding(start = if (i == 0) 0.dp else height * .07f), GLIDE) { _, c ->
                    Text("$c", color = colours[i], maxLines = 1, fontFamily = Inter, fontWeight = if (i == 0) FontWeight.Bold else FontWeight.Light, fontSize = (height.value * if (i < 2) .86f else .5f).sp)
                }
            }
        }
        ClockStyle.TERMINAL -> Row(said, verticalAlignment = Alignment.CenterVertically) {
            val colour = ink.main(Color(0xFF4AF626))
            val size = height.value * if (seconds) .56f else .7f
            val text = TextStyle(fontFamily = FontFamily.Monospace, fontSize = size.sp, shadow = Shadow(colour, blurRadius = 12f))
            Text(">", Modifier.padding(end = height * .12f), color = lerp(colour, Color.Black, .45f), style = text, maxLines = 1)
            // Takes back what has changed, and types it again.
            var typed by remember { mutableStateOf(time) }
            LaunchedEffect(time) {
                if (animate) {
                    val same = time.commonPrefixWith(typed).length
                    while (typed.length > same) { typed = typed.dropLast(1); delay(70) }
                    while (typed.length < time.length) { delay(90); typed = time.take(typed.length + 1) }
                }
                typed = time
            }
            Box {
                for (full in listOf(true, false)) Row(if (full) Modifier.alpha(0f) else Modifier, verticalAlignment = Alignment.CenterVertically) {
                    Text(if (full) time else typed, color = colour, style = text, maxLines = 1)
                    Box(Modifier.padding(start = 8.dp).size((size * .5f).dp, (size * .8f).dp).background(colour))
                }
            }
        }
        ClockStyle.HANDHELD -> Column(
            said.padding(vertical = height * .04f).clip(RoundedCornerShape(10.dp)).background(ink.fixed(Color(0xFF30BAF3))).padding(5.dp).clip(RoundedCornerShape(6.dp))
                .background(ink.fixed(Color(0xFFF4F4F4))).width(height * if (seconds) 3.1f else 2.3f),
            Arrangement.Top, Alignment.CenterHorizontally,
        ) {
            Box(Modifier.fillMaxWidth().height(height * .1f).background(ink.main(Color(0xFF30BAF3))))
            Letters(time, animate, Modifier.height(height * .74f).clipToBounds(), JUMPS) { _, c ->
                Text("$c", color = ink.fixed(Color(0xFF1B1B1F)), fontFamily = Pixels, fontSize = (height.value * .8f).sp, lineHeight = (height.value * .74f).sp, maxLines = 1)
            }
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

/** What was shown, what is now, and how far the change between them has come, 0 to 1. */
private class Change<T>(first: T) {
    var from by mutableStateOf(first)
    var to by mutableStateOf(first)
    val turn = Animatable(1f)
}

@Composable
private fun <T> rememberChange(now: T, animate: Boolean, ms: Int = 500, easing: Easing = FastOutSlowInEasing): Change<T> {
    val change = remember { Change(now) }
    LaunchedEffect(now) {
        if (now == change.to) return@LaunchedEffect
        if (animate) change.turn.snapTo(0f)
        change.from = change.to
        change.to = now
        if (animate) change.turn.animateTo(1f, tween(ms, easing = easing))
    }
    return change
}

/**
 * A row of characters, each [digit] of the height wide and a colon or space [colon], with [gap] between them. [draw] gets
 * the old and the new character, how far the change is, and the place and width. One that stays the same is done: 1.
 */
@Composable
private fun Digits(time: String, digit: Float, colon: Float, gap: Float, height: Dp, maxWidth: Dp, modifier: Modifier, animate: Boolean, ms: Int = 500, easing: Easing = FastOutSlowInEasing, draw: DrawScope.(Char, Char, Float, Float, Float) -> Unit) {
    val change = rememberChange(time, animate, ms, easing)
    fun wide(c: Char) = if (c.isDigit()) digit else colon
    val units = change.to.sumOf { wide(it).toDouble() }.toFloat() + gap * (change.to.length - 1)
    val h = minOf(height, maxWidth / units)
    Canvas(modifier.size(h * units, h)) {
        var x = 0f
        val turn = change.turn.value
        change.to.forEachIndexed { i, c ->
            val w = wide(c) * size.height
            val old = change.from.takeIf { it.length == change.to.length }?.get(i) ?: c
            draw(old, c, if (old == c) 1f else turn, x, w)
            x += w + gap * size.height
        }
    }
}

/** The time as text, each character changing on its own. */
@Composable
private fun Letters(time: String, animate: Boolean, modifier: Modifier = Modifier, change: ContentTransform, letter: @Composable (Int, Char) -> Unit) {
    Row(modifier) {
        time.forEachIndexed { i, c ->
            if (!animate) letter(i, c)
            else AnimatedContent(c, transitionSpec = { ContentTransform(change.targetContentEnter, change.initialContentExit, sizeTransform = SizeTransform(clip = false)) }, label = "digit") { letter(i, it) }
        }
    }
}

private val GLIDE = (slideInVertically(tween(450)) { it / 3 } + fadeIn(tween(350, 80))) togetherWith (slideOutVertically(tween(450)) { -it / 3 } + fadeOut(tween(250)))
private val POP = (scaleIn(spring(.38f, 420f), 0f) + fadeIn(tween(80))) togetherWith (scaleOut(tween(140), .4f) + fadeOut(tween(140)))
private val SLAP = (scaleIn(spring(.5f, 700f), 1.9f) + fadeIn(tween(120))) togetherWith fadeOut(tween(160, 60))
/** A tube that takes a few tries to light. */
private val FLICKER = fadeIn(keyframes { durationMillis = 700; 0f at 0; 1f at 70; .1f at 130; .9f at 230; .25f at 300; 1f at 420; .6f at 480; 1f at 700 }) togetherWith fadeOut(tween(60))
/** In jumps, as on a slow little screen. */
private val STEPS = Easing { (it * 6).toInt() / 6f }
private val JUMPS = slideInVertically(tween(420, easing = STEPS)) { it } togetherWith slideOutVertically(tween(420, easing = STEPS)) { -it }
private val WRITE = wipe(450) togetherWith fadeOut(tween(200))
private fun wipe(ms: Int) = expandHorizontally(tween(ms, 120), Alignment.Start, clip = true) { 0 }

private fun DrawScope.glyph(measurer: TextMeasurer, text: String, centre: Offset, px: Float, colour: Color, family: FontFamily, weight: FontWeight = FontWeight.Normal, shadow: Shadow? = null, fit: Boolean = false) {
    fun laid(px: Float) = measurer.measure(text, TextStyle(colour, px.toSp(), weight, fontFamily = family, shadow = shadow), maxLines = 1, softWrap = false)
    val asked = laid(px)
    val laid = if (fit && asked.size.width > size.width) laid(px * size.width / asked.size.width * .98f) else asked
    drawText(laid, topLeft = centre - Offset(laid.size.width / 2f, laid.size.height / 2f))
}

private fun DrawScope.colon(x: Float, w: Float, colour: Color, round: Boolean = true, radius: Float = size.height * .045f) {
    for (y in listOf(.34f, .66f)) {
        val c = Offset(x + w / 2, size.height * y)
        if (round) drawCircle(colour, radius, c) else drawRect(colour, c - Offset(radius, radius), Size(radius * 2, radius * 2))
    }
}

private fun DrawScope.flip(measurer: TextMeasurer, old: Char, c: Char, t: Float, x: Float, w: Float, ink: Ink) {
    val colour = ink.main(Color(0xFFF2F0EA))
    if (!c.isDigit()) return colon(x, w, colour)
    val middle = size.height / 2
    fun half(digit: Char, top: Boolean, squash: Float = 1f) = withTransform({ scale(1f, squash, Offset(x, middle)) }) {
        clipRect(x, if (top) 0f else middle, x + w, if (top) middle else size.height) {
            drawRoundRect(ink.fixed(if (top) Color(0xFF2F2F35) else Color(0xFF26262B)), Offset(x, 0f), Size(w, size.height), CornerRadius(size.height * .07f))
            glyph(measurer, "$digit", Offset(x + w / 2, middle), size.height * .88f, colour, Inter, FontWeight.Bold)
        }
    }
    half(c, true)
    half(old, false)
    if (t < .5f) half(old, true, 1 - 2 * t) else half(c, false, 2 * t - 1)
    drawLine(Color.Black, Offset(x, middle), Offset(x + w, middle), size.height * .014f)
}

private fun DrawScope.analogue(minutes: Float, secs: Float?, ink: Ink) {
    val r = size.minDimension / 2
    fun at(turn: Float, length: Float) = center + Offset(sin(turn * 2 * PI.toFloat()), -cos(turn * 2 * PI.toFloat())) * (r * length)
    val white = ink.main(Color.White)
    drawCircle(ink.fixed(Color(0xFF17171B)), r)
    drawCircle(ink.fixed(Color(0xFF55555E)), r - 1.5f, style = Stroke(3f))
    for (i in 0 until 60) {
        val hour = i % 5 == 0
        drawLine(if (hour) white else ink.fixed(Color(0xFF6A6A74)), at(i / 60f, if (hour) .8f else .88f), at(i / 60f, .93f), if (hour) r * .035f else r * .014f, StrokeCap.Round)
    }
    val minute = (minutes + (secs ?: 0f) % 60 / 60) / 60
    drawLine(white, at(minutes / 720 + .5f, .1f), at(minutes / 720, .5f), r * .075f, StrokeCap.Round)
    drawLine(white, at(minute + .5f, .1f), at(minute, .76f), r * .045f, StrokeCap.Round)
    val accent = ink.fixed(Color(0xFFFF8A3D))
    if (secs != null) drawLine(accent, at(secs / 60 + .5f, .18f), at(secs / 60, .84f), r * .018f, StrokeCap.Round)
    drawCircle(accent, r * .055f)
}

/** Top, top right, bottom right, bottom, bottom left, top left, middle. */
private val SEGMENTS = listOf("1111110", "0110000", "1101101", "1111001", "0110011", "1011011", "1011111", "1110000", "1111111", "1111011")

private fun DrawScope.segments(old: Char, c: Char, t: Float, x: Float, w: Float, on: Color, off: Color) {
    if (!c.isDigit()) return colon(x, w, on, round = false)
    val thick = size.height * .1f
    val top = size.height * .04f
    val bottom = size.height - top
    val middle = size.height / 2
    val gap = thick * .12f
    fun bar(a: Offset, b: Offset, lit: Float) {
        val along = (b - a) / (b - a).getDistance()
        val across = Offset(-along.y, along.x) * (thick / 2)
        val (from, to) = a + along * gap to b - along * gap
        drawPath(Path().apply {
            moveTo(from.x, from.y)
            for (p in listOf(from + along * (thick / 2) + across, to - along * (thick / 2) + across, to, to - along * (thick / 2) - across, from + along * (thick / 2) - across)) lineTo(p.x, p.y)
            close()
        }, lerp(off, on, lit))
    }
    val (l, r) = x + thick / 2 to x + w - thick / 2
    val (u, d) = top + thick / 2 to bottom - thick / 2
    val ends = listOf(
        Offset(l, u) to Offset(r, u), Offset(r, u) to Offset(r, middle), Offset(r, middle) to Offset(r, d), Offset(l, d) to Offset(r, d),
        Offset(l, middle) to Offset(l, d), Offset(l, u) to Offset(l, middle), Offset(l, middle) to Offset(r, middle),
    )
    fun lit(digit: Char, i: Int) = if (SEGMENTS[digit - '0'][i] == '1') 1f else 0f
    // The dark ones first, or their points would cover lit ones.
    ends.indices.map { it to lit(old, it) + (lit(c, it) - lit(old, it)) * t }.sortedBy { it.second }.forEach { (i, on) -> bar(ends[i].first, ends[i].second, on) }
}

/** Seven rows of five dots for each digit, a row in each number. */
private val DOT_DIGITS = listOf(
    listOf(14, 17, 17, 17, 17, 17, 14), listOf(4, 12, 4, 4, 4, 4, 14), listOf(14, 17, 1, 2, 4, 8, 31), listOf(31, 2, 4, 2, 1, 17, 14), listOf(2, 6, 10, 18, 31, 2, 2),
    listOf(31, 16, 30, 1, 1, 17, 14), listOf(6, 8, 16, 30, 17, 17, 14), listOf(31, 1, 2, 4, 8, 8, 8), listOf(14, 17, 17, 14, 17, 17, 14), listOf(14, 17, 17, 15, 1, 2, 12),
)

private fun DrawScope.dots(old: Char, c: Char, t: Float, x: Float, w: Float, on: Color, off: Color) {
    val step = size.height / 7
    if (!c.isDigit()) {
        for (row in listOf(2, 4)) drawCircle(on, step * .42f, Offset(x + w / 2, (row + .5f) * step))
        return
    }
    val across = w / 5
    fun lit(digit: Char, col: Int, row: Int) = (DOT_DIGITS[digit - '0'][row] shr (4 - col) and 1).toFloat()
    for (row in 0 until 7) for (col in 0 until 5) {
        // From the left, a column at a time.
        val part = (t * 1.8f - col * .2f).coerceIn(0f, 1f)
        drawCircle(lerp(off, on, lit(old, col, row) * (1 - part) + lit(c, col, row) * part), step * .42f, Offset(x + (col + .5f) * across, (row + .5f) * step))
    }
}

/** Square pixels as on an old games console: [colours] from the top down, and a hard [shadow]. */
private fun DrawScope.pixels(old: Char, c: Char, t: Float, x: Float, colours: List<Color>, shadow: Color?) {
    val px = size.height / 7.5f
    for (under in if (shadow == null) listOf(false) else listOf(true, false)) eachPixel(old, c, t) { col, row ->
        val at = Offset(x + col * px, row * px) + if (under) Offset(px / 2, px / 2) else Offset.Zero
        // A hair larger, or lines show between them.
        drawRect(if (under) shadow!! else colours[(row + 1) / 3 * colours.size / 3], at, Size(px + .6f, px + .6f))
    }
}

/** Crumbles from one into the other, a pixel here and a pixel there. */
private inline fun eachPixel(old: Char, c: Char, t: Float, draw: (Int, Int) -> Unit) {
    val wide = if (c.isDigit()) 5 else 1
    for (row in 0 until 7) for (col in 0 until wide) {
        val turned = t >= 1f || t > (row * 37 + col * 53 + 11) % 35 / 35f
        if (rowsOf(if (turned) c else old)[row] shr (wide - 1 - col) and 1 == 1) draw(col, row)
    }
}

private fun rowsOf(c: Char) = if (c.isDigit()) DOT_DIGITS[c - '0'] else listOf(0, 0, 1, 0, 1, 0, 0)

private fun DrawScope.bricks(old: Char, c: Char, t: Float, x: Float, colour: Color) {
    val px = size.height / 7
    val wide = if (c.isDigit()) 5 else 1
    fun has(digit: Char, col: Int, row: Int) = rowsOf(digit)[row] shr (wide - 1 - col) and 1 == 1
    fun brick(col: Int, y: Float, alpha: Float) {
        val at = Offset(x + col * px, y)
        drawRoundRect(lerp(colour, Color.Black, .4f), at, Size(px - 1.5f, px - 1.5f), CornerRadius(px * .12f), alpha = alpha)
        drawRoundRect(colour, at, Size(px - 1.5f, px * .86f), CornerRadius(px * .12f), alpha = alpha)
        val stud = at + Offset(px / 2, px * .43f)
        drawCircle(lerp(colour, Color.Black, .25f), px * .25f, stud + Offset(0f, px * .05f), alpha)
        drawCircle(lerp(colour, Color.White, .3f), px * .24f, stud, alpha)
    }
    for (row in 0 until 7) for (col in 0 until wide) when {
        has(c, col, row) && (t >= 1f || has(old, col, row)) -> brick(col, row * px, 1f)
        // New ones drop in, the lowest first; what isn't needed falls away.
        has(c, col, row) -> ((t * 1.7f - (6 - row) * .11f).coerceIn(0f, 1f)).let { brick(col, (row - 4 * (1 - it) * (1 - it)) * px, (it * 3).coerceAtMost(1f)) }
        t < .5f && has(old, col, row) -> brick(col, (row + 6 * t * t) * px, 1 - 2 * t)
    }
}

private val INVADER = listOf(0x104, 0x088, 0x1FC, 0x376, 0x7FF, 0x5FD, 0x505, 0x0D8)

private fun DrawScope.invader(colour: Color) {
    val px = size.height / 8
    INVADER.forEachIndexed { row, bits -> for (col in 0 until 11) if (bits shr (10 - col) and 1 == 1) drawRect(colour, Offset(col * px, row * px), Size(px + .6f, px + .6f)) }
}

/** A counter's wheel, with the digits before and after it turning out of sight. */
private fun DrawScope.drum(measurer: TextMeasurer, old: Char, c: Char, t: Float, x: Float, w: Float, ink: Ink) {
    val colour = ink.main(Color.White)
    if (!c.isDigit()) return colon(x, w, colour)
    val h = size.height
    clipRect(x, 0f, x + w, h) {
        drawRect(ink.fixed(Color(0xFF2B2B30)), Offset(x, 0f), Size(w, h))
        val rolls = if (t >= 1f) listOf((c - '0' + 9) % 10, c - '0', (c - '0' + 1) % 10) else listOf(old - '0', c - '0', (c - '0' + 1) % 10)
        rolls.forEachIndexed { i, n -> glyph(measurer, "$n", Offset(x + w / 2, h * (.5f + (i - t) * .62f)), h * .66f, colour, Inter, FontWeight.SemiBold) }
        drawRect(Brush.verticalGradient(0f to Color.Black, .24f to Color.Black.copy(alpha = .45f), .4f to Color.Transparent, .6f to Color.Transparent, .76f to Color.Black.copy(alpha = .45f), 1f to Color.Black), Offset(x, 0f), Size(w, h))
    }
}

/** Which of the nine places have a spot, in rows from the top left. Nought is a blank face. */
private val SPOTS = listOf("", "4", "08", "048", "0268", "02468", "023568", "0234568", "01235678", "012345678")

private fun DrawScope.die(old: Char, c: Char, t: Float, x: Float, w: Float, ink: Ink) {
    if (!c.isDigit()) return colon(x, w, ink.main(Color(0xFFF7F3E8)))
    val top = (size.height - w) / 2
    val face = ink.main(Color(0xFFF7F3E8))
    // Hops, turns over, and shows a few others on the way.
    val shown = if (t >= .7f) c else if (t < .25f) old else '1' + (c - '0' + (t * 10).toInt() * 5) % 6
    withTransform({
        translate(0f, -w * .22f * sin(PI.toFloat() * t))
        rotate(if (t >= 1f) 0f else 360 * t, Offset(x + w / 2, size.height / 2))
    }) {
    drawRoundRect(lerp(face, Color.Black, .45f), Offset(x, top + w * .05f), Size(w, w), CornerRadius(w * .18f))
    drawRoundRect(face, Offset(x, top), Size(w, w), CornerRadius(w * .18f))
    for (spot in SPOTS[shown - '0']) {
        val i = spot - '0'
        drawCircle(Color(0xFF1B1B2A), w * .095f, Offset(x + w * (.24f + i % 3 * .26f), top + w * (.24f + i / 3 * .26f)))
    }
    }
}

private fun DrawScope.synthwave(measurer: TextMeasurer, time: String, t: Float, ink: Ink) {
    val (w, h) = size
    val pink = ink.fixed(Color(0xFFFF3CAC))
    val sun = Offset(w / 2, h * .46f)
    val r = h * .46f
    drawCircle(Brush.verticalGradient(listOf(ink.fixed(Color(0xFFFFD54A)), pink), 0f, h * .8f), r, sun)
    for (i in 0 until 5) drawRect(Color.Black, Offset(sun.x - r, h * (.5f + i * .065f)), Size(r * 2, h * (.01f + i * .006f)))
    val ground = h * .76f
    clipRect(0f, ground, w, h) {
        drawRect(Color.Black, Offset(0f, ground), Size(w, h - ground))
        for (i in -12..12) drawLine(pink.copy(alpha = .8f), Offset(w / 2 + i * w * .045f, ground), Offset(w / 2 + i * w * .16f, h), 2f)
        for (i in 0 until 4) drawLine(pink.copy(alpha = .8f), Offset(0f, ground + (h - ground) * i * i / 9f), Offset(w, ground + (h - ground) * i * i / 9f), 2f)
    }
    val colour = ink.main(Color(0xFF7DF9FF))
    val at = Offset(w / 2, h * .46f)
    // A bad tape: it skips and doubles while the time changes.
    val skip = if (t >= 1f) 0f else 22 * sin(t * 38) * (1 - t)
    if (skip != 0f) glyph(measurer, time, at + Offset(-skip, 0f), h * .74f, pink.copy(alpha = .6f), Inter, FontWeight.Bold, fit = true)
    glyph(measurer, time, at + Offset(4f, 5f), h * .74f, ink.fixed(Color(0xFF2A0845)), Inter, FontWeight.Bold, fit = true)
    glyph(measurer, time, at + Offset(skip, 0f), h * .74f, colour, Inter, FontWeight.Bold, Shadow(colour, blurRadius = 14f), fit = true)
}

/** The hour goes round far out and the minute close in, both from the top like a clock's hands. */
private fun DrawScope.orbit(measurer: TextMeasurer, minutes: Float, secs: Float?, time: String, ink: Ink) {
    val r = size.minDimension / 2
    fun planet(turn: Float, far: Float, big: Float, colour: Color) {
        drawCircle(ink.fixed(Color(0xFF3A3A48)), r * far, style = Stroke(2f))
        val a = turn * 2 * PI.toFloat()
        val at = center + Offset(sin(a), -cos(a)) * (r * far)
        drawCircle(Brush.radialGradient(listOf(lerp(colour, Color.White, .4f), lerp(colour, Color.Black, .45f)), at - Offset(r * big * .35f, r * big * .35f), r * big * 1.6f), r * big, at)
    }
    planet(minutes / 720, .86f, .13f, ink.main(Color(0xFF5B9DFF)))
    planet(minutes / 60, .62f, .09f, ink.main(Color(0xFFFF8A3D)))
    if (secs != null) planet(secs / 60, .74f, .04f, ink.fixed(Color(0xFFD0D0DA)))
    drawCircle(Brush.radialGradient(listOf(ink.fixed(Color(0xFFFFC93C)).copy(alpha = .35f), Color.Transparent), center, r * .6f), r * .6f)
    glyph(measurer, time, center, r * .36f, ink.fixed(Color.White), Inter, FontWeight.SemiBold)
}

/** How much of the day, the hour and the minute has gone. */
private fun DrawScope.bars(measurer: TextMeasurer, minutes: Float, secs: Float?, time: String, ink: Ink) {
    val parts = time.split(':')
    val gone = listOf(minutes / 1440, minutes / 60 % 1, (secs ?: 0f) / 60 % 1)
    val colours = listOf(Color(0xFFFF6B5E), Color(0xFF3DDBB0), Color(0xFF5B9DFF)).map(ink::main)
    val row = size.height / parts.size
    val left = size.height * .62f
    parts.forEachIndexed { i, part ->
        val y = row * (i + .5f)
        val thick = row * .42f
        glyph(measurer, part, Offset(left * .42f, y), row * if (parts.size == 2) .8f else .86f, ink.fixed(Color.White), Inter, FontWeight.SemiBold)
        val wide = size.width - left
        drawRoundRect(colours[i].copy(alpha = .2f), Offset(left, y - thick / 2), Size(wide, thick), CornerRadius(thick / 2))
        drawRoundRect(colours[i], Offset(left, y - thick / 2), Size((wide * gone[i]).coerceAtLeast(thick), thick), CornerRadius(thick / 2))
    }
}

/** A dot for each minute, and a larger one further in where the hour is. */
private fun DrawScope.dotRing(measurer: TextMeasurer, minutes: Float, secs: Float?, time: String, ink: Ink) {
    val r = size.minDimension / 2
    val colour = ink.main(Color(0xFFA98BFF))
    fun at(turn: Float, far: Float) = center + Offset(sin(turn * 2 * PI.toFloat()), -cos(turn * 2 * PI.toFloat())) * (r * far)
    for (i in 0 until 60) {
        val second = secs != null && i == secs.toInt() % 60
        // The newest swells as it lights.
        val lit = (minutes % 60 - i + 1).coerceIn(0f, 1f)
        drawCircle(if (second) ink.fixed(Color.White) else lerp(ink.fixed(Color(0xFF2C2C36)), colour, lit), r * if (second) .05f else .034f + .05f * lit * (1 - lit), at(i / 60f, .95f))
    }
    for (i in 0 until 12) drawCircle(if (i == (minutes / 60).toInt() % 12) ink.fixed(Color.White) else ink.fixed(Color(0xFF2C2C36)), r * .04f, at(i / 12f, .78f))
    glyph(measurer, time, center, r * .5f, ink.fixed(Color.White), Inter, FontWeight.Medium)
}

/** Only an hour hand: each hour is split in quarters to read it by. */
private fun DrawScope.oneHand(measurer: TextMeasurer, minutes: Float, ink: Ink) {
    val r = size.minDimension / 2
    fun at(turn: Float, far: Float) = center + Offset(sin(turn * 2 * PI.toFloat()), -cos(turn * 2 * PI.toFloat())) * (r * far)
    val quiet = ink.fixed(Color(0xFF77777F))
    for (i in 0 until 48) drawLine(if (i % 4 == 0) ink.fixed(Color.White) else quiet, at(i / 48f, if (i % 4 == 0) .86f else .92f), at(i / 48f, .99f), if (i % 4 == 0) r * .02f else r * .01f)
    for (h in 1..12) glyph(measurer, "$h", at(h / 12f, .71f), r * .17f, ink.fixed(Color(0xFFC9C9D0)), Inter)
    val turn = minutes / 720
    drawLine(ink.main(Color(0xFFFF6B5E)), at(turn + .5f, .14f), at(turn, .95f), r * .035f, StrokeCap.Round)
    drawCircle(ink.main(Color(0xFFFF6B5E)), r * .07f)
}

internal fun roman(n: Int): String {
    var left = n
    return listOf(50 to "L", 40 to "XL", 10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I").joinToString("") { (worth, sign) ->
        sign.repeat(left / worth).also { left %= worth }
    }
}

private fun DrawScope.nixie(measurer: TextMeasurer, old: Char, c: Char, t: Float, x: Float, w: Float, ink: Ink) {
    val glow = ink.main(Color(0xFFFF7A1A))
    if (!c.isDigit()) return colon(x, w, glow, radius = size.height * .03f)
    val h = size.height
    val tube = CornerRadius(w * .46f)
    drawRoundRect(Brush.radialGradient(listOf(glow.copy(alpha = .28f), glow.copy(alpha = .05f)), Offset(x + w / 2, h / 2), h * .55f), Offset(x, 0f), Size(w, h * .94f), tube)
    drawRoundRect(ink.fixed(Color(0xFF6B5A50)), Offset(x + 1, 1f), Size(w - 2, h * .94f - 2), tube, style = Stroke(2f))
    drawRoundRect(ink.fixed(Color(0xFF3A2A20)), Offset(x + w * .12f, h * .9f), Size(w * .76f, h * .1f), CornerRadius(h * .02f))
    val at = Offset(x + w / 2, h * .48f)
    fun number(digit: Char, strength: Float) {
        if (strength <= 0f) return
        glyph(measurer, "$digit", at, h * .66f, glow.copy(alpha = strength), Inter, FontWeight.Light, Shadow(glow.copy(alpha = strength), blurRadius = h * .12f))
        glyph(measurer, "$digit", at, h * .66f, lerp(glow, Color.White, .45f).copy(alpha = strength), Inter, FontWeight.Light, Shadow(glow.copy(alpha = strength), blurRadius = h * .03f))
    }
    // One wire cools while the next one warms up.
    if (t < 1f) number(old, (1 - t * 1.4f).coerceAtLeast(0f))
    number(c, if (t >= 1f) 1f else (t * (.75f + .25f * sin(t * 45))).coerceIn(0f, 1f))
}

/** Each digit as eight, four, two and one, from the top, with the digit itself underneath. */
private fun DrawScope.binary(measurer: TextMeasurer, old: Char, c: Char, t: Float, x: Float, w: Float, ink: Ink) {
    if (!c.isDigit()) return
    val step = size.height * .205f
    val on = ink.main(Color(0xFF4CC9F0))
    for (row in 0 until 4) {
        fun bit(digit: Char) = if (digit.isDigit()) ((digit - '0') shr (3 - row) and 1).toFloat() else 0f
        val lit = bit(old) * (1 - t) + bit(c) * t
        val at = Offset(x + w / 2, step * (row + .5f))
        drawCircle(on.copy(alpha = .25f * lit), step * .48f, at)
        drawCircle(lerp(ink.fixed(Color(0xFF22262B)), on, lit), step * (.38f + if (t < 1f && lit > 0f) .08f * sin(PI.toFloat() * t) else 0f), at)
    }
    glyph(measurer, "${if (t < .5f) old else c}", Offset(x + w / 2, size.height * .92f), size.height * .13f, ink.fixed(Color(0xFF9E9E9E)), Inter, FontWeight.Medium)
}

private fun DrawScope.rings(measurer: TextMeasurer, minutes: Float, secs: Float?, time: String, ink: Ink) {
    val w = size.height * .065f
    val rings = listOfNotNull(
        ink.main(Color(0xFFFF375F)) to minutes / 720 % 1,
        ink.main(Color(0xFF30D158)) to minutes / 60 % 1,
        secs?.let { ink.main(Color(0xFF40C8E0)) to it / 60 % 1 },
    )
    rings.forEachIndexed { i, (colour, part) ->
        val inset = w / 2 + i * w * 1.3f
        val (at, box) = Offset(inset, inset) to Size(size.width - 2 * inset, size.height - 2 * inset)
        drawArc(colour.copy(alpha = .2f), 0f, 360f, false, at, box, style = Stroke(w))
        drawArc(colour, -90f, (360 * part).coerceAtLeast(.5f), false, at, box, style = Stroke(w, cap = StrokeCap.Round))
    }
    glyph(measurer, time, center, size.height * if (secs != null) .165f else .24f, ink.fixed(Color.White), Inter, FontWeight.SemiBold)
}

private fun DrawScope.wordGrid(measurer: TextMeasurer, before: LocalTime, now: LocalTime, t: Float, ink: Ink) {
    val (was, lit) = litWords(before) to litWords(now)
    fun List<Triple<Int, Int, Int>>.has(row: Int, col: Int) = if (any { (r, from, n) -> r == row && col in from until from + n }) 1f else 0f
    val rowStep = size.height / WORD_GRID.size
    val colStep = size.width * .94f / 11
    val (on, off) = ink.main(Color.White) to ink.fixed(Color(0xFF3A3A42))
    WORD_GRID.forEachIndexed { row, letters ->
        letters.forEachIndexed { col, c ->
            val shines = was.has(row, col) * (1 - t) + lit.has(row, col) * t
            glyph(measurer, "$c", Offset((col + .5f) * colStep, (row + .5f) * rowStep), rowStep * .92f, lerp(off, on, shines), Inter, if (shines > .5f) FontWeight.Bold else FontWeight.Medium)
        }
    }
    // The minutes since.
    for (i in 0 until 4) drawCircle(if (i < now.minute % 5) on else off, rowStep * .16f, Offset(size.width * .98f, size.height * (.32f + i * .12f)))
}
