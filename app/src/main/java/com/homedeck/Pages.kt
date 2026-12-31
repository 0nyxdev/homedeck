package com.homedeck

import com.homedeck.settings.Panel
import com.homedeck.settings.Settings

/** The pages, in the order they are swiped through. [tag] is how the instrumented tests find them. */
internal enum class Page(val tag: String, val shownWith: (Settings) -> Boolean) {
    WHEEL("panel-wheel", { it.wheelPage }),
    GAMES("panel-games", { it.gamesPage }),
    /** Turned on in the companion, not in Settings. */
    SCREEN("panel-screen", { false }),
    PC("panel-pc", { it.pcPage }),
    CLOCK("panel-clock", { it.clockPage }),
    GLUCOSE("panel-glucose", { it.glucoseEnabled && it.glucosePage }),
    HOME("panel-home", { it.homePage }),
    QUICK("panel-quick", { it.quickPage }),
}

/** Never empty: with every page turned off, the quick page still leads to Settings. */
internal fun pagesShown(s: Settings, pcScreen: Boolean = false): List<Page> =
    Page.entries.filter { if (it == Page.SCREEN) pcScreen else it.shownWith(s) }.ifEmpty { listOf(Page.QUICK) }

internal val Panel.page get() = when (this) {
    Panel.CLOCK -> Page.CLOCK
    Panel.GLUCOSE -> Page.GLUCOSE
}

/** Where Home, Back and the idle return lead: the clock, or without one the page HomeDeck opens on. */
internal fun restingPage(shown: List<Page>, start: Panel): Page =
    if (Page.CLOCK in shown) Page.CLOCK else start.page.takeIf { it in shown } ?: shown.first()
