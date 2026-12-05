package com.homedeck.glucose.demo

import com.homedeck.glucose.GlucoseReading
import com.homedeck.glucose.ReadingSource
import com.homedeck.glucose.Trend
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * [level] is the mean mg/dL for free-running scenarios, or the value at the end of the history when
 * [pinEnd] is set. [drift] is the slow daily swing, [mealScale] scales the meal rises (0 = none).
 */
enum class DemoScenario(
    internal val level: Double,
    internal val drift: Double,
    internal val mealScale: Double,
    internal val pinEnd: Boolean,
) {
    NORMAL(level = 95.0, drift = 6.0, mealScale = 1.0, pinEnd = false),
    LOW(level = 62.0, drift = 3.0, mealScale = 0.1, pinEnd = true),
    URGENT_LOW(level = 46.0, drift = 2.0, mealScale = 0.0, pinEnd = true),
    HIGH(level = 265.0, drift = 6.0, mealScale = 0.4, pinEnd = true),
    /** Normal curve, but the history ends 30 min ago and no new readings arrive. */
    STALE(level = 110.0, drift = 6.0, mealScale = 1.0, pinEnd = true),
}

internal const val SLOT_MILLIS = 5 * 60_000L
private const val BACKFILL_SLOTS = 288 // 24 h of 5-minute readings
private const val STALE_AGE_MILLIS = 30 * 60_000L
private const val NOISE_MGDL = 0.3 // under half a mg/dL: the line stays smooth, like real Libre history
private const val DAY_MILLIS = 24 * 60 * 60_000L
private const val DAY_MINUTES = 24 * 60.0
private const val DRIFT_PEAK_MINUTE = 16 * 60.0 // slow swing peaks mid-afternoon, lowest about 04:00

private const val RISE_MINUTES = 60.0
private const val DECAY_MINUTES = 100.0

/** Meal rises, local clock time: breakfast, lunch, dinner. Overnight has none. */
private data class Meal(val startMinute: Double, val peakRise: Double)
private val MEALS = listOf(Meal(7 * 60 + 30.0, 60.0), Meal(12 * 60 + 45.0, 50.0), Meal(18 * 60 + 30.0, 65.0))

/**
 * Pure simulated curve, one reading per 5-minute slot. Slow daily drift plus three meal rises
 * (smooth ~60 min rise, ~150 min decay, like a typical post-meal curve), mild seeded noise. Pinned scenarios are shifted so their
 * value at the end of the history is exactly [DemoScenario.level]. Same slot and scenario always
 * give the same reading, so recordings repeat. No Android types, so it is unit tested on the JVM.
 */
internal class DemoCurve(private val scenario: DemoScenario, nowMillis: Long) {

    private val dataEnd = slotOf(if (scenario == DemoScenario.STALE) nowMillis - STALE_AGE_MILLIS else nowMillis)
    private val base = if (scenario.pinEnd) scenario.level - shape(dataEnd) else scenario.level

    fun slotOf(millis: Long): Long = millis - Math.floorMod(millis, SLOT_MILLIS)

    /** Clean curve value, no noise. */
    private fun clean(millis: Long): Double = base + shape(millis)

    /** Shape around the base level: drift plus meal rises, from the device's local clock. */
    private fun shape(millis: Long): Double {
        val local = millis + TimeZone.getDefault().getOffset(millis)
        val minute = Math.floorMod(local, DAY_MILLIS) / 60_000.0
        val drift = scenario.drift * sin(2 * PI * (minute - DRIFT_PEAK_MINUTE) / DAY_MINUTES)
        return drift + scenario.mealScale * MEALS.sumOf { mealRise(it, minute) }
    }

    private fun mealRise(meal: Meal, minute: Double): Double {
        val d = minute - meal.startMinute
        return when {
            d < 0 -> 0.0
            d < RISE_MINUTES -> meal.peakRise * (1 - cos(PI * d / RISE_MINUTES)) / 2
            d < RISE_MINUTES + DECAY_MINUTES -> meal.peakRise * (1 + cos(PI * (d - RISE_MINUTES) / DECAY_MINUTES)) / 2
            else -> 0.0
        }
    }

    fun readingAt(slotMillis: Long): GlucoseReading {
        val slot = slotOf(slotMillis)
        val noise = (Random(slot / SLOT_MILLIS * 31 + scenario.ordinal).nextDouble() * 2 - 1) * NOISE_MGDL
        val value = (clean(slot) + noise).roundToInt().toDouble().coerceIn(40.0, 400.0)
        // Trend from the clean curve's slope, in mg/dL per minute over the last slot.
        val rate = (clean(slot) - clean(slot - SLOT_MILLIS)) / 5.0
        return GlucoseReading(slot, value, trendFor(rate), source = ReadingSource.DEMO)
    }

    /** 24 h of readings, oldest first, ending at the data end (now, or 30 min ago for STALE). */
    fun backfill(): List<GlucoseReading> =
        (0..BACKFILL_SLOTS).map { readingAt(dataEnd - it * SLOT_MILLIS) }.reversed()

    private fun trendFor(rate: Double): Trend = when {
        rate >= 2 -> Trend.RISING_QUICKLY
        rate >= 1 -> Trend.RISING
        rate <= -2 -> Trend.FALLING_QUICKLY
        rate <= -1 -> Trend.FALLING
        else -> Trend.STABLE
    }
}
