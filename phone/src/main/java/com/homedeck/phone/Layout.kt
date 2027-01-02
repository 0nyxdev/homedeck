package com.homedeck.phone

import com.homedeck.link.RemoteField

/** Where each setting goes, as in the companion's settings_layout.rs. One this app doesn't know goes under "More". */
internal class SettingsPage(val name: String, val about: String, val groups: List<Pair<String, List<String>>>)

private fun page(name: String, about: String, vararg groups: Pair<String, String>) =
    SettingsPage(name, about, groups.map { (title, keys) -> title to keys.split(' ') })

internal val SETTINGS_PAGES = listOf(
    page("Screen", "Theme, brightness, when it dims or turns off",
        "Appearance" to "themeMode nightStyle animationsEnabled",
        "Brightness" to "dayBrightnessPercent nightBrightness",
        "When idle" to "inactivityDimMinutes screenTimeoutMinutes",
        "Room light" to "ambientDim litRoomOverridesNight darkScreenOff darkScreenOffMinutes darkLux fullLux",
        "Camera cover" to "cameraCoverDims",
        "When someone is here" to "presenceBright presenceHoldMinutes",
        "Mute button" to "muteHours mutedBrightnessPercent muteScreenControl"),
    page("Quiet hours", "When the screen dims or turns off for the night",
        "Schedule" to "nightDimStartHour nightDimEndHour quietDays quietWeekendSeparate quietWeekendStartHour quietWeekendEndHour",
        "During quiet hours" to "blankDuringQuietHours",
        "Off hours" to "offHours offStartHour offEndHour"),
    page("Clock", "How it looks and what it shows",
        "Time" to "clock24h clockShowSeconds clockLeadingZero",
        "Style" to "clockStyle clockFont clockBold clockColorRgb",
        "Seasonal touches" to "seasonalTouches birthdays",
        "Background" to "clockBackdrop backgroundCLOCK backgroundPC backgroundHOME backgroundGLUCOSE backgroundGAMES backgroundWHEEL backgroundQUICK",
        "Shown with the clock" to "clockShowGlucose clockMediaControls clockWeather haWeatherEntity calendars"),
    page("Pages", "Which pages there are, and their order",
        "Navigation" to "defaultPanel autoReturnMinutes showPageIndicators",
        "Pages shown" to "clockPage pcPage quickPage glucosePage gamesPage wheelPage",
        "Order" to "pageOrder",
        "Now playing" to "musicPage musicOpens musicBars musicLyrics",
        "NerdoChat" to "nerdoChatPage nerdoChatOpens nerdoChatSounds nerdoChatColour",
        "Home page" to "homePage homeEntities homeGroups kumaUrl"),
    page("Glucose", "Readings, units, and what counts as low or high",
        "Readings" to "glucoseEnabled lluPatientId",
        "Levels" to "units urgentLowMgDl lowMgDl highMgDl",
        "Advanced" to "staleMinutes hysteresisMgDl pollIntervalSeconds historyRetentionDays"),
    page("Alarms", "When glucose alarms sound, and how",
        "Glucose alarms" to "alarmEnabled alarmHigh alarmNoData",
        "When alarms sound" to "alarmHoursMode alarmFromHour alarmToHour alarmWeekendSeparate alarmWeekendFromHour alarmWeekendToHour",
        "Volume and screen" to "alarmVolumePercent alarmStartFull alarmBrightnessPercent alarmSnoozeMinutes",
        "Sounds" to "alarmSoundURGENT_LOW alarmSoundLOW alarmSoundHIGH alarmSoundSTALE",
        "Phone in the room" to "alarmPhoneBluetooth alarmPhoneCheckSeconds"),
    page("Connections", "Home Assistant, the PC and updates",
        "PC" to "volumeKeysPc",
        "Home Assistant" to "haBaseUrl",
        "Updates" to "autoUpdate",
        "Remote support" to "remoteSupport"),
)

private const val GLUCOSE_ON = "glucoseEnabled"
private val aboutGlucose = setOf("clockShowGlucose", "glucosePage", "backgroundGLUCOSE")

internal fun glucoseOn(fields: List<RemoteField>) = fields.any { it.key == GLUCOSE_ON && it.value == "true" }

/** Whether changing it can change what alarms do, so that it is asked about first. */
internal fun needsConfirming(field: RemoteField, fields: List<RemoteField>) =
    field.key == GLUCOSE_ON || (glucoseOn(fields) && field.section in setOf("Glucose", "Alarms"))

/** The groups of [page] with the settings the Show has. With glucose off, only the switch for it is left of all that. */
internal fun placed(page: SettingsPage, fields: List<RemoteField>): List<Pair<String, List<RemoteField>>> {
    val on = glucoseOn(fields)
    val known = SETTINGS_PAGES.flatMap { p -> p.groups.flatMap { it.second } }.toSet()
    fun shown(f: RemoteField) = on || f.key == GLUCOSE_ON || (page.name != "Glucose" && page.name != "Alarms" && f.key !in aboutGlucose)
    val more = fields.filter { it.key !in known && (SETTINGS_PAGES.firstOrNull { p -> p.name == it.section } ?: SETTINGS_PAGES.last()) == page }
    return (page.groups.map { (title, keys) -> title to keys.mapNotNull { k -> fields.firstOrNull { it.key == k } } } + ("More" to more))
        .map { (title, found) -> title to found.filter(::shown) }.filter { it.second.isNotEmpty() }
}

/** [order] with [page] and its neighbour among [shown] swapped. Hidden pages keep their place, as on the Show. */
internal fun swapped(order: String, shown: List<String>, page: Int): String {
    val names = (order.split(',').filter { it.isNotEmpty() } + shown).distinct().toMutableList()
    java.util.Collections.swap(names, names.indexOf(shown[page]), names.indexOf(shown[page + 1]))
    return names.joinToString(",")
}

/** The [options] of an order setting as [order] has them; those it doesn't have are last. */
internal fun inOrder(order: String, options: List<String>): List<String> = order.split(',').let { o ->
    if (order.isEmpty()) options else options.sortedBy { name -> o.indexOf(name).takeIf { it >= 0 } ?: o.size }
}
