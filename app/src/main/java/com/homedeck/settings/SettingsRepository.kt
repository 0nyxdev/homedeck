package com.homedeck.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.homedeck.diagnostics.DiagLog
import com.homedeck.glucose.LibreLinkUpException
import com.homedeck.alarm.AlarmType
import com.homedeck.alarm.BUILT_IN_SOUND
import com.homedeck.alarm.HourWindow
import com.homedeck.alarm.MGDL_PER_MMOL
import com.homedeck.alarm.validSoundName
import com.homedeck.home.kumaApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.util.Locale
import kotlin.math.roundToInt

internal val Context.homeDeckStore: DataStore<Preferences> by preferencesDataStore(
    name = "homedeck",
    // An unreadable file is replaced: HomeDeck then starts at setup, where it would otherwise crash at every start.
    corruptionHandler = ReplaceFileCorruptionHandler {
        DiagLog.log("settings", "file damaged; starting afresh")
        emptyPreferences()
    },
)

/**
 * Turning glucose on with no login saved (it was skipped in setup) goes back to setup, so the alarm levels
 * are confirmed before anything relies on them. With a login it just carries on as it was.
 */
internal fun Settings.glucoseSetupAfter(before: Settings): Settings =
    if (glucoseEnabled && !before.glucoseEnabled && !before.lluEmailPresent) copy(onboardingComplete = false) else this

enum class GlucoseUnit { MG_DL, MMOL }
enum class Panel { CLOCK, GLUCOSE }
enum class ThemeMode { AUTO, DAY, NIGHT }

/** Night look: the normal range colours dimmed (default, readable), or all-red for dark adaptation. */
enum class NightStyle { DIM_COLOUR, RED }
enum class ClockFont { SANS, SERIF, MONO }
enum class ClockBackdrop { NONE, AURORA, STARS }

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
    /** A Home Assistant weather entity (weather.home) shown on the clock; blank shows none. */
    val haWeatherEntity: String = "",
    /** The Show's volume buttons change the PC's volume while PC music is on screen. */
    val volumeKeysPc: Boolean = true,
    /** Install new HomeDeck releases by itself while nobody is using the Show. */
    val autoUpdate: Boolean = true,
    /** Adds a page left of the PC page with the games installed on the PC. */
    val gamesPage: Boolean = false,
    /** Adds the game wheel, shared with friends through the PC companion. */
    val wheelPage: Boolean = false,
    val clockPage: Boolean = true,
    val pcPage: Boolean = true,
    val quickPage: Boolean = true,
    val glucosePage: Boolean = true,
    /** Blanks the display and mutes media while the physical mute mode is active. */
    val muteScreenControl: Boolean = false,
    /** Adds a page right of the clock with [homeEntities] from Home Assistant and the state of [kumaUrl]. */
    val homePage: Boolean = false,
    /** Home Assistant entity ids, in the order shown; see [entityIds]. */
    val homeEntities: String = "",
    /** A public Uptime Kuma status page, http://host:3001/status/name; blank shows none. */
    val kumaUrl: String = "",
    /** Bluetooth MAC of the paired phone; when set, only urgent low sounds while the phone is out of range. */
    val alarmPhoneBluetooth: String = "",
    /** How often to page the phone; longer saves phone battery. */
    val alarmPhoneCheckSeconds: Int = 150,
    val clock24h: Boolean = true,
    val clockShowSeconds: Boolean = false,
    val clockLeadingZero: Boolean = true,
    val clockFont: ClockFont = ClockFont.SANS,
    val clockBold: Boolean = false,
    /** Slowly moving screensaver drawn behind the clock. */
    val clockBackdrop: ClockBackdrop = ClockBackdrop.NONE,
    /** 0xRRGGBB, or null for the theme colour. */
    val clockColorRgb: Int? = null,
    val clockShowGlucose: Boolean = true,
    /** PC media controls on the clock, shown while the companion is paired. */
    val clockMediaControls: Boolean = true,
    val showPageIndicators: Boolean = true,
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
    /** Nights quiet hours start on, one bit per day: bit 0 Monday to bit 6 Sunday. */
    val quietDays: Int = ALL_DAYS,
    val quietWeekendSeparate: Boolean = false,
    val quietWeekendStartHour: Int = 23,
    val quietWeekendEndHour: Int = 9,
    /** Low, high and no-data alarms stay silent during quiet hours (urgent low still sounds). */
    val alarmQuietHours: Boolean = false,
    /** Scale the day and night brightness with the room's light. */
    val ambientDim: Boolean = true,
    /** A lit room (not dark by [darkLux]) keeps the day look and brightness through the night hours. */
    val litRoomOverridesNight: Boolean = true,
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

/** Reads a glucose value in mg/dL as text in the chosen unit. */
fun mgdlToDisplay(mgdl: Int, units: GlucoseUnit): String =
    if (units == GlucoseUnit.MG_DL) mgdl.toString()
    else String.format(Locale.US, "%.1f", mgdl / MGDL_PER_MMOL)

/** Parses user text in the chosen unit to mg/dL, or null when it is not a finite number. */
fun displayToMgdl(text: String, units: GlucoseUnit): Int? {
    val v = text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
    return if (units == GlucoseUnit.MG_DL) v.roundToInt() else (v * MGDL_PER_MMOL).roundToInt()
}

/** A threshold as typed, in mg/dL. mmol/L text is rounded, so text that still reads as [stored] keeps its exact value. */
internal fun typedThreshold(text: String, stored: Int, units: GlucoseUnit): Int? =
    if (text.trim() == mgdlToDisplay(stored, units)) stored else displayToMgdl(text, units)

/** Whether two base URLs are the same address, however they were typed. */
internal fun sameServer(a: String, b: String): Boolean = a.trim().trimEnd('/').equals(b.trim().trimEnd('/'), ignoreCase = true)

/** The ids in a list typed with commas, spaces or new lines. */
internal fun entityIds(text: String): List<String> = text.split(',', ' ', '\n').map(String::trim).filter(String::isNotEmpty).distinct()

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
    kumaUrl.isNotBlank() && kumaApi(kumaUrl) == null -> "The Uptime Kuma address must be a status page, such as http://host:3001/status/main"
    thresholdsError(urgentLowMgDl, lowMgDl, highMgDl) != null -> thresholdsError(urgentLowMgDl, lowMgDl, highMgDl)
    staleMinutes !in SettingsLimits.STALE_MINUTES -> "Stale minutes must be 1-240"
    hysteresisMgDl !in SettingsLimits.HYSTERESIS_MGDL -> "Hysteresis must be 0-30 mg/dL"
    nightDimStartHour !in SettingsLimits.HOURS || nightDimEndHour !in SettingsLimits.HOURS ||
        quietWeekendStartHour !in SettingsLimits.HOURS || quietWeekendEndHour !in SettingsLimits.HOURS -> "Night hours must be 0-23"
    quietDays !in SettingsLimits.DAYS -> "Unknown quiet days"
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

class SettingsRepository(context: Context) {
    private val store: DataStore<Preferences> = context.applicationContext.homeDeckStore

    val settings: Flow<Settings> = store.data.map { it.toSettings() }

    /** Wall-clock end of a quick-action alarm pause; 0 or past means not paused. Kept out of [Settings] so saving settings never clobbers it. */
    val alarmsPausedUntil: Flow<Long> = store.data.map { it[ALARMS_PAUSED_UNTIL] ?: 0L }.distinctUntilChanged()

    suspend fun pauseAlarmsUntil(millis: Long) {
        store.edit { it[ALARMS_PAUSED_UNTIL] = millis }
    }

    /**
     * Mute mode, toggled by the Show's top button: alarms pause (urgent low still sounds) and the screen dims.
     * The time it ends, [Long.MAX_VALUE] until pressed again, or 0 when not muted.
     */
    val mutedUntil: Flow<Long> = store.data.map { it[MUTED_UNTIL] ?: 0L }.distinctUntilChanged()

    suspend fun setMutedUntil(millis: Long) {
        store.edit { it[MUTED_UNTIL] = millis }
    }

    /** Saves all non-secret settings. Callers validate with [Settings.validationError] first. */
    suspend fun save(s: Settings) {
        store.edit { it.write(s, fromOutside = false) }
    }

    /** Changes the settings as they are now, in one step, so nothing saved from elsewhere meanwhile is lost. */
    suspend fun update(change: (Settings) -> Settings) {
        store.edit { it.write(change(it.toSettings()), fromOutside = false) }
    }

    /** Applies the companion's [edits] to the settings as they are now, or saves nothing and says why. */
    internal suspend fun applyEdits(edits: Map<String, String>): Result<Settings> {
        var result = Result.failure<Settings>(IllegalStateException())
        store.edit { stored ->
            result = applyRemoteEdits(stored.toSettings(), edits).onSuccess { stored.write(it, fromOutside = true) }
        }
        return result
    }

    private fun MutablePreferences.write(s: Settings, fromOutside: Boolean) {
        if (fromOutside && !sameServer(this[HA_BASE_URL].orEmpty(), s.haBaseUrl)) remove(HA_TOKEN)
        this[ONBOARDING] = s.onboardingComplete
        this[GLUCOSE_ENABLED] = s.glucoseEnabled
        this[UNITS] = s.units.name
        this[LLU_PATIENT] = s.lluPatientId.trim()
        this[HA_BASE_URL] = s.haBaseUrl.trim()
        this[HA_WEATHER] = s.haWeatherEntity.trim()
        this[VOLUME_KEYS_PC] = s.volumeKeysPc
        this[AUTO_UPDATE] = s.autoUpdate
        this[GAMES_PAGE] = s.gamesPage
        this[WHEEL_PAGE] = s.wheelPage
        this[CLOCK_PAGE] = s.clockPage
        this[PC_PAGE] = s.pcPage
        this[QUICK_PAGE] = s.quickPage
        this[GLUCOSE_PAGE] = s.glucosePage
        this[MUTE_SCREEN_CONTROL] = s.muteScreenControl
        this[HOME_PAGE] = s.homePage
        this[HOME_ENTITIES] = s.homeEntities.trim()
        this[KUMA_URL] = s.kumaUrl.trim()
        this[ALARM_PHONE_BLUETOOTH] = s.alarmPhoneBluetooth.trim()
        this[ALARM_PHONE_CHECK] = s.alarmPhoneCheckSeconds
        this[CLOCK_24H] = s.clock24h
        this[CLOCK_SECONDS] = s.clockShowSeconds
        this[CLOCK_LEADING_ZERO] = s.clockLeadingZero
        this[CLOCK_FONT] = s.clockFont.name
        this[CLOCK_BOLD] = s.clockBold
        this[CLOCK_BACKDROP] = s.clockBackdrop.name
        if (s.clockColorRgb == null) remove(CLOCK_COLOR) else this[CLOCK_COLOR] = s.clockColorRgb
        this[CLOCK_GLUCOSE] = s.clockShowGlucose
        this[CLOCK_MEDIA] = s.clockMediaControls
        this[PAGE_INDICATORS] = s.showPageIndicators
        this[ANIMATIONS] = s.animationsEnabled
        this[THEME] = s.themeMode.name
        this[NIGHT_STYLE] = s.nightStyle.name
        this[DEFAULT_PANEL] = s.defaultPanel.name
        this[AUTO_RETURN] = s.autoReturnMinutes
        this[NIGHT_START] = s.nightDimStartHour
        this[NIGHT_END] = s.nightDimEndHour
        this[NIGHT_BRIGHTNESS] = s.nightBrightness
        this[DAY_BRIGHTNESS] = s.dayBrightnessPercent
        this[ALARM_BRIGHTNESS] = s.alarmBrightnessPercent
        this[INACTIVITY_DIM] = s.inactivityDimMinutes
        this[SCREEN_TIMEOUT] = s.screenTimeoutMinutes
        this[QUIET_HOURS_BLANK] = s.blankDuringQuietHours
        this[QUIET_DAYS] = s.quietDays
        this[QUIET_WEEKEND] = s.quietWeekendSeparate
        this[QUIET_WEEKEND_START] = s.quietWeekendStartHour
        this[QUIET_WEEKEND_END] = s.quietWeekendEndHour
        this[ALARM_QUIET_HOURS] = s.alarmQuietHours
        this[AMBIENT_DIM] = s.ambientDim
        this[LIT_ROOM_OVERRIDES_NIGHT] = s.litRoomOverridesNight
        this[REMOTE_SUPPORT] = s.remoteSupport
        this[DARK_SCREEN_OFF] = s.darkScreenOff
        this[DARK_OFF_MINUTES] = s.darkScreenOffMinutes
        this[DARK_LUX] = s.darkLux
        this[FULL_LUX] = s.fullLux
        this[ALARM_HOURS_LIMITED] = s.alarmHoursLimited
        this[ALARM_FROM_HOUR] = s.alarmFromHour
        this[ALARM_TO_HOUR] = s.alarmToHour
        this[MUTE_HOURS] = s.muteHours
        this[MUTED_BRIGHTNESS] = s.mutedBrightnessPercent
        this[ALARM_WEEKEND] = s.alarmWeekendSeparate
        this[ALARM_WEEKEND_FROM] = s.alarmWeekendFromHour
        this[ALARM_WEEKEND_TO] = s.alarmWeekendToHour
        this[URGENT_LOW] = s.urgentLowMgDl
        this[LOW] = s.lowMgDl
        this[HIGH] = s.highMgDl
        this[HYSTERESIS] = s.hysteresisMgDl
        this[STALE] = s.staleMinutes
        this[POLL_SECONDS] = s.pollIntervalSeconds
        this[HISTORY_DAYS] = s.historyRetentionDays
        this[ALARM_ENABLED] = s.alarmEnabled
        this[ALARM_HIGH] = s.alarmHigh
        this[ALARM_NO_DATA] = s.alarmNoData
        this[SNOOZE] = s.alarmSnoozeMinutes
        this[ALARM_VOLUME] = s.alarmVolumePercent
        this[ALARM_START_FULL] = s.alarmStartFull
        for (type in AlarmType.entries) this[alarmSoundKey(type)] = s.alarmSounds[type] ?: BUILT_IN_SOUND
    }

    /**
     * Saves settings that weren't typed on the Show: the companion or a file. If they point
     * Home Assistant somewhere else, its token is forgotten; otherwise whoever sent them could have it sent to their own server.
     */
    suspend fun saveFromOutside(s: Settings) {
        store.edit { it.write(s, fromOutside = true) }
    }

    suspend fun setLluCredentials(email: String, password: String) {
        store.edit {
            it[LLU_EMAIL] = SecretStore.encrypt(email.trim())
            it[LLU_PASSWORD] = SecretStore.encrypt(password)
        }
    }

    /** Null when no login is saved. One that can't be read throws, so monitoring retries instead of stopping for good. */
    suspend fun lluCredentials(): Pair<String, String>? {
        val p = store.data.first()
        val email = p[LLU_EMAIL] ?: return null
        val password = p[LLU_PASSWORD] ?: return null
        return try {
            SecretStore.decrypt(email) to SecretStore.decrypt(password)
        } catch (_: Exception) {
            throw LibreLinkUpException.LoginUnreadable()
        }
    }

    internal val pcPairing: Flow<String?> = store.data
        .map { it[PC_PAIRING] }
        .distinctUntilChanged()
        .map { encrypted -> encrypted?.let { runCatching { SecretStore.decrypt(it) }.getOrNull() } }
        .flowOn(Dispatchers.IO)

    internal suspend fun setPcPairing(pairing: String?) {
        store.edit {
            if (pairing == null) it.remove(PC_PAIRING)
            else it[PC_PAIRING] = SecretStore.encrypt(pairing)
        }
    }

    suspend fun setHaToken(token: String) {
        store.edit { it[HA_TOKEN] = SecretStore.encrypt(token.trim()) }
    }

    internal suspend fun saveEnrolledHaToken(baseUrl: String, token: String): Boolean {
        var saved = false
        store.edit {
            if (sameServer(it[HA_BASE_URL].orEmpty(), baseUrl)) {
                it[HA_TOKEN] = SecretStore.encrypt(token)
                saved = true
            }
        }
        return saved
    }

    val haTokenSaved: Flow<Boolean> = store.data.map { HA_TOKEN in it }.distinctUntilChanged()

    suspend fun haToken(): String? {
        val enc = store.data.first()[HA_TOKEN] ?: return null
        return runCatching { SecretStore.decrypt(enc) }.getOrNull()
    }

    /** Deletes every stored credential (LibreLinkUp and Home Assistant). */
    suspend fun clearCredentials() {
        store.edit {
            it.remove(LLU_EMAIL)
            it.remove(LLU_PASSWORD)
            it.remove(HA_TOKEN)
            it.remove(PC_PAIRING)
        }
    }

    private fun Preferences.toSettings(): Settings {
        val d = Settings()
        val L = SettingsLimits
        return Settings(
            onboardingComplete = this[ONBOARDING] ?: d.onboardingComplete,
            glucoseEnabled = this[GLUCOSE_ENABLED] ?: d.glucoseEnabled,
            units = enumOr(this[UNITS], d.units),
            lluEmailPresent = this[LLU_EMAIL] != null,
            lluPatientId = this[LLU_PATIENT] ?: d.lluPatientId,
            haBaseUrl = this[HA_BASE_URL] ?: d.haBaseUrl,
            haWeatherEntity = this[HA_WEATHER] ?: d.haWeatherEntity,
            volumeKeysPc = this[VOLUME_KEYS_PC] ?: d.volumeKeysPc,
            autoUpdate = this[AUTO_UPDATE] ?: d.autoUpdate,
            gamesPage = this[GAMES_PAGE] ?: d.gamesPage,
            wheelPage = this[WHEEL_PAGE] ?: d.wheelPage,
            clockPage = this[CLOCK_PAGE] ?: d.clockPage,
            pcPage = this[PC_PAGE] ?: d.pcPage,
            quickPage = this[QUICK_PAGE] ?: d.quickPage,
            glucosePage = this[GLUCOSE_PAGE] ?: d.glucosePage,
            muteScreenControl = this[MUTE_SCREEN_CONTROL] ?: d.muteScreenControl,
            homePage = this[HOME_PAGE] ?: d.homePage,
            homeEntities = this[HOME_ENTITIES] ?: d.homeEntities,
            kumaUrl = this[KUMA_URL] ?: d.kumaUrl,
            alarmPhoneBluetooth = this[ALARM_PHONE_BLUETOOTH] ?: d.alarmPhoneBluetooth,
            alarmPhoneCheckSeconds = this[ALARM_PHONE_CHECK]?.coerceIn(L.PHONE_CHECK_SECONDS) ?: d.alarmPhoneCheckSeconds,
            clock24h = this[CLOCK_24H] ?: d.clock24h,
            clockShowSeconds = this[CLOCK_SECONDS] ?: d.clockShowSeconds,
            clockLeadingZero = this[CLOCK_LEADING_ZERO] ?: d.clockLeadingZero,
            clockFont = enumOr(this[CLOCK_FONT], d.clockFont),
            clockBold = this[CLOCK_BOLD] ?: d.clockBold,
            clockBackdrop = enumOr(this[CLOCK_BACKDROP], d.clockBackdrop),
            clockColorRgb = this[CLOCK_COLOR],
            clockShowGlucose = this[CLOCK_GLUCOSE] ?: d.clockShowGlucose,
            clockMediaControls = this[CLOCK_MEDIA] ?: d.clockMediaControls,
            showPageIndicators = this[PAGE_INDICATORS] ?: d.showPageIndicators,
            animationsEnabled = this[ANIMATIONS] ?: d.animationsEnabled,
            themeMode = enumOr(this[THEME], d.themeMode),
            nightStyle = enumOr(this[NIGHT_STYLE], d.nightStyle),
            defaultPanel = enumOr(this[DEFAULT_PANEL], d.defaultPanel),
            autoReturnMinutes = this[AUTO_RETURN]?.coerceIn(L.AUTO_RETURN_MINUTES) ?: d.autoReturnMinutes,
            nightDimStartHour = this[NIGHT_START]?.coerceIn(L.HOURS) ?: d.nightDimStartHour,
            nightDimEndHour = this[NIGHT_END]?.coerceIn(L.HOURS) ?: d.nightDimEndHour,
            nightBrightness = this[NIGHT_BRIGHTNESS]?.coerceIn(L.PERCENT) ?: d.nightBrightness,
            dayBrightnessPercent = this[DAY_BRIGHTNESS]?.coerceIn(L.BRIGHTNESS) ?: d.dayBrightnessPercent,
            alarmBrightnessPercent = this[ALARM_BRIGHTNESS]?.coerceIn(L.BRIGHTNESS) ?: d.alarmBrightnessPercent,
            inactivityDimMinutes = this[INACTIVITY_DIM]?.coerceIn(L.INACTIVITY_MINUTES) ?: d.inactivityDimMinutes,
            screenTimeoutMinutes = this[SCREEN_TIMEOUT]?.coerceIn(L.SCREEN_TIMEOUT_MINUTES) ?: d.screenTimeoutMinutes,
            blankDuringQuietHours = this[QUIET_HOURS_BLANK] ?: d.blankDuringQuietHours,
            quietDays = this[QUIET_DAYS]?.coerceIn(L.DAYS) ?: d.quietDays,
            quietWeekendSeparate = this[QUIET_WEEKEND] ?: d.quietWeekendSeparate,
            quietWeekendStartHour = this[QUIET_WEEKEND_START]?.coerceIn(L.HOURS) ?: d.quietWeekendStartHour,
            quietWeekendEndHour = this[QUIET_WEEKEND_END]?.coerceIn(L.HOURS) ?: d.quietWeekendEndHour,
            alarmQuietHours = this[ALARM_QUIET_HOURS] ?: d.alarmQuietHours,
            ambientDim = this[AMBIENT_DIM] ?: d.ambientDim,
            litRoomOverridesNight = this[LIT_ROOM_OVERRIDES_NIGHT] ?: d.litRoomOverridesNight,
            remoteSupport = this[REMOTE_SUPPORT] ?: d.remoteSupport,
            darkScreenOff = this[DARK_SCREEN_OFF] ?: d.darkScreenOff,
            darkScreenOffMinutes = this[DARK_OFF_MINUTES]?.coerceIn(L.DARK_OFF_MINUTES) ?: d.darkScreenOffMinutes,
            darkLux = this[DARK_LUX]?.coerceIn(L.DARK_LUX) ?: d.darkLux,
            fullLux = this[FULL_LUX]?.coerceIn(L.FULL_LUX) ?: d.fullLux,
            alarmHoursLimited = this[ALARM_HOURS_LIMITED] ?: d.alarmHoursLimited,
            alarmFromHour = this[ALARM_FROM_HOUR]?.coerceIn(L.HOURS) ?: d.alarmFromHour,
            alarmToHour = this[ALARM_TO_HOUR]?.coerceIn(L.HOURS) ?: d.alarmToHour,
            alarmWeekendSeparate = this[ALARM_WEEKEND] ?: d.alarmWeekendSeparate,
            alarmWeekendFromHour = this[ALARM_WEEKEND_FROM]?.coerceIn(L.HOURS) ?: d.alarmWeekendFromHour,
            alarmWeekendToHour = this[ALARM_WEEKEND_TO]?.coerceIn(L.HOURS) ?: d.alarmWeekendToHour,
            muteHours = this[MUTE_HOURS]?.takeIf { it in MUTE_HOUR_CHOICES } ?: d.muteHours,
            mutedBrightnessPercent = this[MUTED_BRIGHTNESS]?.coerceIn(L.BRIGHTNESS) ?: d.mutedBrightnessPercent,
            urgentLowMgDl = this[URGENT_LOW] ?: d.urgentLowMgDl,
            lowMgDl = this[LOW] ?: d.lowMgDl,
            highMgDl = this[HIGH] ?: d.highMgDl,
            hysteresisMgDl = this[HYSTERESIS]?.coerceIn(L.HYSTERESIS_MGDL) ?: d.hysteresisMgDl,
            staleMinutes = this[STALE] ?: d.staleMinutes,
            pollIntervalSeconds = this[POLL_SECONDS]?.coerceIn(L.POLL_SECONDS) ?: d.pollIntervalSeconds,
            historyRetentionDays = this[HISTORY_DAYS]?.coerceIn(L.HISTORY_DAYS) ?: d.historyRetentionDays,
            alarmEnabled = this[ALARM_ENABLED] ?: d.alarmEnabled,
            alarmHigh = this[ALARM_HIGH] ?: d.alarmHigh,
            alarmNoData = this[ALARM_NO_DATA] ?: d.alarmNoData,
            alarmSnoozeMinutes = this[SNOOZE]?.coerceIn(L.SNOOZE_MINUTES) ?: d.alarmSnoozeMinutes,
            alarmSounds = AlarmType.entries.mapNotNull { type ->
                this[alarmSoundKey(type)]?.takeIf { it != BUILT_IN_SOUND && validSoundName(it) }?.let { type to it }
            }.toMap(),
            alarmStartFull = this[ALARM_START_FULL] ?: d.alarmStartFull,
            alarmVolumePercent = this[ALARM_VOLUME]?.coerceIn(L.PERCENT) ?: d.alarmVolumePercent,
        )
    }

    private companion object {
        val ONBOARDING = booleanPreferencesKey("onboarding_complete")
        val UNITS = stringPreferencesKey("units")
        val LLU_EMAIL = stringPreferencesKey("llu_email_enc")
        val LLU_PASSWORD = stringPreferencesKey("llu_password_enc")
        val LLU_PATIENT = stringPreferencesKey("llu_patient_id")
        val HA_BASE_URL = stringPreferencesKey("ha_base_url")
        val ALARM_PHONE_BLUETOOTH = stringPreferencesKey("alarm_phone_bluetooth")
        val ALARM_PHONE_CHECK = intPreferencesKey("alarm_phone_check_seconds")
        val ALARMS_PAUSED_UNTIL = longPreferencesKey("alarms_paused_until")
        val MUTED_UNTIL = longPreferencesKey("muted_until")
        val MUTE_HOURS = intPreferencesKey("mute_hours")
        val MUTED_BRIGHTNESS = intPreferencesKey("muted_brightness")
        val HA_WEATHER = stringPreferencesKey("ha_weather_entity")
        val GLUCOSE_ENABLED = booleanPreferencesKey("glucose_enabled")
        val VOLUME_KEYS_PC = booleanPreferencesKey("volume_keys_pc")
        val AUTO_UPDATE = booleanPreferencesKey("auto_update")
        val GAMES_PAGE = booleanPreferencesKey("games_page")
        val WHEEL_PAGE = booleanPreferencesKey("wheel_page")
        val CLOCK_PAGE = booleanPreferencesKey("clock_page")
        val PC_PAGE = booleanPreferencesKey("pc_page")
        val QUICK_PAGE = booleanPreferencesKey("quick_page")
        val GLUCOSE_PAGE = booleanPreferencesKey("glucose_page")
        val MUTE_SCREEN_CONTROL = booleanPreferencesKey("mute_screen_control")
        val HOME_PAGE = booleanPreferencesKey("home_page")
        val HOME_ENTITIES = stringPreferencesKey("home_entities")
        val KUMA_URL = stringPreferencesKey("kuma_url")
        val ALARM_WEEKEND = booleanPreferencesKey("alarm_weekend_separate")
        val ALARM_WEEKEND_FROM = intPreferencesKey("alarm_weekend_from_hour")
        val ALARM_WEEKEND_TO = intPreferencesKey("alarm_weekend_to_hour")
        val HA_TOKEN = stringPreferencesKey("ha_token_enc")
        val CLOCK_24H = booleanPreferencesKey("clock_24h")
        val CLOCK_SECONDS = booleanPreferencesKey("clock_seconds")
        val CLOCK_LEADING_ZERO = booleanPreferencesKey("clock_leading_zero")
        val CLOCK_FONT = stringPreferencesKey("clock_font")
        val CLOCK_BOLD = booleanPreferencesKey("clock_bold")
        val CLOCK_BACKDROP = stringPreferencesKey("clock_backdrop")
        val CLOCK_COLOR = intPreferencesKey("clock_color_rgb")
        val PC_PAIRING = stringPreferencesKey("pc_spotify_pairing")
        val CLOCK_GLUCOSE = booleanPreferencesKey("clock_show_glucose")
        val CLOCK_MEDIA = booleanPreferencesKey("clock_media_controls")
        val PAGE_INDICATORS = booleanPreferencesKey("show_page_indicators")
        val ANIMATIONS = booleanPreferencesKey("animations_enabled")
        val THEME = stringPreferencesKey("theme_mode")
        val NIGHT_STYLE = stringPreferencesKey("night_style")
        val DEFAULT_PANEL = stringPreferencesKey("default_panel")
        val AUTO_RETURN = intPreferencesKey("auto_return_minutes")
        val NIGHT_START = intPreferencesKey("night_start")
        val NIGHT_END = intPreferencesKey("night_end")
        val NIGHT_BRIGHTNESS = intPreferencesKey("night_brightness")
        val DAY_BRIGHTNESS = intPreferencesKey("day_brightness")
        val ALARM_BRIGHTNESS = intPreferencesKey("alarm_brightness")
        val INACTIVITY_DIM = intPreferencesKey("inactivity_dim_minutes")
        val SCREEN_TIMEOUT = intPreferencesKey("screen_timeout_minutes")
        val QUIET_HOURS_BLANK = booleanPreferencesKey("blank_during_quiet_hours")
        val QUIET_DAYS = intPreferencesKey("quiet_days")
        val QUIET_WEEKEND = booleanPreferencesKey("quiet_weekend")
        val QUIET_WEEKEND_START = intPreferencesKey("quiet_weekend_start")
        val QUIET_WEEKEND_END = intPreferencesKey("quiet_weekend_end")
        val ALARM_QUIET_HOURS = booleanPreferencesKey("alarm_quiet_hours")
        val AMBIENT_DIM = booleanPreferencesKey("ambient_dim")
        val LIT_ROOM_OVERRIDES_NIGHT = booleanPreferencesKey("lit_room_overrides_night")
        val REMOTE_SUPPORT = booleanPreferencesKey("remote_support")
        val DARK_SCREEN_OFF = booleanPreferencesKey("dark_screen_off")
        val DARK_OFF_MINUTES = intPreferencesKey("dark_screen_off_minutes")
        val DARK_LUX = intPreferencesKey("dark_lux")
        val FULL_LUX = intPreferencesKey("full_lux")
        val ALARM_HOURS_LIMITED = booleanPreferencesKey("alarm_hours_limited")
        val ALARM_FROM_HOUR = intPreferencesKey("alarm_from_hour")
        val ALARM_TO_HOUR = intPreferencesKey("alarm_to_hour")
        val URGENT_LOW = intPreferencesKey("urgent_low_mgdl")
        val LOW = intPreferencesKey("low_mgdl")
        val HIGH = intPreferencesKey("high_mgdl")
        val HYSTERESIS = intPreferencesKey("hysteresis_mgdl")
        val STALE = intPreferencesKey("stale_minutes")
        val POLL_SECONDS = intPreferencesKey("poll_interval_seconds")
        val HISTORY_DAYS = intPreferencesKey("history_retention_days")
        val ALARM_ENABLED = booleanPreferencesKey("alarm_enabled")
        val ALARM_HIGH = booleanPreferencesKey("alarm_high")
        val ALARM_NO_DATA = booleanPreferencesKey("alarm_no_data")
        val SNOOZE = intPreferencesKey("alarm_snooze_minutes")
        val ALARM_VOLUME = intPreferencesKey("alarm_volume_percent")
        val ALARM_START_FULL = booleanPreferencesKey("alarm_start_full")
        fun alarmSoundKey(type: AlarmType) = stringPreferencesKey("alarm_sound_${type.name.lowercase()}")
    }
}

private inline fun <reified E : Enum<E>> enumOr(raw: String?, default: E): E =
    runCatching { enumValueOf<E>(raw ?: "") }.getOrDefault(default)

/** How long the top button can mute for, in hours; 0 means until pressed again. */
val MUTE_HOUR_CHOICES = listOf(0, 1, 2, 4, 8, 12)

fun muteLengthLabel(hours: Int) = if (hours == 0) "Until pressed again" else if (hours == 1) "1 hour" else "$hours hours"

/** The alarm hours that start on [day]. Weekend hours cover Friday and Saturday nights, or Saturday and Sunday by day. */
/** Overnight weekend hours run Friday and Saturday nights; daytime ones Saturday and Sunday. */
private fun isWeekend(day: DayOfWeek, w: HourWindow) =
    day in (if (w.wraps) setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY)
    else setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY))

fun Settings.alarmWindow(day: DayOfWeek): HourWindow {
    val week = HourWindow(alarmFromHour, alarmToHour)
    if (!alarmWeekendSeparate) return week
    val weekend = HourWindow(alarmWeekendFromHour, alarmWeekendToHour)
    return if (isWeekend(day, weekend)) weekend else week
}

const val ALL_DAYS = 0b111_1111

/** When low, high and no-data alarms may sound; one choice over [Settings.alarmQuietHours] and [Settings.alarmHoursLimited]. */
enum class AlarmHoursMode(val label: String) { ALL_DAY("All day"), OUTSIDE_QUIET("Outside quiet hours"), SET_HOURS("At set hours") }

val Settings.alarmHoursMode get() = when {
    alarmQuietHours -> AlarmHoursMode.OUTSIDE_QUIET
    alarmHoursLimited -> AlarmHoursMode.SET_HOURS
    else -> AlarmHoursMode.ALL_DAY
}

fun Settings.withAlarmHoursMode(m: AlarmHoursMode) =
    copy(alarmQuietHours = m == AlarmHoursMode.OUTSIDE_QUIET, alarmHoursLimited = m == AlarmHoursMode.SET_HOURS)

fun quietDayOn(days: Int, day: DayOfWeek) = days and (1 shl (day.value - 1)) != 0

/** The quiet hours starting on [day], or null when that day has none. Equal start and end means none. */
fun Settings.quietWindow(day: DayOfWeek): HourWindow? {
    if (!quietDayOn(quietDays, day)) return null
    val week = HourWindow(nightDimStartHour, nightDimEndHour)
    val weekend = HourWindow(quietWeekendStartHour, quietWeekendEndHour)
    val w = if (quietWeekendSeparate && isWeekend(day, weekend)) weekend else week
    return w.takeUnless { it.allDay }
}

/** Whether [at] is in quiet hours. A window past midnight belongs to the day it starts on. */
fun Settings.inQuietHours(at: LocalDateTime): Boolean {
    val today = quietWindow(at.dayOfWeek)
    val yesterday = quietWindow(at.dayOfWeek.minus(1))
    return (today != null && (if (today.wraps) at.hour >= today.from else at.hour in today.from until today.to)) ||
        (yesterday != null && yesterday.wraps && at.hour < yesterday.to)
}

/** The hour the quiet hours in force at [at] end. Only meaningful inside quiet hours. */
private fun Settings.quietEndHour(at: LocalDateTime): Int {
    val yesterday = quietWindow(at.dayOfWeek.minus(1))
    if (yesterday != null && yesterday.wraps && at.hour < yesterday.to) return yesterday.to
    return quietWindow(at.dayOfWeek)?.to ?: 0
}

fun Settings.inAlarmHours(at: LocalDateTime): Boolean = when {
    alarmQuietHours -> !inQuietHours(at)
    else -> !alarmHoursLimited || com.homedeck.alarm.inAlarmHours(at.dayOfWeek, at.hour, ::alarmWindow)
}

/** The alarm hours in force at [at], e.g. "22:00–07:00"; null when alarm hours aren't limited. */
fun Settings.alarmHoursText(at: LocalDateTime): String? {
    if (alarmQuietHours) return "outside quiet hours"
    if (!alarmHoursLimited) return null
    val yesterday = alarmWindow(at.dayOfWeek.minus(1))
    val w = if (yesterday.wraps && at.hour < yesterday.to) yesterday else alarmWindow(at.dayOfWeek)
    return if (w.allDay) "all day" else "%02d:00–%02d:00".format(w.from, w.to)
}

/** When alarms can next sound, e.g. "22:00", while outside the alarm hours; null inside them. */
fun Settings.alarmsQuietUntil(at: LocalDateTime): String? {
    if (inAlarmHours(at)) return null
    if (alarmQuietHours) return "%02d:00".format(quietEndHour(at))
    val today = alarmWindow(at.dayOfWeek)
    val from = if (!today.allDay && at.hour < today.from) today.from else alarmWindow(at.dayOfWeek.plus(1)).let { if (it.allDay) 0 else it.from }
    return "%02d:00".format(from)
}
