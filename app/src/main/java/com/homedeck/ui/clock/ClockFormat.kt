package com.homedeck.ui.clock

import androidx.compose.ui.text.font.FontFamily
import com.homedeck.settings.ClockFont
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** Clock time text without AM/PM. Seconds and leading zero are optional. */
fun formatClockTime(t: LocalTime, clock24h: Boolean, showSeconds: Boolean, leadingZero: Boolean): String {
    val h = if (clock24h) t.hour else (t.hour % 12).let { if (it == 0) 12 else it }
    val hh = if (leadingZero) h.toString().padStart(2, '0') else h.toString()
    val base = hh + ":" + t.minute.toString().padStart(2, '0')
    return if (showSeconds) base + ":" + t.second.toString().padStart(2, '0') else base
}

/** Offsets (dp) that move the whole clock block each minute so the same pixels are not lit forever. */
fun burnInShift(minuteOfDay: Int): Pair<Int, Int> = ((minuteOfDay % 7) - 3) * 3 to ((minuteOfDay % 5) - 2) * 3

fun localDateTime(millis: Long): LocalDateTime =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDateTime()

fun clockFontFamily(font: ClockFont): FontFamily = when (font) {
    ClockFont.SANS -> FontFamily.SansSerif
    ClockFont.SERIF -> FontFamily.Serif
    ClockFont.MONO -> FontFamily.Monospace
}
