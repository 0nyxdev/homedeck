package com.homedeck.settings

import com.homedeck.agenda.calendarLinksSound
import com.homedeck.alarm.AlarmType
import com.homedeck.alarm.BUILT_IN_SOUND
import com.homedeck.alarm.validSoundName
import com.homedeck.glucose.GlucoseUnit
import com.homedeck.glucose.MGDL_PER_MMOL
import com.homedeck.glucose.formatGlucose
import com.homedeck.home.AUTO_WEATHER
import com.homedeck.home.kumaApi
import kotlin.math.roundToInt

/**
 * Turning glucose on with no login saved (it was skipped in setup) goes back to setup, so the alarm levels
 * are confirmed before anything relies on them. With a login it just carries on as it was.
 */
internal fun Settings.glucoseSetupAfter(before: Settings): Settings =
    if (glucoseEnabled && !before.glucoseEnabled && !before.lluEmailPresent) copy(onboardingComplete = false) else this

enum class Panel { CLOCK, GLUCOSE }
enum class ThemeMode { AUTO, DAY, NIGHT }

/** Night look: the normal range colours dimmed (default, readable), or all-red for dark adaptation. */
enum class NightStyle { DIM_COLOUR, RED }

/** Whose message it is. The companion knows them by number, so keep the order. */
enum class NerdoChatColour(val label: String, val argb: Int) {
    GREY_BLUE("Grey blue", 0xFF61829A.toInt()), BROWN("Brown", 0xFFBA4900.toInt()), RED("Red", 0xFFFB0018.toInt()), PINK("Pink", 0xFFFB8AFB.toInt()),
    ORANGE("Orange", 0xFFFB9200.toInt()), YELLOW("Yellow", 0xFFF3E300.toInt()), LIME("Lime", 0xFFAAFB00.toInt()), GREEN("Green", 0xFF00FB00.toInt()),
    DARK_GREEN("Dark green", 0xFF00A238.toInt()), MINT("Mint", 0xFF49DB8A.toInt()), LIGHT_BLUE("Light blue", 0xFF30BAF3.toInt()), BLUE("Blue", 0xFF0059F3.toInt()),
    NAVY("Navy", 0xFF000092.toInt()), PURPLE("Purple", 0xFF8A00D3.toInt()), VIOLET("Violet", 0xFFD300EB.toInt()), MAGENTA("Magenta", 0xFFFB0092.toInt()),
}
enum class ClockFont { SANS, SERIF, MONO }
enum class ClockStyle(val label: String) {
    PLAIN("Classic"), FLIP("Flip clock"), ANALOGUE("Analogue"), SEGMENTS("LED segments"), DOTS("Dot matrix"), PIXEL("Retro pixels"), NIXIE("Nixie tubes"), NEON("Neon sign"), BUBBLE("Bubble"),
    DUO("Bold and light"), OUTLINE("Outline"), HANDHELD("Handheld"), TERMINAL("Terminal"), RINGS("Rings"), WORDS("In words"), WORD_GRID("Word grid"), BINARY("Binary"),
    DIGITAL_WATCH("Digital watch"), GREEN_SCREEN("Green screen"), ARCADE("Arcade"), BRICKS("Bricks"), SYNTHWAVE("Synthwave"), GLITCH("Glitch"), DRUMS("Rolling drums"), DICE("Dice"),
    SUNSET("Sunset"), STICKER("Sticker"), FILLING("Filling up"), ORBIT("Orbit"), BARS("Progress bars"), ROMAN("Roman numerals"), HANDWRITTEN("Handwritten"),
    GLASS("Glass"), PILLS("Pills"), HAIRLINE("Hairline"), NARROW("Tall and narrow"), DOT_RING("Dot ring"), ONE_HAND("One hand"),
}
/** What falls and piles up on the clock page. */
enum class ClockSeason(val label: String) { AUTO("By the time of year"), WINTER("Winter snow"), SPRING("Spring petals"), SUMMER("Summer rain"), AUTUMN("Autumn leaves") }
enum class ClockBackdrop { NONE, AURORA, STARS, PICTURE }

/** The pages that can have the background, by the name of their Page, with what Settings calls them. */
internal val BACKGROUND_PAGES = linkedMapOf(
    "CLOCK" to "Clock", "PC" to "PC", "HOME" to "Home", "GLUCOSE" to "Glucose", "GAMES" to "Games", "WHEEL" to "Game wheel", "QUICK" to "Quick controls",
)

internal fun Settings.withBackground(page: String, on: Boolean): Settings =
    copy(backgroundPages = if (on) backgroundPages + page else backgroundPages - page)

/** Inclusive ranges enforced by [Settings.validationError] and clamped on load. */
object SettingsLimits {
    val THRESHOLD_MGDL = 20..600
    val STALE_MINUTES = 1..240
    val HYSTERESIS_MGDL = 0..30
    val SNOOZE_MINUTES = 1..120
    val PHONE_CHECK_SECONDS = 60..600
    val PERCENT = 0..100
    val BRIGHTNESS = 1..100
    val POLL_SECONDS = 30..300
    val HISTORY_DAYS = 1..365
    val AUTO_RETURN_MINUTES = 0..60
    val INACTIVITY_MINUTES = 0..120
    val DARK_LUX = 0..100
    val DARK_OFF_MINUTES = 1..60
    val PRESENCE_HOLD_MINUTES = 1..60
    val DAYS = 0..ALL_DAYS
    val FULL_LUX = 2..2000
    val SCREEN_TIMEOUT_MINUTES = 0..120
    val HOURS = 0..23
    val RGB = 0..0xFFFFFF
}

/**
 * All non-secret settings. Glucose thresholds are canonical mg/dL.
 * Every new field has a default, so existing `Settings()` callers keep compiling.
 * 0 minutes for [inactivityDimMinutes], [screenTimeoutMinutes] and [autoReturnMinutes] means off.
 */
data class Settings(
    val onboardingComplete: Boolean = false,
    /** Off: no polling, no readings and no alarms at all, urgent low included. */
    val glucoseEnabled: Boolean = true,
    val units: GlucoseUnit = GlucoseUnit.MMOL,
    val lluEmailPresent: Boolean = false,
    val lluPatientId: String = "",
    val haBaseUrl: String = "",
    /** A Home Assistant weather entity (weather.home) shown on the clock, or [AUTO_WEATHER]; blank shows none. */
    val haWeatherEntity: String = "",
    /** The Show's volume buttons change the PC's volume while PC music is on screen. */
    val volumeKeysPc: Boolean = true,
    /** Install new HomeDeck releases by itself while nobody is using the Show. */
    val autoUpdate: Boolean = true,
    /** Adds a page left of the PC page with the games installed on the PC. */
    val gamesPage: Boolean = false,
    /** Adds the game wheel, shared with friends through the PC companion. */
    val wheelPage: Boolean = false,
    /** Adds a page with a pixel dog or cat to look after. */
    val petPage: Boolean = false,
    /** Adds a page for what the PC plays. */
    val musicPage: Boolean = false,
    /** That page opens from the clock when music starts, and closes when it stops. */
    val musicOpens: Boolean = true,
    val musicBars: Boolean = true,
    /** Asks lrclib.net for the words, which tells it the artist and title. */
    val musicLyrics: Boolean = false,
    /** Adds a page to draw and write to the wheel's friends on. */
    val nerdoChatPage: Boolean = false,
    /** That page opens from the clock when a friend sends something. */
    val nerdoChatOpens: Boolean = false,
    /** Never in quiet hours, whatever this says. */
    val nerdoChatSounds: Boolean = true,
    val nerdoChatColour: NerdoChatColour = NerdoChatColour.BLUE,
    val clockPage: Boolean = true,
    val pcPage: Boolean = true,
    val quickPage: Boolean = true,
    val glucosePage: Boolean = true,
    /** Blanks the display and mutes media while the physical mute mode is active. */
    val muteScreenControl: Boolean = false,
    /** Adds a page with [homeEntities] from Home Assistant and the state of [kumaUrl]. */
    val homePage: Boolean = false,
    /** Home Assistant entity ids, in the order shown; see [entityIds]. */
    val homeEntities: String = "",
    /** Which of [homeEntities] are shown together under a name; see [entityGroups]. */
    val homeGroups: String = "",
    /** A public Uptime Kuma status page, http://host:3001/status/name; blank shows none. */
    val kumaUrl: String = "",
    /** Private iCalendar links, for the next event on the clock. Whoever has one can read that calendar. */
    val calendars: String = "",
    /** Bluetooth MAC of the paired phone; when set, only urgent low sounds while the phone is out of range. */
    val alarmPhoneBluetooth: String = "",
    /** How often to page the phone; longer saves phone battery. */
    val alarmPhoneCheckSeconds: Int = 150,
    val clock24h: Boolean = true,
    val clockShowSeconds: Boolean = false,
    val clockLeadingZero: Boolean = true,
    val clockStyle: ClockStyle = ClockStyle.PLAIN,
    /** This and [clockBold] are for the plain style; the others have their own. */
    val clockFont: ClockFont = ClockFont.SANS,
    val clockBold: Boolean = false,
    /** Drawn behind the pages in [backgroundPages], moving slowly: a pattern, or the picture chosen in the companion. */
    val clockBackdrop: ClockBackdrop = ClockBackdrop.NONE,
    /** Keys of [BACKGROUND_PAGES]. */
    val backgroundPages: Set<String> = setOf("CLOCK"),
    val clockSeasonOn: Boolean = false,
    val clockSeason: ClockSeason = ClockSeason.AUTO,
    /** 0xRRGGBB, or null for the theme colour. */
    val clockColorRgb: Int? = null,
    val clockShowGlucose: Boolean = true,
    /** PC media controls on the clock, shown while the companion is paired. */
    val clockMediaControls: Boolean = true,
    val showPageIndicators: Boolean = true,
    /** Names of the pages, left to right, separated by commas. Blank puts the clock in the middle. */
    val pageOrder: String = "",
    val animationsEnabled: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.AUTO,
    val nightStyle: NightStyle = NightStyle.DIM_COLOUR,
    val defaultPanel: Panel = Panel.CLOCK,
    val autoReturnMinutes: Int = 0,
    val nightDimStartHour: Int = 22,
    val nightDimEndHour: Int = 7,
    val nightBrightness: Int = 5,
    val dayBrightnessPercent: Int = 100,
    val alarmBrightnessPercent: Int = 100,
    val inactivityDimMinutes: Int = 0,
    val screenTimeoutMinutes: Int = 0,
    val blankDuringQuietHours: Boolean = false,
    /** The screen is fully off from [offStartHour] until [offEndHour], apart from quiet hours. */
    val offHours: Boolean = false,
    val offStartHour: Int = 0,
    val offEndHour: Int = 7,
    /** Nights quiet hours start on, one bit per day: bit 0 Monday to bit 6 Sunday. */
    val quietDays: Int = ALL_DAYS,
    val quietWeekendSeparate: Boolean = false,
    val quietWeekendStartHour: Int = 23,
    val quietWeekendEndHour: Int = 9,
    /** Low, high and no-data alarms stay silent during quiet hours (urgent low still sounds). */
    val alarmQuietHours: Boolean = false,
    /** Scale the day and night brightness with the room's light. */
    val ambientDim: Boolean = true,
    /** A lit room (not dark by [darkLux]) keeps the screen on, with the day look and brightness, through the night and off hours. */
    val litRoomOverridesNight: Boolean = true,
    /** The night look and brightness while the camera cover is closed, whatever the hour or the light. */
    val cameraCoverDims: Boolean = true,
    /** Full brightness outside night mode while the camera sees someone moving. */
    val presenceBright: Boolean = false,
    /** How long after the last movement someone still counts as here. */
    val presenceHoldMinutes: Int = 5,
    /** Tailscale running, so the Show can be reached for remote support. Needs HomeDeck as device owner. */
    val remoteSupport: Boolean = true,
    /** Turn the screen off once the room has been dark for two minutes. */
    val darkScreenOff: Boolean = false,
    /** How long after the last touch the screen goes off in the dark. */
    val darkScreenOffMinutes: Int = 2,
    /** The room counts as dark below this. */
    val darkLux: Int = 1,
    /** Full brightness from this much room light. */
    val fullLux: Int = 30,
    /** Low, high and no-data alarms only sound from [alarmFromHour] until [alarmToHour]; urgent low always sounds. */
    val alarmHoursLimited: Boolean = false,
    val alarmFromHour: Int = 22,
    val alarmToHour: Int = 7,
    /** Different alarm hours at the weekend: Friday and Saturday nights, or Saturday and Sunday for daytime hours. */
    val alarmWeekendSeparate: Boolean = false,
    val alarmWeekendFromHour: Int = 23,
    val alarmWeekendToHour: Int = 9,
    /** How long a press of the top button mutes for; 0 means until it's pressed again. */
    val muteHours: Int = 0,
    /** Mute mode dims the screen to at most this; 100 leaves the brightness alone. */
    val mutedBrightnessPercent: Int = 10,
    val urgentLowMgDl: Int = 55,
    val lowMgDl: Int = 70,
    val highMgDl: Int = 250,
    val hysteresisMgDl: Int = 5,
    val staleMinutes: Int = 20,
    val pollIntervalSeconds: Int = 60,
    val historyRetentionDays: Int = 30,
    val alarmEnabled: Boolean = true,
    /** The high and no-data alarms, each on its own while [alarmEnabled]. */
    val alarmHigh: Boolean = true,
    val alarmNoData: Boolean = true,
    val alarmSnoozeMinutes: Int = 15,
    val alarmVolumePercent: Int = 100,
    /** Alarms start at the full alarm volume; off, they build up to it over a minute. */
    val alarmStartFull: Boolean = true,
    /** Chosen sound file per alarm type; a type not listed uses the built-in tone. */
    val alarmSounds: Map<AlarmType, String> = emptyMap(),
)

/** Parses user text in the chosen unit to mg/dL, or null when it is not a finite number. */
fun displayToMgdl(text: String, units: GlucoseUnit): Int? {
    val v = text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
    return if (units == GlucoseUnit.MG_DL) v.roundToInt() else (v * MGDL_PER_MMOL).roundToInt()
}

/** A threshold as typed, in mg/dL. mmol/L text is rounded, so text that still reads as [stored] keeps its exact value. */
internal fun typedThreshold(text: String, stored: Int, units: GlucoseUnit): Int? =
    if (text.trim() == formatGlucose(stored.toDouble(), units)) stored else displayToMgdl(text, units)

/** Weather on the clock on or off; on finds a weather entity unless one is chosen already. */
internal fun Settings.withClockWeather(on: Boolean): Settings =
    copy(haWeatherEntity = if (!on) "" else haWeatherEntity.ifBlank { AUTO_WEATHER })

/** Whether two base URLs are the same address, however they were typed. */
internal fun sameServer(a: String, b: String): Boolean = a.trim().trimEnd('/').equals(b.trim().trimEnd('/'), ignoreCase = true)

/** The ids in a list typed with commas, spaces or new lines. */
internal fun entityIds(text: String): List<String> = text.split(',', ' ', '\n').map(String::trim).filter(String::isNotEmpty).distinct()

/** A named group of tiles on the Home page. */
internal data class EntityGroup(val name: String, val ids: List<String>)

/** Groups written as "Office: light.desk, light.ceiling; Bedroom: switch.lamp". */
internal fun entityGroups(text: String): List<EntityGroup> = text.split(';', '\n').filter(String::isNotBlank)
    .map { EntityGroup(it.substringBefore(':', "").trim(), entityIds(it.substringAfter(':'))) }

private fun groupsError(text: String): String? = entityGroups(text).firstNotNullOfOrNull { g ->
    when {
        g.name.isEmpty() -> "Write groups as Office: light.desk; Bedroom: switch.lamp"
        g.name.length > MAX_GROUP_NAME -> "Group names can have up to $MAX_GROUP_NAME letters"
        else -> g.ids.firstOrNull { !ENTITY_ID.matches(it) }?.let { "\"${it.take(40)}\" in ${g.name} isn't a Home Assistant entity id, such as light.desk" }
    }
}

private const val MAX_GROUP_NAME = 30
private val ENTITY_ID = Regex("[a-z0-9_]+\\.[a-z0-9_]+")
private const val MAX_ENTITIES = 24

/** Null when the three thresholds are in range and ordered urgent low < low < high. */
fun thresholdsError(urgentLowMgDl: Int, lowMgDl: Int, highMgDl: Int): String? = when {
    urgentLowMgDl !in SettingsLimits.THRESHOLD_MGDL || lowMgDl !in SettingsLimits.THRESHOLD_MGDL ||
        highMgDl !in SettingsLimits.THRESHOLD_MGDL -> "Thresholds must be 20-600 mg/dL (1.1-33.3 mmol/L)"
    !(urgentLowMgDl < lowMgDl && lowMgDl < highMgDl) -> "Need urgent low < low < high"
    else -> null
}

/** This with [sound] for [type]; the built-in tone is stored as no entry. */
fun Settings.withAlarmSound(type: AlarmType, sound: String): Settings =
    copy(alarmSounds = if (sound == BUILT_IN_SOUND) alarmSounds - type else alarmSounds + (type to sound))

/** First problem with these settings, or null when they can be saved. */
fun Settings.validationError(): String? = when {
    alarmPhoneBluetooth.isNotBlank() && !Regex("""([0-9A-F]{2}:){5}[0-9A-F]{2}""").matches(alarmPhoneBluetooth.trim()) ->
        "Choose the phone from the paired Bluetooth devices"
    haBaseUrl.isNotBlank() && !haBaseUrl.startsWith("http://", true) && !haBaseUrl.startsWith("https://", true) ->
        "HA URL must start with http:// or https://"
    entityIds(homeEntities).any { !ENTITY_ID.matches(it) } ->
        "\"${entityIds(homeEntities).first { !ENTITY_ID.matches(it) }.take(40)}\" isn't a Home Assistant entity id, such as light.desk"
    entityIds(homeEntities).size > MAX_ENTITIES -> "The Home page shows up to $MAX_ENTITIES entities"
    groupsError(homeGroups) != null -> groupsError(homeGroups)
    kumaUrl.isNotBlank() && kumaApi(kumaUrl) == null -> "The Uptime Kuma address must be a status page, such as http://host:3001/status/main"
    !calendarLinksSound(calendars) -> "A calendar link must start with https:// or webcal://"
    thresholdsError(urgentLowMgDl, lowMgDl, highMgDl) != null -> thresholdsError(urgentLowMgDl, lowMgDl, highMgDl)
    staleMinutes !in SettingsLimits.STALE_MINUTES -> "Stale minutes must be 1-240"
    hysteresisMgDl !in SettingsLimits.HYSTERESIS_MGDL -> "Hysteresis must be 0-30 mg/dL"
    nightDimStartHour !in SettingsLimits.HOURS || nightDimEndHour !in SettingsLimits.HOURS ||
        quietWeekendStartHour !in SettingsLimits.HOURS || quietWeekendEndHour !in SettingsLimits.HOURS ||
        offStartHour !in SettingsLimits.HOURS || offEndHour !in SettingsLimits.HOURS -> "Night hours must be 0-23"
    quietDays !in SettingsLimits.DAYS -> "Unknown quiet days"
    presenceHoldMinutes !in SettingsLimits.PRESENCE_HOLD_MINUTES -> "Nobody-here time must be 1-60 minutes"
    darkScreenOffMinutes !in SettingsLimits.DARK_OFF_MINUTES -> "Dark screen-off must be 1-60 minutes"
    alarmFromHour !in SettingsLimits.HOURS || alarmToHour !in SettingsLimits.HOURS ||
        alarmWeekendFromHour !in SettingsLimits.HOURS || alarmWeekendToHour !in SettingsLimits.HOURS -> "Alarm hours must be 0-23"
    muteHours !in MUTE_HOUR_CHOICES -> "Mute length must be one of ${MUTE_HOUR_CHOICES.joinToString()} hours"
    nightBrightness !in SettingsLimits.PERCENT -> "Night brightness must be 0-100"
    dayBrightnessPercent !in SettingsLimits.BRIGHTNESS || alarmBrightnessPercent !in SettingsLimits.BRIGHTNESS ||
        mutedBrightnessPercent !in SettingsLimits.BRIGHTNESS ->
        "Brightness must be 1-100"
    !alarmSounds.values.all(::validSoundName) -> "Choose an alarm sound from the list"
    alarmVolumePercent !in SettingsLimits.PERCENT -> "Alarm volume must be 0-100"
    alarmSnoozeMinutes !in SettingsLimits.SNOOZE_MINUTES -> "Snooze must be 1-120 minutes"
    alarmPhoneCheckSeconds !in SettingsLimits.PHONE_CHECK_SECONDS -> "Phone check must be every 60-600 seconds"
    pollIntervalSeconds !in SettingsLimits.POLL_SECONDS -> "Polling interval must be 30-300 seconds"
    historyRetentionDays !in SettingsLimits.HISTORY_DAYS -> "History retention must be 1-365 days"
    autoReturnMinutes !in SettingsLimits.AUTO_RETURN_MINUTES -> "Auto-return must be 0-60 minutes"
    inactivityDimMinutes !in SettingsLimits.INACTIVITY_MINUTES -> "Inactivity dim must be 0-120 minutes"
    darkLux !in SettingsLimits.DARK_LUX -> "Dark level must be 0-100 lux"
    fullLux !in SettingsLimits.FULL_LUX -> "Full brightness level must be 2-2000 lux"
    darkLux >= fullLux -> "The dark level must be below the full brightness level"
    screenTimeoutMinutes !in SettingsLimits.SCREEN_TIMEOUT_MINUTES -> "Screen timeout must be 0-120 minutes"
    clockColorRgb != null && clockColorRgb !in SettingsLimits.RGB -> "Clock colour must be a hex value RRGGBB"
    else -> null
}

/** How long the top button can mute for, in hours; 0 means until pressed again. */
val MUTE_HOUR_CHOICES = listOf(0, 1, 2, 4, 8, 12)

fun muteLengthLabel(hours: Int) = if (hours == 0) "Until pressed again" else if (hours == 1) "1 hour" else "$hours hours"
