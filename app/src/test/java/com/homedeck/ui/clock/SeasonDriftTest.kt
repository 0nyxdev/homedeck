package com.homedeck.ui.clock

import com.homedeck.settings.ClockSeason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.random.Random

class SeasonDriftTest {
    private var settled = 0
    private fun drift(season: ClockSeason) = SeasonDrift(season, 960f, 480f, 1f, Random(3), { if (it > 700) 8f else 46f }, { settled++ })
    private fun SeasonDrift.run(seconds: Int) = repeat(seconds * 20) { step(.05f) }

    @Test
    fun itPilesUpButNoDeeperThanAllowed() {
        for (season in ClockSeason.entries.drop(1)) {
            val d = drift(season)
            d.run(30)
            val early = d.ground.average()
            d.run(600)
            assertTrue("$season: $early to ${d.ground.average()}", d.ground.average() > early + 5)
            d.run(3_000)
            d.ground.forEachIndexed { c, deep -> assertTrue("$season $c $deep", deep in 0f..46.01f) }
            if (season != ClockSeason.SUMMER) assertTrue("$season covers the readings", d.ground.drop(180).max() <= 8.01f)
        }
        assertTrue(settled > 100)
    }

    @Test
    fun snowLiesOnTheTimeUntilTheDigitUnderItChanges() {
        val d = drift(ClockSeason.WINTER)
        val time = FloatArray(d.cells) { if (it in 60..90 || it in 120..150) 200f else SeasonDrift.NONE }
        d.newLedge(time, 0f, 0f)
        d.run(240)
        assertTrue(d.cap[75] > 2 && d.cap[135] > 2)
        assertEquals(0f, d.cap[100])
        assertTrue(d.cap.all { it <= SeasonDrift.CAP + .01f })
        val kept = d.cap[135]
        // The whole clock moves 8 to the right, and the first digit is another one.
        d.newLedge(FloatArray(d.cells) { if (it in 62..92) 260f else if (it in 122..152) 200f else SeasonDrift.NONE }, 8f, 0f)
        assertEquals(0f, d.cap[77])
        assertEquals(kept, d.cap[137])
        val loose = d.air.count { it.loose }
        assertTrue(loose > 20)
        d.run(10)
        assertEquals("It all came down", 0, d.air.count { it.loose })
    }

    @Test
    fun swipingTheClockAwaySweepsItClean() {
        for (season in ClockSeason.entries.drop(1)) for (way in listOf(1, -1)) {
            val d = drift(season)
            d.newLedge(FloatArray(d.cells) { if (it in 60..90) 200f else SeasonDrift.NONE }, 0f, 0f)
            d.run(900)
            fun swipe(to: Int) = (1..to).forEach { d.sweep(way * it / 20f); d.step(.016f) }
            swipe(8)
            val (behind, ahead) = d.ground.toList().let { if (way > 0) it.takeLast(60) to it.take(90) else it.take(60) to it.takeLast(60) }
            assertEquals("$season behind the edge", 0f, behind.max())
            assertTrue("$season ahead of it", ahead.average() > 3)
            assertTrue("$season in the air", d.air.any { it.loose && it.vx * way < 0 })
            // Let go: what is left stays, and it goes on.
            d.sweep(0f)
            d.run(5)
            assertTrue(d.ground.average() > 1)
            swipe(20)
            assertTrue(d.ground.all { it == 0f } && d.cap.all { it == 0f } && d.resting.isEmpty() && d.air.none { it.loose })
        }
    }

    @Test
    fun seasonsGoByTheMonth() {
        fun on(date: String, chosen: ClockSeason = ClockSeason.AUTO) = seasonOf(chosen, LocalDate.parse(date))
        assertEquals(ClockSeason.WINTER, on("2027-01-02"))
        assertEquals(ClockSeason.SPRING, on("2027-03-01"))
        assertEquals(ClockSeason.SUMMER, on("2027-08-31"))
        assertEquals(ClockSeason.AUTUMN, on("2027-11-30"))
        assertEquals(ClockSeason.AUTUMN, on("2027-01-02", ClockSeason.AUTUMN))
    }
}
