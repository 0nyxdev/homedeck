package com.homedeck.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.homedeck.alarm.MGDL_PER_MMOL
import com.homedeck.glucose.Trend
import com.homedeck.settings.GlucoseUnit
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt

/** Colours used by every panel. Night swaps to a dim red/black set. */
class Palette(
    val background: Color,
    val text: Color,
    val muted: Color,
    val ok: Color,
    val warn: Color,
    val alarm: Color,
)

val DayPalette = Palette(
    background = Color.Black,
    text = Color.White,
    muted = Color(0xFF9E9E9E),
    ok = Color(0xFF4CAF50),
    warn = Color(0xFFFFB300),
    alarm = Color(0xFFFF3B30),
)

val NightPalette = Palette(
    background = Color.Black,
    text = Color(0xFFB71C1C),
    muted = Color(0xFF5A1010),
    ok = Color(0xFF7A1A1A),
    warn = Color(0xFF9C3A12),
    alarm = Color(0xFFFF1744),
)

val LocalPalette = staticCompositionLocalOf { DayPalette }

/** Wall-clock millis, refreshed every [periodMs]. Drives freshness and night dimming. */
@Composable
fun rememberNowMillis(periodMs: Long = 30_000L): State<Long> {
    val now = remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(periodMs) {
        while (true) {
            now.longValue = System.currentTimeMillis()
            delay(periodMs)
        }
    }
    return now
}

/** True when [hour] (0-23) falls in the night window; a window such as 22 to 7 wraps midnight. */
fun isNightAt(hour: Int, startHour: Int, endHour: Int): Boolean = when {
    startHour == endHour -> false
    startHour < endHour -> hour in startHour until endHour
    else -> hour >= startHour || hour < endHour
}

fun localHour(millis: Long): Int = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).hour

/** Canonical mg/dL shown as mg/dL (whole) or mmol/L (one decimal). */
fun formatGlucose(mgdl: Double, units: GlucoseUnit): String =
    if (units == GlucoseUnit.MG_DL) mgdl.roundToInt().toString()
    else String.format(Locale.UK, "%.1f", mgdl / MGDL_PER_MMOL)

fun unitLabel(units: GlucoseUnit): String = if (units == GlucoseUnit.MG_DL) "mg/dL" else "mmol/L"

/** Provider-supplied trend only. Null (unknown) renders as nothing, never an inferred arrow. */
fun trendArrow(trend: Trend?): String = when (trend) {
    Trend.FALLING_QUICKLY -> "↓↓"
    Trend.FALLING -> "↓"
    Trend.STABLE -> "→"
    Trend.RISING -> "↑"
    Trend.RISING_QUICKLY -> "↑↑"
    null -> ""
}
