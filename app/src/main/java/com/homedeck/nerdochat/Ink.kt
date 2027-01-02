package com.homedeck.nerdochat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Typeface
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.res.ResourcesCompat
import com.homedeck.R
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

/** The paper, in its own big pixels, and the height of one of its ruled lines. The companion has the same sizes. */
internal const val PAPER_W = 208
internal const val PAPER_H = 80
internal const val LINE_H = 16
internal const val LINES = PAPER_H / LINE_H
/** From the top of a line to where its letters stand. */
internal const val BASELINE = 12f
/** No name is wider on the paper. */
private const val TAB_MAX = 76

/** The page's letters, drawn on its big pixels exactly: 16 is the size the font is made for. */
internal fun pixelPaint(context: Context) = Paint().apply {
    typeface = runCatching { ResourcesCompat.getFont(context, R.font.pixel_operator) }.getOrNull() ?: Typeface.DEFAULT
    textSize = 16f
    isAntiAlias = false
    isSubpixelText = false
}

internal fun Paint.width(text: String) = ceil(measureText(text)).toInt()

/** [name] as it fits on the corner of the paper. */
internal fun Paint.tabName(name: String): String {
    if (width(name) <= TAB_MAX - 8) return name
    return name.take(breakText(name, true, TAB_MAX - 16f, null)).trim() + "…"
}

/** What is drawn and typed on one piece of paper. */
internal class Ink(private val font: Paint) {
    val bitmap: Bitmap = Bitmap.createBitmap(PAPER_W, PAPER_H, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bitmap)
    private val pen = Paint().apply { isAntiAlias = false }
    private val rubber = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }

    /** Read it where the bitmap is drawn: it changes with it. */
    var version by mutableIntStateOf(0)
        private set

    /** The name's corner, which stays clean. */
    var tab = 0
        set(value) {
            if (value == field) return
            if (x == field && line == 0) x = value
            field = value
            done()
        }
    var x = 0
        private set
    var line = 0
        private set
    private var hue = 0f

    private class Typed(val x: Int, val line: Int, val w: Int, val backX: Int, val backLine: Int)

    private val typed = ArrayDeque<Typed>()

    private fun done() {
        if (tab > 0) canvas.drawRect(0f, 0f, tab.toFloat(), LINE_H.toFloat(), rubber)
        version++
    }

    /** A square nib, pixel by pixel. */
    fun stroke(x0: Int, y0: Int, x1: Int, y1: Int, size: Int, erase: Boolean = false, rainbow: Boolean = false) {
        val steps = max(abs(x1 - x0), abs(y1 - y0)).coerceIn(1, 1_000)
        for (s in 0..steps) {
            val left = (x0 + (x1 - x0) * s / steps - (size - 1) / 2).toFloat()
            val top = (y0 + (y1 - y0) * s / steps - (size - 1) / 2).toFloat()
            pen.color = if (rainbow) Color.HSVToColor(floatArrayOf(hue, 1f, .9f)) else Color.BLACK
            if (rainbow && s > 0) hue = (hue + 3f) % 360f
            canvas.drawRect(left, top, left + size, top + size, if (erase) rubber else pen)
        }
        done()
    }

    /** Writes where the last letter ended. Returns whether there was room. */
    fun type(letter: String): Boolean {
        val w = font.width(letter)
        val (backX, backLine) = x to line
        if (x + w > PAPER_W) {
            if (line == LINES - 1) return false
            line++
            x = 0
        }
        canvas.drawText(letter, x.toFloat(), line * LINE_H + BASELINE, font)
        typed.addLast(Typed(x, line, w, backX, backLine))
        x += w
        done()
        return true
    }

    fun newLine(): Boolean {
        if (line == LINES - 1) return false
        typed.addLast(Typed(x, line, 0, x, line))
        line++
        x = 0
        done()
        return true
    }

    fun backspace(): Boolean {
        val last = typed.removeLastOrNull() ?: return false
        val top = last.line * LINE_H
        canvas.drawRect(last.x.toFloat(), top.toFloat(), (last.x + last.w).toFloat(), (top + LINE_H).toFloat(), rubber)
        x = last.backX
        line = last.backLine
        done()
        return true
    }

    /** A letter carried from the keyboard, its middle at this point. Writing goes on after it. */
    fun place(letter: String, atX: Int, atY: Int) {
        val w = font.width(letter)
        val left = (atX - w / 2).coerceIn(0, PAPER_W - w)
        canvas.drawText(letter, left.toFloat(), (atY - LINE_H / 2).coerceIn(0, PAPER_H - LINE_H) + BASELINE, font)
        done()
    }

    /** Whole words on each line, as far as they fit. */
    fun write(text: String) {
        text.split(' ').filter { it.isNotEmpty() }.forEachIndexed { i, word ->
            if (i > 0 && x > 0 && x + font.width(" $word") > PAPER_W) { if (!newLine()) return } else if (i > 0 && x > 0) type(" ")
            for (c in word.codePoints().toArray()) if (!type(String(Character.toChars(c)))) return
        }
    }

    fun clear() {
        bitmap.eraseColor(Color.TRANSPARENT)
        typed.clear()
        x = tab
        line = 0
        version++
    }

    /** Adds what is on [other]. */
    fun copy(other: Bitmap) {
        canvas.drawBitmap(other, 0f, 0f, null)
        done()
    }

    fun rows(): Int = inkedRows(IntArray(PAPER_W * PAPER_H).also { bitmap.getPixels(it, 0, PAPER_W, 0, 0, PAPER_W, PAPER_H) })

    fun png(): String = ByteArrayOutputStream().let {
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        Base64.encodeToString(it.toByteArray(), Base64.NO_WRAP)
    }
}

/** How many of the paper's lines are used, 0 when it is blank. */
internal fun inkedRows(pixels: IntArray): Int = (pixels.indexOfLast { it ushr 24 != 0 } / PAPER_W).let { if (pixels.any { p -> p ushr 24 != 0 }) it / LINE_H + 1 else 0 }

internal fun paperOf(png: String): Bitmap? = runCatching {
    val bytes = Base64.decode(png, Base64.DEFAULT)
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inScaled = false })
}.getOrNull()?.takeIf { it.width == PAPER_W && it.height == PAPER_H }
