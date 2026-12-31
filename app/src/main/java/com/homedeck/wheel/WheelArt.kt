package com.homedeck.wheel

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.res.ResourcesCompat
import com.homedeck.R
import com.homedeck.media.WheelSlice
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Bright, flat and far apart, so neighbours never blur together at speed. All take dark writing. */
internal val WheelColours = listOf(0xFFFF6B5E, 0xFFFFC440, 0xFF3ED9B0, 0xFF5CA8FF, 0xFFFF8BD1, 0xFFB08CFF).map { Color(it) }

/** Writing on the wheel's colours, and the dark parts around it. */
internal val WheelInk = Color(0xFF15101F)

/** How much of the wheel's radius is its rim, where the bulbs sit. */
internal const val RIM = .075f

/** Goes round the colours without the last slice matching the first. */
internal fun sliceColour(index: Int, count: Int): Color =
    WheelColours[if (index == count - 1 && count % WheelColours.size == 1 && count > 1) 2 else index % WheelColours.size]

/** Line height, as a part of the letters' size. */
private const val LINE = .92f

/** A name broken into lines that fill a box as large as they can. */
internal class FittedName(val lines: List<String>, val size: Float)

/** Everything about the wheel that takes long to work out, done once per list of games, off the main thread. */
internal class WheelArt(context: Context, val slices: List<WheelSlice>, radius: Int, nameWidth: Float, nameHeight: Float) {
    val ink: Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = runCatching { ResourcesCompat.getFont(context, R.font.lilita_one) }.getOrNull() ?: Typeface.DEFAULT_BOLD
        color = WheelInk.toArgb()
    }
    /** The turning part: slices and pegs, then the names apart from them, so a slice can be lit without greying its name. */
    val image: ImageBitmap = picture(radius, ::drawSlices)
    val writing: ImageBitmap = picture(radius, ::drawNames)
    val names: List<FittedName> = slices.map { fit(it.name, nameWidth, nameHeight) }

    private fun drawSlices(canvas: Canvas, c: Float) {
        val step = 360f / slices.size
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val inner = c * (1 - RIM)
        val box = RectF(c - inner, c - inner, c + inner, c + inner)
        slices.indices.forEach { i ->
            fill.color = sliceColour(i, slices.size).toArgb()
            // A little under the next one, or the dark behind shows as a dotted line between them.
            canvas.drawArc(box, i * step, step + if (i < slices.size - 1) .4f else 0f, true, fill)
        }
        // Deeper towards the middle and brighter at the rim, so it looks like a thing and not a chart.
        fill.color = WheelInk.toArgb()
        fill.shader = RadialGradient(c, c, inner, intArrayOf(0x66150B2E, 0x1F150B2E, 0x00FFFFFF, 0x30FFFFFF), floatArrayOf(.2f, .5f, .78f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(c, c, inner, fill)
        fill.shader = null
        // Each slice stands a little proud: a dark edge with light just past it.
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = c * .005f }
        slices.indices.forEach { i ->
            val a = i * step * PI.toFloat() / 180
            val (x, y) = cos(a) to sin(a)
            val off = c * .005f
            canvas.drawLine(c - y * off, c + x * off, c + x * inner - y * off, c + y * inner + x * off, line.apply { color = 0x66FFFFFF })
            canvas.drawLine(c, c, c + x * inner, c + y * inner, line.apply { color = 0x7315101F })
        }
        // A brass peg on every line for the pointer to click over.
        slices.indices.forEach { i ->
            val a = i * step * PI.toFloat() / 180
            val x = c + cos(a) * inner * .985f
            val y = c + sin(a) * inner * .985f
            canvas.drawCircle(x, y, c * .017f, fill.apply { color = 0x5915101F })
            canvas.drawCircle(x, y, c * .0135f, fill.apply { color = 0xFFD9962B.toInt() })
            canvas.drawCircle(x, y, c * .0085f, fill.apply { color = 0xFFFFE9AE.toInt() })
        }
    }

    /**
     * Names run in from the rim and narrow with their slice, the way a prize wheel is lettered. A long one goes on two
     * lines when that makes it bigger, and is only cut short when it would be too small to read.
     */
    private fun drawNames(canvas: Canvas, c: Float) {
        val outer = c * (1 - RIM) * .945f
        val furthest = c * .30f
        val wedge = (2 * PI.toFloat() / slices.size).coerceAtMost(1f)
        ink.textSize = 100f
        slices.forEachIndexed { i, slice ->
            val words = slice.name.split(' ')
            val one = lettering(listOf(slice.name), outer, furthest, wedge, c)
            val two = if (words.size > 1) lettering(balance(words, 2), outer, furthest, wedge, c) else null
            var best = if (two != null && two.middle > one.middle * 1.12f) two else one
            while (best.middle < c * .05f && best.lines.any { it.length > 6 }) {
                val longest = best.lines.maxBy { ink.measureText(it) }
                best = lettering(best.lines.map { if (it === longest) it.trimEnd('…').dropLast(1).trimEnd() + "…" else it }, outer, furthest, wedge, c)
            }
            canvas.save()
            canvas.rotate((i + .5f) * 360f / slices.size, c, c)
            best.draw(canvas, c, outer)
            canvas.restore()
        }
    }

    /** Lines of writing [length] long, whose block is [tall] at the rim and [low] at its inner end. */
    private inner class Lettering(val lines: List<String>, val length: Float, val tall: Float, val low: Float) {
        /** How tall one line is halfway along. */
        val middle get() = (tall + low) / 2 / lines.size

        fun draw(canvas: Canvas, c: Float, outer: Float) {
            ink.textSize = 100f
            val wide = lines.maxOf(ink::measureText)
            val height = 100f * LINE * lines.size
            val flat = floatArrayOf(0f, 0f, wide, 0f, wide, height, 0f, height)
            val x0 = c + outer - length
            val x1 = c + outer
            val shaped = floatArrayOf(x0, c - low / 2, x1, c - tall / 2, x1, c + tall / 2, x0, c + low / 2)
            canvas.concat(Matrix().apply { setPolyToPoly(flat, 0, shaped, 0, 4) })
            lines.forEachIndexed { n, text ->
                // Outlines rather than text: they stay sharp whatever shape they are pulled into.
                val path = Path().also { ink.getTextPath(text, 0, text.length, wide - ink.measureText(text), 100f * (LINE * (n + .5f) + .34f), it) }
                canvas.drawPath(path, ink)
            }
        }
    }

    private fun lettering(lines: List<String>, outer: Float, furthest: Float, wedge: Float, c: Float): Lettering {
        ink.textSize = 100f
        val wide = lines.maxOf(ink::measureText) / (100f * LINE * lines.size)
        var tall = min(outer * wedge * .80f, c * .115f * lines.size)
        while (true) {
            // As long as the writing wants to be at its middle height; both ends have to clear the slice's edges.
            var low = tall
            var length = 0f
            repeat(6) {
                length = wide * (tall + low) / 2
                low = min(tall, (outer - length).coerceAtLeast(1f) * wedge * .80f)
            }
            if (length <= outer - furthest && low >= tall * .64f) return Lettering(lines, length, tall, low)
            tall *= .97f
        }
    }

    fun fit(name: String, width: Float, height: Float): FittedName {
        val words = name.split(' ')
        return (1..min(3, words.size)).map { count ->
            val lines = balance(words, count)
            ink.textSize = 100f
            val size = min(100f * width / lines.maxOf(ink::measureText), height / (count * 1.12f))
            FittedName(lines, size.coerceAtMost(height * .42f))
        }.maxBy { it.size }
    }

    /** Splits into [count] lines, keeping the longest one as short as can be. */
    private fun balance(words: List<String>, count: Int): List<String> {
        if (count <= 1 || words.size <= 1) return listOf(words.joinToString(" "))
        return (1..words.size - count + 1).map { listOf(words.take(it).joinToString(" ")) + balance(words.drop(it), count - 1) }
            .minBy { lines -> lines.maxOf { it.length } }
    }
}

private fun picture(radius: Int, draw: (Canvas, Float) -> Unit): ImageBitmap =
    Bitmap.createBitmap(radius * 2, radius * 2, Bitmap.Config.ARGB_8888).also { draw(Canvas(it), radius.toFloat()); it.prepareToDraw() }.asImageBitmap()

/** What stands still over the turning wheel: the metal rim, and the light and shadow falling on it. */
internal fun wheelFrame(radius: Int): ImageBitmap = picture(radius) { canvas, c ->
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val inner = c * (1 - RIM)
    // Shadow of the rim on the slices, heavier from above.
    paint.shader = RadialGradient(c, c + c * .02f, inner, intArrayOf(0, 0, 0x4D15101F), floatArrayOf(0f, .92f, 1f), Shader.TileMode.CLAMP)
    canvas.drawCircle(c, c, inner, paint)
    // Light from the top left.
    paint.shader = LinearGradient(c * .3f, c * .1f, c * 1.6f, c * 1.8f, intArrayOf(0x21FFFFFF, 0x08FFFFFF, 0x00150B2E, 0x2E150B2E), floatArrayOf(0f, .38f, .55f, 1f), Shader.TileMode.CLAMP)
    canvas.drawCircle(c, c, inner, paint)
    // Rim: brass, a dark channel for the bulbs, brass.
    paint.style = Paint.Style.STROKE
    fun ring(at: Float, width: Float, vararg colours: Long) {
        paint.strokeWidth = c * width
        paint.shader = if (colours.size == 1) null else LinearGradient(c * .2f, c * .2f, c * 1.8f, c * 1.8f, IntArray(colours.size) { colours[it].toInt() }, null, Shader.TileMode.CLAMP)
        paint.color = colours[0].toInt()
        canvas.drawCircle(c, c, c * at, paint)
    }
    ring(1 - RIM / 2, RIM, 0xFF46336B, 0xFF241A3A, 0xFF33264F)
    ring(.9915f, .017f, 0xFFFFF0C2, 0xFFE0A03A, 0xFFFFE08A, 0xFFB87420)
    ring(1 - RIM + .003f, .012f, 0xFFB87420, 0xFFFFE08A, 0xFFD9962B, 0xFFFFF0C2)
}

/** The middle of the wheel, a dome lit from the top left. */
internal fun wheelHub(radius: Int): ImageBitmap = picture(radius) { canvas, c ->
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val r = c * .84f
    paint.shader = RadialGradient(c, c * 1.07f, c * .93f, intArrayOf(0xA615101F.toInt(), 0x7315101F, 0), floatArrayOf(0f, .84f, 1f), Shader.TileMode.CLAMP)
    canvas.drawCircle(c, c * 1.07f, c * .93f, paint)
    paint.shader = LinearGradient(c - r, c - r, c + r, c + r, intArrayOf(0xFFFFF0C2.toInt(), 0xFFE0A03A.toInt(), 0xFFFFE08A.toInt(), 0xFFB87420.toInt()), null, Shader.TileMode.CLAMP)
    canvas.drawCircle(c, c, r, paint)
    paint.shader = RadialGradient(c - r * .35f, c - r * .45f, r * 1.5f, intArrayOf(0xFF6A4FA0.toInt(), 0xFF3A2A5C.toInt(), 0xFF1D142F.toInt()), floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP)
    canvas.drawCircle(c, c, r * .9f, paint)
}
