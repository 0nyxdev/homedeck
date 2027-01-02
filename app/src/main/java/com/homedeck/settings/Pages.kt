package com.homedeck.settings

/** The pages. This order is what the automatic one is made from, see [pagesShown]. [tag] is how the instrumented tests find them. */
internal enum class Page(val tag: String, val shownWith: (Settings) -> Boolean) {
    /** Turned on in the companion, not in Settings. */
    SCREEN("panel-screen", { false }),
    NERDOCHAT("panel-nerdochat", { it.nerdoChatPage }),
    WHEEL("panel-wheel", { it.wheelPage }),
    PET("panel-pet", { it.petPage }),
    GAMES("panel-games", { it.gamesPage }),
    PC("panel-pc", { it.pcPage }),
    MUSIC("panel-music", { it.musicPage }),
    CLOCK("panel-clock", { it.clockPage }),
    GLUCOSE("panel-glucose", { it.glucoseEnabled && it.glucosePage }),
    HOME("panel-home", { it.homePage }),
    QUICK("panel-quick", { it.quickPage }),
}

/** A page's name as it is now, for a page order from before one was renamed. */
internal fun pageNamed(name: String) = if (name == "DOODLES") Page.NERDOCHAT.name else name

internal val Page.label get() = when (this) {
    Page.SCREEN -> "PC screen"
    Page.MUSIC -> "Now playing"
    Page.NERDOCHAT -> "NerdoChat"
    Page.PET -> "Pet"
    else -> BACKGROUND_PAGES.getValue(name)
}

/**
 * The pages to swipe through, left to right: the clock in the middle, or in [Settings.pageOrder] once there is one,
 * with pages it doesn't have at the end. Never empty: with every page turned off, the quick page still leads to Settings.
 */
internal fun pagesShown(s: Settings, pcScreen: Boolean = false): List<Page> {
    val shown = Page.entries.filter { if (it == Page.SCREEN) pcScreen else it.shownWith(s) }.ifEmpty { listOf(Page.QUICK) }
    val order = s.pageOrder.split(',')
    if (s.pageOrder.isNotEmpty()) return shown.sortedBy { page -> order.indexOf(page.name).takeIf { it >= 0 } ?: order.size }
    if (Page.CLOCK !in shown) return shown
    val others = shown - Page.CLOCK
    return others.take(others.size / 2) + Page.CLOCK + others.drop(others.size / 2)
}

/** The [Settings.pageOrder] with the page at [i] of [shown] and the one after it swapped. Hidden pages keep their place. */
internal fun swappedPages(order: String, shown: List<Page>, i: Int): String {
    val names = (order.split(',').filter { it.isNotEmpty() } + shown.map { it.name }).distinct().toMutableList()
    java.util.Collections.swap(names, names.indexOf(shown[i].name), names.indexOf(shown[i + 1].name))
    return names.joinToString(",")
}

internal val Panel.page get() = when (this) {
    Panel.CLOCK -> Page.CLOCK
    Panel.GLUCOSE -> Page.GLUCOSE
}

/** Where Home, Back and the idle return lead: the clock, or without one the page HomeDeck opens on. */
internal fun restingPage(shown: List<Page>, start: Panel): Page =
    if (Page.CLOCK in shown) Page.CLOCK else start.page.takeIf { it in shown } ?: shown.first()
