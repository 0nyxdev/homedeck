package com.homedeck

import com.homedeck.settings.Page
import com.homedeck.settings.Panel
import com.homedeck.settings.Settings
import com.homedeck.settings.pagesShown
import com.homedeck.settings.restingPage
import com.homedeck.settings.swappedPages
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
    fun someoneHereBrightensTheDayOnly() {
        assertEquals("over the room and the idle dimming", 1f, screenLevel(s, false, false, true, false, .5f, here = 1f), 1e-4f)
        assertEquals(.06f, screenLevel(s, false, true, false, false, 1f, here = 1f), 1e-4f)
        assertEquals("mute still dims", .1f, screenLevel(s, false, false, false, true, 1f, here = 1f), 1e-4f)
        assertEquals(0f, screenLevel(s, true, false, false, false, 1f, here = 1f), 0f)
    }

    @Test
    fun theBrightnessBarAllowsForTheRoom() {
        assertEquals(60, dayBrightnessFor(30, .5f))
        assertEquals("never past full", 100, dayBrightnessFor(80, .5f))
        assertEquals(.3f, level(s.copy(dayBrightnessPercent = dayBrightnessFor(30, .5f)), room = .5f), 1e-4f)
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
        val all = pagesShown(Settings(wheelPage = true, gamesPage = true, homePage = true), pcScreen = true)
        assertEquals(listOf(Page.SCREEN, Page.WHEEL, Page.GAMES, Page.CLOCK, Page.PC, Page.GLUCOSE, Page.HOME, Page.QUICK), all)
        assertEquals("no glucose, no page for it", listOf(Page.PC, Page.CLOCK, Page.QUICK), pagesShown(Settings(glucoseEnabled = false)))
        assertEquals(listOf(Page.QUICK), pagesShown(Settings(clockPage = false, pcPage = false, quickPage = false, glucosePage = false)))
    }

    @Test
    fun theTopButtonOnlyMutesWhatThereIsAndNeverUnseen() {
        val on = Settings(onboardingComplete = true, glucoseEnabled = true)
        assertEquals(TopButton.TOGGLE_MUTE, topButton(on, covered = false, muted = false))
        assertEquals(TopButton.WAKE, topButton(on, covered = true, muted = false))
        assertEquals("the button that muted it, and covered the screen, undoes both", TopButton.TOGGLE_MUTE,
            topButton(on.copy(muteScreenControl = true), covered = true, muted = true))
        val noGlucose = on.copy(glucoseEnabled = false)
        assertEquals(TopButton.WAKE, topButton(noGlucose, covered = true, muted = false))
        assertEquals(TopButton.TOGGLE_MUTE, topButton(noGlucose.copy(muteScreenControl = true), covered = false, muted = false))
        assertEquals(TopButton.TOGGLE_MUTE, topButton(on, covered = false, muted = true))
        assertEquals("setup", TopButton.WAKE, topButton(Settings(), covered = false, muted = false))
    }

    @Test
    fun topButtonLetsAndroidSleepWhenThereIsNothingToMute() {
        val settings = Settings(onboardingComplete = true, glucoseEnabled = false, muteScreenControl = false)
        assertEquals(TopButton.SLEEP, topButton(settings, covered = false, muted = false))
    }

    @Test
    fun pagesCanBeMoved() {
        val shown = pagesShown(Settings())
        val order = swappedPages("", shown, 1)
        assertEquals("PC,GLUCOSE,CLOCK,QUICK", order)
        assertEquals("a page the order doesn't have goes last", listOf(Page.PC, Page.GLUCOSE, Page.CLOCK, Page.QUICK, Page.GAMES),
            pagesShown(Settings(pageOrder = order, gamesPage = true)))
        val hidden = pagesShown(Settings(pageOrder = order, glucosePage = false))
        assertEquals(listOf(Page.PC, Page.CLOCK, Page.QUICK), hidden)
        assertEquals("a hidden page keeps its place", "CLOCK,GLUCOSE,PC,QUICK", swappedPages(order, hidden, 0))
    }

    @Test
    fun theClockIsTheRestingPageWhileThereIsOne() {
        assertEquals(Page.CLOCK, restingPage(pagesShown(Settings()), Panel.GLUCOSE))
        val noClock = pagesShown(Settings(clockPage = false))
        assertEquals(Page.GLUCOSE, restingPage(noClock, Panel.GLUCOSE))
        assertEquals("the leftmost, when the page it opens on is hidden", Page.PC, restingPage(noClock, Panel.CLOCK))
    }
}
