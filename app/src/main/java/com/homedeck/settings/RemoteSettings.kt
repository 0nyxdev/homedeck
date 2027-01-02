package com.homedeck.settings

import com.homedeck.alarm.AlarmType
import com.homedeck.alarm.BUILT_IN_SOUND
import com.homedeck.alarm.soundChoices
import com.homedeck.alarm.soundLabel
import com.homedeck.glucose.GlucoseUnit
import com.homedeck.glucose.formatGlucose
import com.homedeck.link.RemoteField
import com.homedeck.link.RemoteOption
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull

/*
 * The settings the PC companion and the phone app can edit, described once here so they render them
 * without knowing HomeDeck. Logins and tokens stay on the device: they are never sent or accepted.
 * Values travel as text; [applyRemoteEdits] parses them and runs the same validation as the settings screen.
 */

private class Spec(
    val key: String,
    val section: String,
    val label: String,
    val type: String,
    val unit: (Settings) -> String = { "" },
    val options: (Settings, Map<String, String>, List<String>) -> List<RemoteOption> = { _, _, _ -> emptyList() },
    val get: (Settings) -> String,
    val limits: IntRange? = null,
    val set: (Settings, String) -> Settings,
)

private fun bool(key: String, section: String, label: String, get: (Settings) -> Boolean, set: Settings.(Boolean) -> Settings) =
    Spec(key, section, label, "bool", get = { get(it).toString() }, set = { s, v ->
        s.set(v.toBooleanStrictOrNull() ?: throw IllegalArgumentException("$label must be on or off"))
    })

private fun number(key: String, section: String, label: String, unit: String, limits: IntRange, get: (Settings) -> Int, set: Settings.(Int) -> Settings) =
    Spec(key, section, label, "number", unit = { unit }, limits = limits, get = { get(it).toString() }, set = { s, v ->
        s.set(v.trim().toIntOrNull() ?: throw IllegalArgumentException("$label must be a whole number"))
    })

private inline fun <reified E : Enum<E>> choice(
    key: String, section: String, label: String, crossinline text: (E) -> String,
    noinline get: (Settings) -> E, noinline set: Settings.(E) -> Settings,
) = Spec(key, section, label, "choice",
    options = { _, _, _ -> enumValues<E>().map { RemoteOption(it.name, text(it)) } },
    get = { get(it).name },
    set = { s, v -> s.set(enumValues<E>().firstOrNull { it.name == v } ?: throw IllegalArgumentException("Unknown $label")) })

private fun threshold(key: String, label: String, get: (Settings) -> Int, set: Settings.(Int) -> Settings) =
    Spec(key, "Glucose", label, "text", unit = { if (it.units == GlucoseUnit.MMOL) "mmol/L" else "mg/dL" },
        get = { formatGlucose(get(it).toDouble(), it.units) },
        set = { s, v ->
            s.set(typedThreshold(v, get(s), s.units) ?: throw IllegalArgumentException("$label must be a number"))
        })

private val hourOptions = (0..23).map { RemoteOption(it.toString(), "%02d:00".format(it)) }

private fun hour(key: String, section: String, label: String, get: (Settings) -> Int, set: Settings.(Int) -> Settings) =
    Spec(key, section, label, "choice", options = { _, _, _ -> hourOptions }, get = { get(it).toString() }, set = { s, v ->
        s.set(v.trim().toIntOrNull() ?: throw IllegalArgumentException("$label must be an hour, 0-23"))
    })

private fun sound(type: AlarmType, label: String) =
    Spec("alarmSound" + type.name, "Alarms", label, "choice",
        options = { s, _, files -> soundChoices(s.alarmSounds[type] ?: BUILT_IN_SOUND, files).map { RemoteOption(it, soundLabel(it, files)) } },
        get = { it.alarmSounds[type] ?: BUILT_IN_SOUND }, set = { s, v -> s.withAlarmSound(type, v) })

private fun background(key: String): Spec {
    val page = key.removePrefix("background")
    return bool(key, "Display", "Behind the ${BACKGROUND_PAGES.getValue(page).replaceFirstChar { if (page == "PC") it else it.lowercaseChar() }} page",
        { page in it.backgroundPages }) { withBackground(page, it) }
}

private val specs: List<Spec> = listOf(
    choice<ThemeMode>("themeMode", "Display", "Theme", ::themeLabel, { it.themeMode }) { copy(themeMode = it) },
    choice<NightStyle>("nightStyle", "Display", "Night look", { if (it == NightStyle.RED) "Red" else "Dimmed colour" },
        { it.nightStyle }) { copy(nightStyle = it) },
    number("dayBrightnessPercent", "Display", "Day brightness", "%", SettingsLimits.BRIGHTNESS, { it.dayBrightnessPercent }) { copy(dayBrightnessPercent = it) },
    number("nightBrightness", "Display", "Night brightness", "%", SettingsLimits.PERCENT, { it.nightBrightness }) { copy(nightBrightness = it) },
    hour("nightDimStartHour", "Display", "Quiet hours start", { it.nightDimStartHour }) { copy(nightDimStartHour = it) },
    hour("nightDimEndHour", "Display", "Quiet hours end", { it.nightDimEndHour }) { copy(nightDimEndHour = it) },
    Spec("quietDays", "Display", "Quiet hours on", "days",
        get = { s -> java.time.DayOfWeek.entries.joinToString("") { if (quietDayOn(s.quietDays, it)) "1" else "0" } },
        set = { s, v ->
            val t = v.trim()
            require(t.length == 7 && t.all { it == '0' || it == '1' }) { "Quiet days must be seven 0/1 flags, Monday first" }
            s.copy(quietDays = t.foldIndexed(0) { i, acc, c -> if (c == '1') acc or (1 shl i) else acc })
        }),
    bool("quietWeekendSeparate", "Display", "Different quiet hours at the weekend", { it.quietWeekendSeparate }) { copy(quietWeekendSeparate = it) },
    hour("quietWeekendStartHour", "Display", "Weekend quiet hours start", { it.quietWeekendStartHour }) { copy(quietWeekendStartHour = it) },
    hour("quietWeekendEndHour", "Display", "Weekend quiet hours end", { it.quietWeekendEndHour }) { copy(quietWeekendEndHour = it) },
    bool("blankDuringQuietHours", "Display", "Screen off in quiet hours", { it.blankDuringQuietHours }) { copy(blankDuringQuietHours = it) },
    bool("offHours", "Display", "Turn the screen off at set hours", { it.offHours }) { copy(offHours = it) },
    hour("offStartHour", "Display", "Screen off from", { it.offStartHour }) { copy(offStartHour = it) },
    hour("offEndHour", "Display", "Screen off until", { it.offEndHour }) { copy(offEndHour = it) },
    bool("ambientDim", "Display", "Dim with room light", { it.ambientDim }) { copy(ambientDim = it) },
    bool("cameraCoverDims", "Display", "Dim while the camera cover is closed", { it.cameraCoverDims }) { copy(cameraCoverDims = it) },
    bool("litRoomOverridesNight", "Display", "Lit room overrides night and off hours", { it.litRoomOverridesNight }) { copy(litRoomOverridesNight = it) },
    bool("presenceBright", "Display", "Full brightness when someone is here (camera)", { it.presenceBright }) { copy(presenceBright = it) },
    number("presenceHoldMinutes", "Display", "Nobody here after", "min", SettingsLimits.PRESENCE_HOLD_MINUTES, { it.presenceHoldMinutes }) { copy(presenceHoldMinutes = it) },
    bool("darkScreenOff", "Display", "Screen off in the dark", { it.darkScreenOff }) { copy(darkScreenOff = it) },
    number("darkScreenOffMinutes", "Display", "In the dark, screen off after", "min", SettingsLimits.DARK_OFF_MINUTES, { it.darkScreenOffMinutes }) { copy(darkScreenOffMinutes = it) },
    number("darkLux", "Display", "Dark below", "lux", SettingsLimits.DARK_LUX, { it.darkLux }) { copy(darkLux = it) },
    number("fullLux", "Display", "Full brightness from", "lux", SettingsLimits.FULL_LUX, { it.fullLux }) { copy(fullLux = it) },
    number("inactivityDimMinutes", "Display", "Dim when idle after (0 = off)", "min", SettingsLimits.INACTIVITY_MINUTES, { it.inactivityDimMinutes }) { copy(inactivityDimMinutes = it) },
    number("screenTimeoutMinutes", "Display", "Screen off when idle after (0 = off)", "min", SettingsLimits.SCREEN_TIMEOUT_MINUTES, { it.screenTimeoutMinutes }) { copy(screenTimeoutMinutes = it) },
    bool("clock24h", "Display", "24-hour clock", { it.clock24h }) { copy(clock24h = it) },
    bool("clockShowSeconds", "Display", "Clock seconds", { it.clockShowSeconds }) { copy(clockShowSeconds = it) },
    bool("clockLeadingZero", "Display", "Clock leading zero", { it.clockLeadingZero }) { copy(clockLeadingZero = it) },
    bool("clockBold", "Display", "Bold clock", { it.clockBold }) { copy(clockBold = it) },
    choice<ClockStyle>("clockStyle", "Display", "Clock style", { it.label }, { it.clockStyle }) { copy(clockStyle = it) },
    choice<ClockFont>("clockFont", "Display", "Clock font", { it.name.lowercase().replaceFirstChar(Char::uppercase) },
        { it.clockFont }) { copy(clockFont = it) },
    choice<ClockBackdrop>("clockBackdrop", "Display", "Background", ::backdropLabel, { it.clockBackdrop }) { copy(clockBackdrop = it) },
    bool("clockSeasonOn", "Display", "Seasons on the clock", { it.clockSeasonOn }) { copy(clockSeasonOn = it) },
    choice<ClockSeason>("clockSeason", "Display", "Season", { it.label }, { it.clockSeason }) { copy(clockSeason = it) },
    background("backgroundCLOCK"),
    background("backgroundPC"),
    background("backgroundHOME"),
    background("backgroundGLUCOSE"),
    background("backgroundGAMES"),
    background("backgroundWHEEL"),
    background("backgroundQUICK"),
    Spec("clockColorRgb", "Display", "Clock colour (hex RRGGBB, blank = theme)", "text",
        get = { s -> s.clockColorRgb?.let { "%06X".format(it) }.orEmpty() },
        set = { s, v ->
            val hex = v.trim().removePrefix("#")
            s.copy(clockColorRgb = if (hex.isEmpty()) null else hex.takeIf { it.length == 6 }?.toIntOrNull(16)
                ?: throw IllegalArgumentException("Clock colour must be a hex value RRGGBB"))
        }),
    bool("clockShowGlucose", "Display", "Glucose on clock", { it.clockShowGlucose }) { copy(clockShowGlucose = it) },
    bool("showPageIndicators", "Display", "Page dots", { it.showPageIndicators }) { copy(showPageIndicators = it) },
    Spec("pageOrder", "Screens", "Page order (left to right, with the clock in the middle until you move a page)", "order",
        get = { it.pageOrder },
        set = { s, v ->
            val names = v.split(',').map { pageNamed(it.trim()) }.filter { it.isNotEmpty() }
            require(names.distinct() == names && names.all { n -> Page.entries.any { it.name == n } }) { "Unknown page in the page order" }
            s.copy(pageOrder = names.joinToString(","))
        }),
    bool("animationsEnabled", "Display", "Animations", { it.animationsEnabled }) { copy(animationsEnabled = it) },

    bool("glucoseEnabled", "Glucose", "Glucose readings and alarms (off = no alarms at all, not even urgent low)", { it.glucoseEnabled }) { copy(glucoseEnabled = it) },
    choice<GlucoseUnit>("units", "Glucose", "Units", { if (it == GlucoseUnit.MMOL) "mmol/L" else "mg/dL" }, { it.units }) { copy(units = it) },
    threshold("urgentLowMgDl", "Urgent low", { it.urgentLowMgDl }) { copy(urgentLowMgDl = it) },
    threshold("lowMgDl", "Low", { it.lowMgDl }) { copy(lowMgDl = it) },
    threshold("highMgDl", "High", { it.highMgDl }) { copy(highMgDl = it) },
    Spec("lluPatientId", "Glucose", "Patient ID (blank = first connection)", "text",
        get = { it.lluPatientId }, set = { s, v -> s.copy(lluPatientId = v.trim()) }),
    number("staleMinutes", "Glucose", "Stale after", "min", SettingsLimits.STALE_MINUTES, { it.staleMinutes }) { copy(staleMinutes = it) },
    number("hysteresisMgDl", "Glucose", "Hysteresis", "mg/dL", SettingsLimits.HYSTERESIS_MGDL, { it.hysteresisMgDl }) { copy(hysteresisMgDl = it) },
    number("pollIntervalSeconds", "Glucose", "Check every", "sec", SettingsLimits.POLL_SECONDS, { it.pollIntervalSeconds }) { copy(pollIntervalSeconds = it) },
    number("historyRetentionDays", "Glucose", "Keep history", "days", SettingsLimits.HISTORY_DAYS, { it.historyRetentionDays }) { copy(historyRetentionDays = it) },

    bool("alarmEnabled", "Alarms", "Glucose alarms", { it.alarmEnabled }) { copy(alarmEnabled = it) },
    bool("alarmHigh", "Alarms", "High alarm", { it.alarmHigh }) { copy(alarmHigh = it) },
    bool("alarmNoData", "Alarms", "No-data alarm (off = nothing sounds when readings stop, so a low can go unnoticed)", { it.alarmNoData }) { copy(alarmNoData = it) },
    Spec("alarmHoursMode", "Alarms", "Alarms sound (urgent low always sounds)", "choice",
        options = { _, _, _ -> AlarmHoursMode.entries.map { RemoteOption(it.name, it.label) } },
        get = { it.alarmHoursMode.name },
        set = { s, v -> s.withAlarmHoursMode(AlarmHoursMode.entries.firstOrNull { it.name == v } ?: throw IllegalArgumentException("Unknown alarm hours")) }),
    hour("alarmFromHour", "Alarms", "Alarms from", { it.alarmFromHour }) { copy(alarmFromHour = it) },
    hour("alarmToHour", "Alarms", "Alarms until", { it.alarmToHour }) { copy(alarmToHour = it) },
    bool("alarmWeekendSeparate", "Alarms", "Different hours at the weekend", { it.alarmWeekendSeparate }) { copy(alarmWeekendSeparate = it) },
    hour("alarmWeekendFromHour", "Alarms", "Weekend alarms from", { it.alarmWeekendFromHour }) { copy(alarmWeekendFromHour = it) },
    hour("alarmWeekendToHour", "Alarms", "Weekend alarms until", { it.alarmWeekendToHour }) { copy(alarmWeekendToHour = it) },
    Spec("muteHours", "Alarms", "Mute button lasts", "choice",
        options = { _, _, _ -> MUTE_HOUR_CHOICES.map { RemoteOption(it.toString(), muteLengthLabel(it)) } },
        get = { it.muteHours.toString() },
        set = { s, v -> s.copy(muteHours = v.toIntOrNull()?.takeIf { it in MUTE_HOUR_CHOICES } ?: throw IllegalArgumentException("Unknown mute length")) }),
    number("mutedBrightnessPercent", "Alarms", "Screen brightness while muted (100 = unchanged)", "%", SettingsLimits.BRIGHTNESS, { it.mutedBrightnessPercent }) { copy(mutedBrightnessPercent = it) },
    bool("muteScreenControl", "Alarms", "Mute button also turns off the screen and media sound", { it.muteScreenControl }) { copy(muteScreenControl = it) },
    Spec("alarmPhoneBluetooth", "Alarms", "Only alarm when this phone is in the room", "choice",
        options = { s, paired, _ ->
            listOf(RemoteOption("", "Off (always alarm)")) +
                (paired.keys + listOfNotNull(s.alarmPhoneBluetooth.takeIf { it.isNotEmpty() }))
                    .distinct().map { RemoteOption(it, paired[it] ?: it) }
        },
        get = { it.alarmPhoneBluetooth }, set = { s, v -> s.copy(alarmPhoneBluetooth = v.trim()) }),
    number("alarmPhoneCheckSeconds", "Alarms", "Check phone every (two missed checks pause alarms)", "sec", SettingsLimits.PHONE_CHECK_SECONDS, { it.alarmPhoneCheckSeconds }) { copy(alarmPhoneCheckSeconds = it) },
    number("alarmVolumePercent", "Alarms", "Alarm volume", "%", SettingsLimits.PERCENT, { it.alarmVolumePercent }) { copy(alarmVolumePercent = it) },
    bool("alarmStartFull", "Alarms", "Start at full volume (off = builds up over a minute)", { it.alarmStartFull }) { copy(alarmStartFull = it) },
    sound(AlarmType.URGENT_LOW, "Urgent low sound"),
    sound(AlarmType.LOW, "Low sound"),
    sound(AlarmType.HIGH, "High sound"),
    sound(AlarmType.STALE, "No data sound"),
    number("alarmBrightnessPercent", "Alarms", "Alarm screen brightness", "%", SettingsLimits.BRIGHTNESS, { it.alarmBrightnessPercent }) { copy(alarmBrightnessPercent = it) },
    number("alarmSnoozeMinutes", "Alarms", "Snooze", "min", SettingsLimits.SNOOZE_MINUTES, { it.alarmSnoozeMinutes }) { copy(alarmSnoozeMinutes = it) },

    Spec("defaultPanel", "Screens", "Start on", "choice",
        options = { _, _, _ -> Panel.entries.map { RemoteOption(it.name, panelLabel(it)) } },
        get = { it.defaultPanel.name },
        set = { s, v -> s.copy(defaultPanel = Panel.entries.firstOrNull { it.name == v }
            ?: throw IllegalArgumentException("Unknown start screen")) }),
    number("autoReturnMinutes", "Screens", "Return to start after (0 = off)", "min", SettingsLimits.AUTO_RETURN_MINUTES, { it.autoReturnMinutes }) { copy(autoReturnMinutes = it) },
    bool("clockPage", "Screens", "Clock page", { it.clockPage }) { copy(clockPage = it) },
    bool("pcPage", "Screens", "PC page", { it.pcPage }) { copy(pcPage = it) },
    bool("quickPage", "Screens", "Quick controls page", { it.quickPage }) { copy(quickPage = it) },
    bool("glucosePage", "Screens", "Glucose page (alarms don't depend on it)", { it.glucosePage }) { copy(glucosePage = it) },

    Spec("haBaseUrl", "Connections", "Home Assistant URL (a new one needs signing in again)", "text", get = { it.haBaseUrl }, set = { s, v -> s.copy(haBaseUrl = v.trim()) }),
    bool("clockWeather", "Connections", "Weather on clock (from Home Assistant)", { it.haWeatherEntity.isNotBlank() }) { withClockWeather(it) },
    Spec("haWeatherEntity", "Connections", "Weather entity (auto, or one such as weather.home)", "text",
        get = { it.haWeatherEntity }, set = { s, v -> s.copy(haWeatherEntity = v.trim()) }),
    // Not exported: the links are keys.
    Spec("calendars", "Connections", "Calendar links (the private iCal link from Google or Outlook, blank = off)", "text",
        get = { it.calendars }, set = { s, v -> s.copy(calendars = v.trim()) }),
    bool("clockMediaControls", "Connections", "PC media controls on clock", { it.clockMediaControls }) { copy(clockMediaControls = it) },
    bool("remoteSupport", "Connections", "Remote support (Tailscale)", { it.remoteSupport }) { copy(remoteSupport = it) },
    bool("volumeKeysPc", "Connections", "Volume buttons control the PC while its music shows", { it.volumeKeysPc }) { copy(volumeKeysPc = it) },
    bool("autoUpdate", "Connections", "Update the Echo Show by itself (when no alarm is on and nobody is using it)", { it.autoUpdate }) { copy(autoUpdate = it) },
    bool("gamesPage", "Connections", "Games page", { it.gamesPage }) { copy(gamesPage = it) },
    bool("wheelPage", "Connections", "Game wheel page, for picking a game with friends", { it.wheelPage }) { copy(wheelPage = it) },
    bool("petPage", "Connections", "Pet page, with a dog or cat to look after", { it.petPage }) { copy(petPage = it) },
    bool("musicPage", "Connections", "Now playing page, for the music on the PC", { it.musicPage }) { copy(musicPage = it) },
    bool("musicOpens", "Connections", "Open it when music starts", { it.musicOpens }) { copy(musicOpens = it) },
    bool("musicBars", "Connections", "Bars that move with the music", { it.musicBars }) { copy(musicBars = it) },
    bool("musicLyrics", "Connections", "Lyrics (from lrclib.net, which sees the artist and title)", { it.musicLyrics }) { copy(musicLyrics = it) },
    bool("nerdoChatPage", "Connections", "NerdoChat page, for drawing to friends", { it.nerdoChatPage }) { copy(nerdoChatPage = it) },
    bool("nerdoChatOpens", "Connections", "Open it when a message arrives", { it.nerdoChatOpens }) { copy(nerdoChatOpens = it) },
    bool("nerdoChatSounds", "Connections", "NerdoChat sounds (never in quiet hours)", { it.nerdoChatSounds }) { copy(nerdoChatSounds = it) },
    choice<NerdoChatColour>("nerdoChatColour", "Connections", "Your NerdoChat colour", { it.label }, { it.nerdoChatColour }) { copy(nerdoChatColour = it) },
    bool("homePage", "Connections", "Home page, with Home Assistant and Uptime Kuma", { it.homePage }) { copy(homePage = it) },
    Spec("homeEntities", "Connections", "Home Assistant entities to show (e.g. light.desk, climate.home)", "text",
        get = { it.homeEntities }, set = { s, v -> s.copy(homeEntities = v.trim()) }),
    Spec("homeGroups", "Connections", "Home page groups (e.g. Office: light.desk, light.ceiling; Bedroom: switch.lamp)", "text",
        get = { it.homeGroups }, set = { s, v -> s.copy(homeGroups = v.trim()) }),
    Spec("kumaUrl", "Connections", "Uptime Kuma status page (e.g. http://host:3001/status/main, blank = off)", "text",
        get = { it.kumaUrl }, set = { s, v -> s.copy(kumaUrl = v.trim()) }),
)

/**
 * Every companion-editable setting with its current value. [pairedPhones] maps Bluetooth address to name.
 * [soundFiles] are the alarm sounds on the device.
 * [pcScreen] is whether the page for the PC's screen is on.
 * Remote support is listed only where it can work ([remoteSupport]: HomeDeck is device owner, Tailscale installed).
 */
internal fun remoteFields(
    s: Settings,
    pairedPhones: Map<String, String>,
    remoteSupport: Boolean = false,
    soundFiles: List<String> = emptyList(),
    pcScreen: Boolean = false,
): List<RemoteField> =
    specs.filter { remoteSupport || it.key != "remoteSupport" }.map {
    val options = if (it.key == "pageOrder") pagesShown(s.copy(pageOrder = ""), pcScreen).map { p -> RemoteOption(p.name, p.label) }
        else it.options(s, pairedPhones, soundFiles)
    RemoteField(it.key, it.section, it.label, it.type, it.get(s), it.unit(s), options, it.limits?.first, it.limits?.last)
}

/**
 * What an exported config file carries. No logins, patient ID, thresholds, alarm behaviour or
 * onboarding flag: a file shared between devices must not change who is monitored or how alarms sound.
 * That includes the phone that pauses alarms: another home's phone would always count as away.
 * Nor which of the usual pages are hidden: a file from before they could be would bring them all back.
 */
private val exportKeys = setOf(
    "units", "haBaseUrl", "clock24h", "clockShowSeconds",
    "clockLeadingZero", "clockStyle", "clockSeasonOn", "clockSeason", "clockFont", "clockBold", "clockBackdrop", "clockColorRgb", "clockShowGlucose",
    "clockMediaControls", "showPageIndicators", "pageOrder", "animationsEnabled", "themeMode", "nightStyle", "defaultPanel",
    "autoReturnMinutes", "nightDimStartHour", "nightDimEndHour", "nightBrightness", "dayBrightnessPercent",
    "alarmBrightnessPercent", "inactivityDimMinutes", "screenTimeoutMinutes", "blankDuringQuietHours", "offHours", "offStartHour", "offEndHour",
    "ambientDim", "cameraCoverDims", "litRoomOverridesNight", "darkScreenOff", "darkLux", "fullLux", "haWeatherEntity", "volumeKeysPc", "gamesPage", "wheelPage", "petPage", "musicPage", "musicOpens", "musicBars", "musicLyrics", "nerdoChatPage", "nerdoChatOpens", "nerdoChatSounds", "nerdoChatColour", "autoUpdate",
    "homePage", "homeEntities", "homeGroups", "kumaUrl",
    "quietDays", "quietWeekendSeparate", "quietWeekendStartHour", "quietWeekendEndHour", "darkScreenOffMinutes",
) + BACKGROUND_PAGES.keys.map { "background$it" }

/** The exportable settings as typed JSON values. */
internal fun exportSettings(s: Settings): JsonObject = buildJsonObject {
    for (spec in specs) if (spec.key in exportKeys) {
        val v = spec.get(s)
        put(spec.key, when (spec.type) {
            "bool" -> JsonPrimitive(v.toBoolean())
            "number" -> JsonPrimitive(v.toInt())
            else -> JsonPrimitive(v)
        })
    }
}

/** Applies an exported file over [current]; a field the file omits returns to its default. Other keys are ignored. */
internal fun importSettings(current: Settings, file: JsonObject): Result<Settings> {
    val defaults = specs.filter { it.key in exportKeys }.associate { it.key to it.get(Settings()) }
    // Files from before 2027.1.7 have NerdoChat under its old name, Doodles.
    val values = file.mapKeys { (key, _) -> key.replaceFirst(Regex("^doodle"), "nerdoChat") }.filterKeys { it in exportKeys }.mapValues { (key, v) ->
        val p = v as? JsonPrimitive ?: throw IllegalArgumentException("Bad value for $key")
        when {
            p is JsonNull -> ""
            // Version 1 files wrote the clock colour as a number.
            key == "clockColorRgb" && !p.isString -> p.longOrNull?.let { "%06X".format(it) } ?: p.content
            else -> p.content
        }
    }
    return applyRemoteEdits(current, defaults + values)
}

/**
 * Applies edits by key, all or nothing. Unknown keys are rejected; the result passes the same
 * validation as the settings screen. Units apply before thresholds, so "units + new low" reads the low in the new unit.
 */
internal fun applyRemoteEdits(current: Settings, edits: Map<String, String>): Result<Settings> = runCatching {
    edits.keys.firstOrNull { key -> specs.none { it.key == key } }?.let { throw IllegalArgumentException("Unknown setting $it") }
    var s = current
    for (spec in specs) edits[spec.key]?.let { s = spec.set(s, it) }
    s.validationError()?.let { throw IllegalArgumentException(it) }
    s.glucoseSetupAfter(current)
}
