package com.homedeck.ui.clock

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import com.homedeck.settings.SeasonalTouches
import com.homedeck.settings.Settings
import com.homedeck.settings.parseBirthdays
import com.homedeck.ui.DayPalette
import com.homedeck.ui.LocalPalette
import com.homedeck.ui.rememberNowMillis
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Whose birthday it is. One on 29 February is on the 28th in other years. */
internal fun birthdaysOn(date: LocalDate, text: String): List<String> = parseBirthdays(text).orEmpty().filter { it.second.atYear(date.year) == date }.map { it.first }

internal fun birthdayLine(date: LocalDate, s: Settings): String? =
    if (s.seasonalTouches == SeasonalTouches.OFF) null else birthdaysOn(date, s.birthdays).takeIf { it.isNotEmpty() }?.let { "Happy birthday ${it.joinToString(" and ")}!" }

/** Western Easter Sunday, by the anonymous Gregorian algorithm. */
internal fun easter(year: Int): LocalDate {
    val a = year % 19
    val b = year / 100
    val c = year % 100
    val h = (19 * a + b - b / 4 - (b - (b + 8) / 25 + 1) / 3 + 15) % 30
    val l = (32 + 2 * (b % 4) + 2 * (c / 4) - h - c % 4) % 7
    val m = (a + 11 * h + 22 * l) / 451
    val n = h + l - 7 * m + 114
    return LocalDate.of(year, n / 31, n % 31 + 1)
}

/** What is drawn on [date], or null for nothing. A day's own touch goes before the season's. */
internal fun touchOn(date: LocalDate, s: Settings): SeasonalTouches? {
    if (s.seasonalTouches == SeasonalTouches.OFF) return null
    if (s.seasonalTouches != SeasonalTouches.AUTO) return s.seasonalTouches
    if (birthdaysOn(date, s.birthdays).isNotEmpty()) return SeasonalTouches.CONFETTI
    val day = date.monthValue * 100 + date.dayOfMonth
    val easter = easter(date.year)
    return when {
        day == 1231 || day == 101 || day == 1105 -> SeasonalTouches.FIREWORKS
        day == 214 -> SeasonalTouches.HEARTS
        date in easter.minusDays(2)..easter.plusDays(1) -> SeasonalTouches.EASTER
        day in 1024..1031 -> SeasonalTouches.HALLOWEEN
        day in 1201..1230 -> SeasonalTouches.SNOW
        day in 401..430 -> SeasonalTouches.BLOSSOM
        day in 1001..1130 -> SeasonalTouches.LEAVES
        else -> null
    }
}

private const val FRAME_MS = 50L
private val BRIGHT = listOf(Color(0xFFFF6B5E), Color(0xFFFFC93C), Color(0xFF3DDBB0), Color(0xFF5B9DFF), Color(0xFFFF8AD0), Color(0xFFA98BFF))

/** One thing that drifts: where it starts, how near it is (0 to 1), and its own share of chance. */
private class Bit(val x: Float, val y: Float, val near: Float, val luck: Float)

/** Behind the time on the clock page. Not at night: it has no place in a dark bedroom. */
@Composable
internal fun SeasonalLayer(settings: Settings, visible: () -> Boolean, modifier: Modifier) {
    val now by rememberNowMillis()
    val touch = touchOn(localDateTime(now).toLocalDate(), settings) ?: return
    if (LocalPalette.current != DayPalette && LocalPalette.current.text != DayPalette.text) return
    val t = remember { mutableFloatStateOf(20f) }
    if (settings.animationsEnabled) LaunchedEffect(Unit) {
        snapshotFlow(visible).collectLatest { shown ->
            while (shown) {
                delay(FRAME_MS)
                t.floatValue += FRAME_MS / 1000f
            }
        }
    }
    val bits = remember { Random(11).let { r -> List(60) { Bit(r.nextFloat(), r.nextFloat(), r.nextFloat(), r.nextFloat()) } } }
    val measurer = rememberTextMeasurer()
    val pictures = remember(touch) {
        when (touch) {
            SeasonalTouches.LEAVES -> listOf("🍂", "🍁")
            SeasonalTouches.BLOSSOM -> listOf("🌸")
            SeasonalTouches.EASTER -> listOf("🥚", "🐣", "🐰", "🌷")
            SeasonalTouches.HEARTS -> listOf("❤️", "💕")
            SeasonalTouches.HALLOWEEN -> listOf("🦇", "🎃", "👻")
            else -> emptyList()
        }.map { measurer.measure(it, TextStyle(fontSize = 34.sp)) }
    }
    Canvas(modifier.graphicsLayer(clip = true)) {
        val s = t.floatValue
        when (touch) {
            SeasonalTouches.SNOW -> for (b in bits) {
                val at = fall(b, s, 14f - 7 * b.near, .02f)
                drawCircle(Color.White.copy(alpha = .35f + .5f * b.near), (1.2f + 2.6f * b.near) * density, at)
            }
            SeasonalTouches.LEAVES, SeasonalTouches.BLOSSOM, SeasonalTouches.EASTER -> bits.take(14).forEachIndexed { i, b ->
                picture(pictures[i % pictures.size], fall(b, s, 22f - 8 * b.near, .05f), .45f + .5f * b.near, 50 * sin(s * .8f + b.luck * 6), .75f)
            }
            SeasonalTouches.HEARTS -> bits.take(14).forEachIndexed { i, b ->
                val down = fall(b, s, 20f - 8 * b.near, .03f)
                picture(pictures[i % pictures.size], Offset(down.x, size.height - down.y), .4f + .5f * b.near, 12 * sin(s + b.luck * 6), .75f)
            }
            SeasonalTouches.HALLOWEEN -> {
                bits.take(7).forEachIndexed { i, b ->
                    val x = ((b.x + s / (18f - 7 * b.near)) % 1.2f - .1f) * size.width
                    val y = size.height * (.08f + .7f * b.y) + 14 * density * sin(s * 2 + b.luck * 6)
                    picture(pictures[if (i % 4 == 3) 2 else 0], Offset(x, y), .5f + .5f * b.near, 10 * sin(s * 3 + b.luck * 6), .8f)
                }
                // Clear of the readings in the other corner.
                picture(pictures[1], Offset(size.width * .06f, size.height * .9f), 1.5f, 0f, 1f)
                picture(pictures[1], Offset(size.width * .125f, size.height * .93f), 1f, 0f, 1f)
            }
            SeasonalTouches.CONFETTI -> bits.forEachIndexed { i, b ->
                val at = fall(b, s, 9f - 4 * b.near, .04f)
                val (w, h) = 9 * density * (.6f + .6f * b.near) to 5 * density * (.6f + .6f * b.near)
                rotate(s * 90 * (b.luck - .5f) * 2 + b.luck * 360, at) {
                    // Turning over as it falls.
                    val shown = h * (.25f + .75f * kotlin.math.abs(sin(s * 3 + b.luck * 6)))
                    drawRect(BRIGHT[i % BRIGHT.size].copy(alpha = .85f), at - Offset(w / 2, shown / 2), Size(w, shown))
                }
            }
            SeasonalTouches.FIREWORKS -> for (i in 0 until 4) burst(i, s)
            SeasonalTouches.AUTO, SeasonalTouches.OFF -> Unit
        }
    }
}

/** Where something is that takes [seconds] to fall, swaying by [sway] of the width. */
private fun DrawScope.fall(b: Bit, s: Float, seconds: Float, sway: Float) = Offset(
    (b.x + sway * sin(s * (.4f + .5f * b.luck) + b.luck * 6)) * size.width,
    ((b.y + s / seconds) % 1.15f - .08f) * size.height,
)

private fun DrawScope.picture(what: TextLayoutResult, at: Offset, scale: Float, turn: Float, alpha: Float) {
    val (x, y) = at
    drawContext.canvas.save()
    drawContext.transform.translate(x, y)
    drawContext.transform.rotate(turn, Offset.Zero)
    drawContext.transform.scale(scale, scale, Offset.Zero)
    drawText(what, alpha = alpha, topLeft = Offset(-what.size.width / 2f, -what.size.height / 2f))
    drawContext.canvas.restore()
}

/** A rocket's sparks: out fast, then slowing, falling and fading. Each of the four starts anew somewhere else. */
private fun DrawScope.burst(i: Int, s: Float) {
    val every = 3.4f
    val clock = s / every + i * .27f
    val age = clock % 1f
    val chance = Random(clock.toInt() * 31 + i)
    val centre = Offset(size.width * (.08f + .84f * chance.nextFloat()), size.height * (.12f + .5f * chance.nextFloat()))
    val colour = BRIGHT[chance.nextInt(BRIGHT.size)]
    val reach = size.height * (.2f + .14f * chance.nextFloat())
    val out = 1 - (1 - age) * (1 - age) * (1 - age)
    for (k in 0 until 26) {
        val a = 2 * PI.toFloat() * k / 26
        val far = reach * out * if (k % 2 == 0) 1f else .62f
        val at = centre + Offset(cos(a) * far, sin(a) * far + size.height * .12f * age * age)
        drawCircle(colour.copy(alpha = (1 - age) * .9f), (2.6f - 1.4f * age) * density, at)
    }
}
