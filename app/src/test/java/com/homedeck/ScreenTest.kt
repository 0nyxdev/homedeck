package com.homedeck

import com.homedeck.settings.Panel
import com.homedeck.settings.Settings
import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenTest {
    private val s = Settings(dayBrightnessPercent = 80, nightBrightness = 6, mutedBrightnessPercent = 10)

    private fun level(s: Settings = this.s, off: Boolean = false, night: Boolean = false, dimmed: Boolean = false, muted: Boolean = false, room: Float = 1f) =
        screenLevel(s, off, night, dimmed, muted, room)

    @Test
    fun brightnessFollowsTheNightTheRoomAndMute() {
        assertEquals(.8f, level(), 1e-4f)
        assertEquals(.4f, level(room = .5f), 1e-4f)
        assertEquals(.03f, level(night = true, room = .5f), 1e-4f)
        assertEquals("dimming has its own level, whatever the room", .06f, level(dimmed = true, room = .5f), 1e-4f)
        assertEquals("mute only ever dims", .1f, level(muted = true), 1e-4f)
        assertEquals(.06f, level(muted = true, night = true), 1e-4f)
    }

    @Test
    fun onlyOffIsBlack() {
        assertEquals(0f, level(off = true, muted = true), 0f)
        assertEquals(.01f, level(s.copy(nightBrightness = 0), night = true), 1e-4f)
        assertEquals(.01f, level(s.copy(nightBrightness = 0), dimmed = true), 1e-4f)
    }

    @Test
    fun pagesAreInSwipeOrderAndThereIsAlwaysOne() {
        assertEquals(listOf(Page.PC, Page.CLOCK, Page.GLUCOSE, Page.QUICK), pagesShown(Settings()))
        assertEquals(Page.entries, pagesShown(Settings(wheelPage = true, gamesPage = true, homePage = true), pcScreen = true))
        assertEquals("no glucose, no page for it", listOf(Page.PC, Page.CLOCK, Page.QUICK), pagesShown(Settings(glucoseEnabled = false)))
        assertEquals(listOf(Page.QUICK), pagesShown(Settings(clockPage = false, pcPage = false, quickPage = false, glucosePage = false)))
    }

    @Test
    fun theClockIsTheRestingPageWhileThereIsOne() {
        assertEquals(Page.CLOCK, restingPage(pagesShown(Settings()), Panel.GLUCOSE))
        val noClock = pagesShown(Settings(clockPage = false))
        assertEquals(Page.GLUCOSE, restingPage(noClock, Panel.GLUCOSE))
        assertEquals("the leftmost, when the page it opens on is hidden", Page.PC, restingPage(noClock, Panel.CLOCK))
    }
}
