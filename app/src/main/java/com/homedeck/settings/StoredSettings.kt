package com.homedeck.settings

import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.homedeck.alarm.AlarmType
import com.homedeck.alarm.BUILT_IN_SOUND
import com.homedeck.alarm.validSoundName

/** How one part of [Settings] is kept in the settings file. Anything missing or unreadable there keeps its default. */
internal class StoredSetting(
    val write: MutablePreferences.(Settings) -> Unit,
    val read: Settings.(Preferences) -> Settings,
)

private fun <T : Any> setting(
    key: Preferences.Key<T>,
    get: (Settings) -> T,
    set: Settings.(T) -> Settings,
    usable: (T) -> T? = { it },
) = StoredSetting({ this[key] = get(it) }, { stored -> stored[key]?.let(usable)?.let { set(it) } ?: this })

private fun flag(name: String, get: (Settings) -> Boolean, set: Settings.(Boolean) -> Settings) =
    setting(booleanPreferencesKey(name), get, set)

private fun text(name: String, get: (Settings) -> String, set: Settings.(String) -> Settings) =
    setting(stringPreferencesKey(name), { get(it).trim() }, set)

/** A number outside [limits] is moved to the nearest end. */
private fun number(name: String, limits: IntRange, get: (Settings) -> Int, set: Settings.(Int) -> Settings) =
    setting(intPreferencesKey(name), get, set) { it.coerceIn(limits) }

private inline fun <reified E : Enum<E>> choice(name: String, noinline get: (Settings) -> E, noinline set: Settings.(E) -> Settings): StoredSetting {
    val key = stringPreferencesKey(name)
    val all = enumValues<E>()
    return StoredSetting({ this[key] = get(it).name }, { stored -> all.find { it.name == stored[key] }?.let { set(it) } ?: this })
}

/**
 * The alarm levels are read as they are: [com.homedeck.alarm.AlarmFeed] replaces levels that make no sense together
 * with the defaults, which moving one of them to a limit could hide.
 */
private val UNCLAMPED = Int.MIN_VALUE..Int.MAX_VALUE

private val CLOCK_COLOR = intPreferencesKey("clock_color_rgb")
internal val HA_BASE_URL = stringPreferencesKey("ha_base_url")

/**
 * Every setting kept in the settings file, once each. The names are what is on people's devices: renaming one loses its value.
 * Not here: [Settings.lluEmailPresent], which [SettingsRepository] works out from the saved login.
 */
internal val storedSettings: List<StoredSetting> = with(SettingsLimits) { listOf(
    flag("onboarding_complete", Settings::onboardingComplete) { copy(onboardingComplete = it) },
    flag("glucose_enabled", Settings::glucoseEnabled) { copy(glucoseEnabled = it) },
    choice("units", Settings::units) { copy(units = it) },
    text("llu_patient_id", Settings::lluPatientId) { copy(lluPatientId = it) },
    text(HA_BASE_URL.name, Settings::haBaseUrl) { copy(haBaseUrl = it) },
    text("ha_weather_entity", Settings::haWeatherEntity) { copy(haWeatherEntity = it) },
    flag("volume_keys_pc", Settings::volumeKeysPc) { copy(volumeKeysPc = it) },
    flag("auto_update", Settings::autoUpdate) { copy(autoUpdate = it) },
    flag("games_page", Settings::gamesPage) { copy(gamesPage = it) },
    flag("wheel_page", Settings::wheelPage) { copy(wheelPage = it) },
    flag("pet_page", Settings::petPage) { copy(petPage = it) },
    flag("music_page", Settings::musicPage) { copy(musicPage = it) },
    flag("music_opens", Settings::musicOpens) { copy(musicOpens = it) },
    flag("music_bars", Settings::musicBars) { copy(musicBars = it) },
    flag("music_lyrics", Settings::musicLyrics) { copy(musicLyrics = it) },
    flag("nerdochat_page", Settings::nerdoChatPage) { copy(nerdoChatPage = it) },
    // Not "nerdochat_opens": that was saved as on for everyone while on was the default, and the bell replaced it.
    flag("nerdochat_opens_page", Settings::nerdoChatOpens) { copy(nerdoChatOpens = it) },
    flag("nerdochat_sounds", Settings::nerdoChatSounds) { copy(nerdoChatSounds = it) },
    choice("nerdochat_colour", Settings::nerdoChatColour) { copy(nerdoChatColour = it) },
    flag("clock_page", Settings::clockPage) { copy(clockPage = it) },
    flag("pc_page", Settings::pcPage) { copy(pcPage = it) },
    flag("quick_page", Settings::quickPage) { copy(quickPage = it) },
    flag("glucose_page", Settings::glucosePage) { copy(glucosePage = it) },
    flag("mute_screen_control", Settings::muteScreenControl) { copy(muteScreenControl = it) },
    flag("home_page", Settings::homePage) { copy(homePage = it) },
    text("home_entities", Settings::homeEntities) { copy(homeEntities = it) },
    text("home_groups", Settings::homeGroups) { copy(homeGroups = it) },
    text("calendars", Settings::calendars) { copy(calendars = it) },
    text("kuma_url", Settings::kumaUrl) { copy(kumaUrl = it) },
    text("alarm_phone_bluetooth", Settings::alarmPhoneBluetooth) { copy(alarmPhoneBluetooth = it) },
    number("alarm_phone_check_seconds", PHONE_CHECK_SECONDS, Settings::alarmPhoneCheckSeconds) { copy(alarmPhoneCheckSeconds = it) },
    flag("clock_24h", Settings::clock24h) { copy(clock24h = it) },
    flag("clock_seconds", Settings::clockShowSeconds) { copy(clockShowSeconds = it) },
    flag("clock_leading_zero", Settings::clockLeadingZero) { copy(clockLeadingZero = it) },
    choice("clock_style", Settings::clockStyle) { copy(clockStyle = it) },
    flag("clock_season_on", Settings::clockSeasonOn) { copy(clockSeasonOn = it) },
    choice("clock_season", Settings::clockSeason) { copy(clockSeason = it) },
    choice("clock_font", Settings::clockFont) { copy(clockFont = it) },
    flag("clock_bold", Settings::clockBold) { copy(clockBold = it) },
    choice("clock_backdrop", Settings::clockBackdrop) { copy(clockBackdrop = it) },
    text("background_pages", { it.backgroundPages.joinToString(",") }) { v -> copy(backgroundPages = v.split(',').filterTo(mutableSetOf(), BACKGROUND_PAGES::containsKey)) },
    StoredSetting(
        write = { s -> if (s.clockColorRgb == null) remove(CLOCK_COLOR) else this[CLOCK_COLOR] = s.clockColorRgb },
        read = { copy(clockColorRgb = it[CLOCK_COLOR]) },
    ),
    flag("clock_show_glucose", Settings::clockShowGlucose) { copy(clockShowGlucose = it) },
    flag("clock_media_controls", Settings::clockMediaControls) { copy(clockMediaControls = it) },
    flag("show_page_indicators", Settings::showPageIndicators) { copy(showPageIndicators = it) },
    text("page_order", Settings::pageOrder) { copy(pageOrder = it) },
    flag("animations_enabled", Settings::animationsEnabled) { copy(animationsEnabled = it) },
    choice("theme_mode", Settings::themeMode) { copy(themeMode = it) },
    choice("night_style", Settings::nightStyle) { copy(nightStyle = it) },
    choice("default_panel", Settings::defaultPanel) { copy(defaultPanel = it) },
    number("auto_return_minutes", AUTO_RETURN_MINUTES, Settings::autoReturnMinutes) { copy(autoReturnMinutes = it) },
    number("night_start", HOURS, Settings::nightDimStartHour) { copy(nightDimStartHour = it) },
    number("night_end", HOURS, Settings::nightDimEndHour) { copy(nightDimEndHour = it) },
    number("night_brightness", PERCENT, Settings::nightBrightness) { copy(nightBrightness = it) },
    number("day_brightness", BRIGHTNESS, Settings::dayBrightnessPercent) { copy(dayBrightnessPercent = it) },
    number("alarm_brightness", BRIGHTNESS, Settings::alarmBrightnessPercent) { copy(alarmBrightnessPercent = it) },
    number("inactivity_dim_minutes", INACTIVITY_MINUTES, Settings::inactivityDimMinutes) { copy(inactivityDimMinutes = it) },
    number("screen_timeout_minutes", SCREEN_TIMEOUT_MINUTES, Settings::screenTimeoutMinutes) { copy(screenTimeoutMinutes = it) },
    flag("blank_during_quiet_hours", Settings::blankDuringQuietHours) { copy(blankDuringQuietHours = it) },
    flag("off_hours", Settings::offHours) { copy(offHours = it) },
    number("off_start", HOURS, Settings::offStartHour) { copy(offStartHour = it) },
    number("off_end", HOURS, Settings::offEndHour) { copy(offEndHour = it) },
    number("quiet_days", DAYS, Settings::quietDays) { copy(quietDays = it) },
    flag("quiet_weekend", Settings::quietWeekendSeparate) { copy(quietWeekendSeparate = it) },
    number("quiet_weekend_start", HOURS, Settings::quietWeekendStartHour) { copy(quietWeekendStartHour = it) },
    number("quiet_weekend_end", HOURS, Settings::quietWeekendEndHour) { copy(quietWeekendEndHour = it) },
    flag("alarm_quiet_hours", Settings::alarmQuietHours) { copy(alarmQuietHours = it) },
    flag("ambient_dim", Settings::ambientDim) { copy(ambientDim = it) },
    flag("camera_cover_dims", Settings::cameraCoverDims) { copy(cameraCoverDims = it) },
    flag("presence_bright", Settings::presenceBright) { copy(presenceBright = it) },
    number("presence_hold_minutes", PRESENCE_HOLD_MINUTES, Settings::presenceHoldMinutes) { copy(presenceHoldMinutes = it) },
    flag("lit_room_overrides_night", Settings::litRoomOverridesNight) { copy(litRoomOverridesNight = it) },
    flag("remote_support", Settings::remoteSupport) { copy(remoteSupport = it) },
    flag("dark_screen_off", Settings::darkScreenOff) { copy(darkScreenOff = it) },
    number("dark_screen_off_minutes", DARK_OFF_MINUTES, Settings::darkScreenOffMinutes) { copy(darkScreenOffMinutes = it) },
    number("dark_lux", DARK_LUX, Settings::darkLux) { copy(darkLux = it) },
    number("full_lux", FULL_LUX, Settings::fullLux) { copy(fullLux = it) },
    flag("alarm_hours_limited", Settings::alarmHoursLimited) { copy(alarmHoursLimited = it) },
    number("alarm_from_hour", HOURS, Settings::alarmFromHour) { copy(alarmFromHour = it) },
    number("alarm_to_hour", HOURS, Settings::alarmToHour) { copy(alarmToHour = it) },
    flag("alarm_weekend_separate", Settings::alarmWeekendSeparate) { copy(alarmWeekendSeparate = it) },
    number("alarm_weekend_from_hour", HOURS, Settings::alarmWeekendFromHour) { copy(alarmWeekendFromHour = it) },
    number("alarm_weekend_to_hour", HOURS, Settings::alarmWeekendToHour) { copy(alarmWeekendToHour = it) },
    setting(intPreferencesKey("mute_hours"), Settings::muteHours, { copy(muteHours = it) }) { it.takeIf(MUTE_HOUR_CHOICES::contains) },
    number("muted_brightness", BRIGHTNESS, Settings::mutedBrightnessPercent) { copy(mutedBrightnessPercent = it) },
    number("urgent_low_mgdl", UNCLAMPED, Settings::urgentLowMgDl) { copy(urgentLowMgDl = it) },
    number("low_mgdl", UNCLAMPED, Settings::lowMgDl) { copy(lowMgDl = it) },
    number("high_mgdl", UNCLAMPED, Settings::highMgDl) { copy(highMgDl = it) },
    number("hysteresis_mgdl", HYSTERESIS_MGDL, Settings::hysteresisMgDl) { copy(hysteresisMgDl = it) },
    number("stale_minutes", UNCLAMPED, Settings::staleMinutes) { copy(staleMinutes = it) },
    number("poll_interval_seconds", POLL_SECONDS, Settings::pollIntervalSeconds) { copy(pollIntervalSeconds = it) },
    number("history_retention_days", HISTORY_DAYS, Settings::historyRetentionDays) { copy(historyRetentionDays = it) },
    flag("alarm_enabled", Settings::alarmEnabled) { copy(alarmEnabled = it) },
    flag("alarm_high", Settings::alarmHigh) { copy(alarmHigh = it) },
    flag("alarm_no_data", Settings::alarmNoData) { copy(alarmNoData = it) },
    number("alarm_snooze_minutes", SNOOZE_MINUTES, Settings::alarmSnoozeMinutes) { copy(alarmSnoozeMinutes = it) },
    flag("alarm_start_full", Settings::alarmStartFull) { copy(alarmStartFull = it) },
    number("alarm_volume_percent", PERCENT, Settings::alarmVolumePercent) { copy(alarmVolumePercent = it) },
) } + AlarmType.entries.map { type ->
    // The built-in tone is no entry in Settings, and its own value in the file.
    setting(
        stringPreferencesKey("alarm_sound_${type.name.lowercase()}"),
        { it.alarmSounds[type] ?: BUILT_IN_SOUND },
        { withAlarmSound(type, it) },
        { sound -> sound.takeIf(::validSoundName) },
    )
}

/** NerdoChat was called Doodles until 2027.1.7: what was saved under the old names moves to the new ones, once. */
internal val doodlesToNerdoChat = object : DataMigration<Preferences> {
    private val flags = listOf("page", "sounds").map { booleanPreferencesKey("doodle_$it") to booleanPreferencesKey("nerdochat_$it") }
    private val colour = stringPreferencesKey("doodle_colour") to stringPreferencesKey("nerdochat_colour")
    private val order = stringPreferencesKey("page_order")

    override suspend fun shouldMigrate(currentData: Preferences) = (flags + colour).any { it.first in currentData }

    override suspend fun migrate(currentData: Preferences): Preferences = currentData.toMutablePreferences().apply {
        flags.forEach { move(it) }
        move(colour)
        this[order]?.let { this[order] = it.split(',').joinToString(",", transform = ::pageNamed) }
    }

    override suspend fun cleanUp() = Unit

    private fun <T : Any> MutablePreferences.move(names: Pair<Preferences.Key<T>, Preferences.Key<T>>) {
        remove(names.first)?.let { this[names.second] = it }
    }
}

internal fun Preferences.toSettings(): Settings = storedSettings.fold(Settings()) { s, setting -> setting.read(s, this) }

internal fun MutablePreferences.write(s: Settings) = storedSettings.forEach { it.write(this, s) }
