package com.homedeck.glucose.demo

import com.homedeck.glucose.GlucoseReading
import com.homedeck.glucose.ReadingSource
import com.homedeck.glucose.Trend
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

enum class DemoScenario(internal val center: Double, internal val amplitude: Double, internal val periodMinutes: Double) {
    NORMAL(110.0, 30.0, 90.0),
    LOW(62.0, 5.0, 120.0),
    URGENT_LOW(46.0, 4.0, 120.0),
    HIGH(230.0, 35.0, 120.0),
    /** Normal curve, but the history ends 30 min ago and no new readings arrive. */
    STALE(110.0, 30.0, 90.0),
}

internal const val SLOT_MILLIS = 5 * 60_000L
private const val BACKFILL_SLOTS = 288 // 24 h of 5-minute readings
private const val STALE_AGE_MILLIS = 30 * 60_000L
private const val NOISE_MGDL = 2.0

/**
 * Pure simulated curve: sine plus seeded noise per 5-minute slot. Same slot and scenario always
 * give the same reading, so recordings repeat. No Android types, so it is unit tested on the JVM.
 */
internal class DemoCurve(private val scenario: DemoScenario) {

    fun slotOf(millis: Long): Long = millis - Math.floorMod(millis, SLOT_MILLIS)

    /** Clean curve value, no noise. */
    private fun clean(millis: Long): Double {
        val minutes = millis / 60_000.0
        return scenario.center + scenario.amplitude * sin(2 * PI * minutes / scenario.periodMinutes)
    }

    fun readingAt(slotMillis: Long): GlucoseReading {
        val slot = slotOf(slotMillis)
        val noise = (Random(slot / SLOT_MILLIS * 31 + scenario.ordinal).nextDouble() * 2 - 1) * NOISE_MGDL
        val value = (clean(slot) + noise).roundToInt().toDouble().coerceIn(40.0, 400.0)
        // Trend from the clean curve's slope, in mg/dL per minute over the last slot.
        val rate = (clean(slot) - clean(slot - SLOT_MILLIS)) / 5.0
        return GlucoseReading(slot, value, trendFor(rate), source = ReadingSource.DEMO)
    }

    /** 24 h of readings, oldest first, ending at the current slot (or 30 min ago for STALE). */
    fun backfill(nowMillis: Long): List<GlucoseReading> {
        val end = slotOf(if (scenario == DemoScenario.STALE) nowMillis - STALE_AGE_MILLIS else nowMillis)
        return (0..BACKFILL_SLOTS).map { readingAt(end - it * SLOT_MILLIS) }.reversed()
    }

    private fun trendFor(rate: Double): Trend = when {
        rate >= 2 -> Trend.RISING_QUICKLY
        rate >= 1 -> Trend.RISING
        rate <= -2 -> Trend.FALLING_QUICKLY
        rate <= -1 -> Trend.FALLING
        else -> Trend.STABLE
    }
}
