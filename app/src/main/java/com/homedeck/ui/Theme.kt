package com.homedeck.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.homedeck.alarm.MGDL_PER_MMOL
import com.homedeck.glucose.Trend
import com.homedeck.settings.GlucoseUnit
import com.homedeck.settings.ThemeMode
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt

/** Colours used by every panel. Night swaps to a very dim red set; the alarm stays bright. */
class Palette(
    val background: Color,
    val text: Color,
    val muted: Color,
    val ok: Color,
    val warn: Color,
    val alarm: Color,
    /** Glucose chart line colours: softer than [ok]/[warn]/[alarm], dimmed at night. */
    val chartInRange: Color,
    val chartHigh: Color,
    val chartLow: Color,
)

val DayPalette = Palette(
    background = Color.Black,
    text = Color.White,
    muted = Color(0xFF9E9E9E),
    ok = Color(0xFF4CAF50),
    warn = Color(0xFFFFB300),
    alarm = Color(0xFFFF3B30),
    chartInRange = Color(0xFF4ADE80),
    chartHigh = Color(0xFFFBBF24),
    chartLow = Color(0xFFF87171),
)

/**
 * Night default: the day palette's meaning kept (green / amber / red stay distinguishable)
 * at roughly half brightness; the screen backlight dims separately via night brightness.
 */
val DimNightPalette = Palette(
    background = Color.Black,
    text = Color(0xFF8C8C8C),
    muted = Color(0xFF555555),
    ok = Color(0xFF2E7D32),
    warn = Color(0xFFB07A00),
    alarm = Color(0xFFFF3B30),
    chartInRange = Color(0xFF2FA35A),
    chartHigh = Color(0xFFC08A1A),
    chartLow = Color(0xFFD0504A),
)

/** Optional all-red night look, for dark adaptation. Range colours are only told apart by shade. */
val NightPalette = Palette(
    background = Color.Black,
    text = Color(0xFF7A1212),
    muted = Color(0xFF3A0A0A),
    ok = Color(0xFF5A1212),
    warn = Color(0xFF6E3210),
    alarm = Color(0xFFFF1744),
    chartInRange = Color(0xFF5E1A1A),
    chartHigh = Color(0xFF7A3A12),
    chartLow = Color(0xFFB02A2A),
)

val LocalPalette = staticCompositionLocalOf { DayPalette }

/** Wall-clock millis, refreshed on each [periodMs] boundary (minute by default), so it wakes once per period. */
@Composable
fun rememberNowMillis(periodMs: Long = 60_000L): State<Long> {
    val now = remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(periodMs) {
        while (true) {
            val nowMs = System.currentTimeMillis()
            now.longValue = nowMs
            delay(msUntilNextBoundary(nowMs, periodMs))
        }
    }
    return now
}

/** Milliseconds until the next multiple of [periodMs]. Always positive. */
fun msUntilNextBoundary(nowMs: Long, periodMs: Long): Long = periodMs - nowMs % periodMs

/** True when [hour] (0-23) falls in the night window; a window such as 22 to 7 wraps midnight. */
fun isNightAt(hour: Int, startHour: Int, endHour: Int): Boolean = when {
    startHour == endHour -> false
    startHour < endHour -> hour in startHour until endHour
    else -> hour >= startHour || hour < endHour
}

/** DAY and NIGHT force the theme; AUTO follows the night schedule. */
fun resolveNight(mode: ThemeMode, hour: Int, startHour: Int, endHour: Int): Boolean = when (mode) {
    ThemeMode.DAY -> false
    ThemeMode.NIGHT -> true
    ThemeMode.AUTO -> isNightAt(hour, startHour, endHour)
}

fun lerpPalette(from: Palette, to: Palette, fraction: Float): Palette = Palette(
    background = lerp(from.background, to.background, fraction),
    text = lerp(from.text, to.text, fraction),
    muted = lerp(from.muted, to.muted, fraction),
    ok = lerp(from.ok, to.ok, fraction),
    warn = lerp(from.warn, to.warn, fraction),
    alarm = lerp(from.alarm, to.alarm, fraction),
    chartInRange = lerp(from.chartInRange, to.chartInRange, fraction),
    chartHigh = lerp(from.chartHigh, to.chartHigh, fraction),
    chartLow = lerp(from.chartLow, to.chartLow, fraction),
)

/** Eases colours towards [target] over [durationMs] (0 = jump). Used for the day/night transition. */
@Composable
fun rememberAnimatedPalette(target: Palette, durationMs: Int = 1_500): Palette {
    val spec = tween<Color>(durationMs)
    return Palette(
        background = animateColorAsState(target.background, spec, label = "bg").value,
        text = animateColorAsState(target.text, spec, label = "text").value,
        muted = animateColorAsState(target.muted, spec, label = "muted").value,
        ok = animateColorAsState(target.ok, spec, label = "ok").value,
        warn = animateColorAsState(target.warn, spec, label = "warn").value,
        alarm = animateColorAsState(target.alarm, spec, label = "alarm").value,
        chartInRange = animateColorAsState(target.chartInRange, spec, label = "chartInRange").value,
        chartHigh = animateColorAsState(target.chartHigh, spec, label = "chartHigh").value,
        chartLow = animateColorAsState(target.chartLow, spec, label = "chartLow").value,
    )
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
