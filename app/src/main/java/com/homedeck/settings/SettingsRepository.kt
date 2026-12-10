package com.homedeck.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.homedeck.alarm.MGDL_PER_MMOL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.Locale
import kotlin.math.roundToInt

internal val Context.homeDeckStore: DataStore<Preferences> by preferencesDataStore(name = "homedeck")

enum class GlucoseUnit { MG_DL, MMOL }
enum class Panel { CLOCK, GLUCOSE, DECK }
enum class ThemeMode { AUTO, DAY, NIGHT }

/** Night look: the normal range colours dimmed (default, readable), or all-red for dark adaptation. */
enum class NightStyle { DIM_COLOUR, RED }
enum class ClockFont { SANS, SERIF, MONO }

/** Inclusive ranges enforced by [Settings.validationError] and clamped on load. */
object SettingsLimits {
    val THRESHOLD_MGDL = 20..600
    val STALE_MINUTES = 1..240
    val HYSTERESIS_MGDL = 0..30
    val SNOOZE_MINUTES = 1..120
    /** Capped at 10 so the 20-minute away grace always spans at least two missed checks. */
    val PHONE_CHECK_MINUTES = 1..10
    val REPEAT_MINUTES = 0..60
    val PERCENT = 0..100
    val BRIGHTNESS = 1..100
    val POLL_SECONDS = 30..300
    val HISTORY_DAYS = 1..365
    val AUTO_RETURN_MINUTES = 0..60
    val INACTIVITY_MINUTES = 0..120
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
    val units: GlucoseUnit = GlucoseUnit.MMOL,
    val lluEmailPresent: Boolean = false,
    val lluPatientId: String = "",
    val haBaseUrl: String = "",
    /** Bluetooth MAC of the paired phone; when set, only urgent low sounds while the phone is out of range. */
    val alarmPhoneBluetooth: String = "",
    /** How often to page the phone; longer saves phone battery. */
    val alarmPhoneCheckMinutes: Int = 5,
    val clock24h: Boolean = true,
    val clockShowSeconds: Boolean = false,
    val clockLeadingZero: Boolean = true,
    val clockFont: ClockFont = ClockFont.SANS,
    val clockBold: Boolean = false,
    /** 0xRRGGBB, or null for the theme colour. */
    val clockColorRgb: Int? = null,
    val clockShowGlucose: Boolean = true,
    /** PC media controls on the clock, shown while the companion is paired. */
    val clockMediaControls: Boolean = true,
    val showPageIndicators: Boolean = true,
    val animationsEnabled: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.AUTO,
    val nightStyle: NightStyle = NightStyle.DIM_COLOUR,
    /** LAN web dashboard. Off by default; [webToken] is the access code the browser must send. */
    val webEnabled: Boolean = false,
    val webPort: Int = 8080,
    val webToken: String = "",
    val defaultPanel: Panel = Panel.CLOCK,
    val enabledPanels: Set<Panel> = Panel.entries.toSet(),
    val panelOrder: List<Panel> = listOf(Panel.CLOCK, Panel.GLUCOSE, Panel.DECK),
    val startOnLastPanel: Boolean = false,
    val autoReturnMinutes: Int = 0,
    val nightDimStartHour: Int = 22,
    val nightDimEndHour: Int = 7,
    val nightBrightness: Int = 5,
    val dayBrightnessPercent: Int = 100,
    val alarmBrightnessPercent: Int = 100,
    val inactivityDimMinutes: Int = 0,
    val screenTimeoutMinutes: Int = 0,
    val blankDuringQuietHours: Boolean = false,
    val urgentLowMgDl: Int = 55,
    val lowMgDl: Int = 70,
    val highMgDl: Int = 250,
    val hysteresisMgDl: Int = 5,
    val staleMinutes: Int = 20,
    val pollIntervalSeconds: Int = 60,
    val historyRetentionDays: Int = 30,
    val alarmEnabled: Boolean = true,
    val alarmSnoozeMinutes: Int = 15,
    /** 0 means the alarm loops without a repeat policy. */
    val alarmRepeatMinutes: Int = 0,
    val alarmVolumePercent: Int = 100,
    val dataLossNotifications: Boolean = true,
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

/** Null when the three thresholds are in range and ordered urgent low < low < high. */
fun thresholdsError(urgentLowMgDl: Int, lowMgDl: Int, highMgDl: Int): String? = when {
    urgentLowMgDl !in SettingsLimits.THRESHOLD_MGDL || lowMgDl !in SettingsLimits.THRESHOLD_MGDL ||
        highMgDl !in SettingsLimits.THRESHOLD_MGDL -> "Thresholds must be 20-600 mg/dL (1.1-33.3 mmol/L)"
    !(urgentLowMgDl < lowMgDl && lowMgDl < highMgDl) -> "Need urgent low < low < high"
    else -> null
}

/** First problem with these settings, or null when they can be saved. */
fun Settings.validationError(): String? = when {
    alarmPhoneBluetooth.isNotBlank() && !Regex("""([0-9A-F]{2}:){5}[0-9A-F]{2}""").matches(alarmPhoneBluetooth.trim()) ->
        "Choose the phone from the paired Bluetooth devices"
    haBaseUrl.isNotBlank() && !haBaseUrl.startsWith("http://", true) && !haBaseUrl.startsWith("https://", true) ->
        "HA URL must start with http:// or https://"
    thresholdsError(urgentLowMgDl, lowMgDl, highMgDl) != null -> thresholdsError(urgentLowMgDl, lowMgDl, highMgDl)
    staleMinutes !in SettingsLimits.STALE_MINUTES -> "Stale minutes must be 1-240"
    hysteresisMgDl !in SettingsLimits.HYSTERESIS_MGDL -> "Hysteresis must be 0-30 mg/dL"
    nightDimStartHour !in SettingsLimits.HOURS || nightDimEndHour !in SettingsLimits.HOURS -> "Night hours must be 0-23"
    nightBrightness !in SettingsLimits.PERCENT -> "Night brightness must be 0-100"
    webEnabled && webPort !in 1024..65535 -> "Web port must be 1024-65535"
    dayBrightnessPercent !in SettingsLimits.BRIGHTNESS || alarmBrightnessPercent !in SettingsLimits.BRIGHTNESS ->
        "Brightness must be 1-100"
    alarmVolumePercent !in SettingsLimits.PERCENT -> "Alarm volume must be 0-100"
    alarmSnoozeMinutes !in SettingsLimits.SNOOZE_MINUTES -> "Snooze must be 1-120 minutes"
    alarmPhoneCheckMinutes !in SettingsLimits.PHONE_CHECK_MINUTES -> "Phone check must be every 1-10 minutes"
    alarmRepeatMinutes !in SettingsLimits.REPEAT_MINUTES -> "Repeat must be 0-60 minutes (0 = loop only)"
    pollIntervalSeconds !in SettingsLimits.POLL_SECONDS -> "Polling interval must be 30-300 seconds"
    historyRetentionDays !in SettingsLimits.HISTORY_DAYS -> "History retention must be 1-365 days"
    autoReturnMinutes !in SettingsLimits.AUTO_RETURN_MINUTES -> "Auto-return must be 0-60 minutes"
    inactivityDimMinutes !in SettingsLimits.INACTIVITY_MINUTES -> "Inactivity dim must be 0-120 minutes"
    screenTimeoutMinutes !in SettingsLimits.SCREEN_TIMEOUT_MINUTES -> "Screen timeout must be 0-120 minutes"
    clockColorRgb != null && clockColorRgb !in SettingsLimits.RGB -> "Clock colour must be a hex value RRGGBB"
    enabledPanels.isEmpty() || defaultPanel !in enabledPanels -> "The default panel must be enabled"
    panelOrder.size != Panel.entries.size || panelOrder.toSet() != Panel.entries.toSet() ->
        "Panel order must list each panel once"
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

    /** Saves all non-secret settings. Callers validate with [Settings.validationError] first. */
    suspend fun save(s: Settings) {
        store.edit {
            it[ONBOARDING] = s.onboardingComplete
            it[UNITS] = s.units.name
            it[LLU_PATIENT] = s.lluPatientId.trim()
            it[HA_BASE_URL] = s.haBaseUrl.trim()
            it[ALARM_PHONE_BLUETOOTH] = s.alarmPhoneBluetooth.trim()
            it[ALARM_PHONE_CHECK] = s.alarmPhoneCheckMinutes
            it[CLOCK_24H] = s.clock24h
            it[CLOCK_SECONDS] = s.clockShowSeconds
            it[CLOCK_LEADING_ZERO] = s.clockLeadingZero
            it[CLOCK_FONT] = s.clockFont.name
            it[CLOCK_BOLD] = s.clockBold
            if (s.clockColorRgb == null) it.remove(CLOCK_COLOR) else it[CLOCK_COLOR] = s.clockColorRgb
            it[CLOCK_GLUCOSE] = s.clockShowGlucose
            it[CLOCK_MEDIA] = s.clockMediaControls
            it[PAGE_INDICATORS] = s.showPageIndicators
            it[ANIMATIONS] = s.animationsEnabled
            it[THEME] = s.themeMode.name
            it[NIGHT_STYLE] = s.nightStyle.name
            it[WEB_ENABLED] = s.webEnabled
            it[WEB_PORT] = s.webPort
            it[WEB_TOKEN] = s.webToken
            it[DEFAULT_PANEL] = s.defaultPanel.name
            it[ENABLED_PANELS] = s.enabledPanels.toList().encodePanels()
            it[PANEL_ORDER] = s.panelOrder.encodePanels()
            it[START_LAST] = s.startOnLastPanel
            it[AUTO_RETURN] = s.autoReturnMinutes
            it[NIGHT_START] = s.nightDimStartHour
            it[NIGHT_END] = s.nightDimEndHour
            it[NIGHT_BRIGHTNESS] = s.nightBrightness
            it[DAY_BRIGHTNESS] = s.dayBrightnessPercent
            it[ALARM_BRIGHTNESS] = s.alarmBrightnessPercent
            it[INACTIVITY_DIM] = s.inactivityDimMinutes
            it[SCREEN_TIMEOUT] = s.screenTimeoutMinutes
            it[QUIET_HOURS_BLANK] = s.blankDuringQuietHours
            it[URGENT_LOW] = s.urgentLowMgDl
            it[LOW] = s.lowMgDl
            it[HIGH] = s.highMgDl
            it[HYSTERESIS] = s.hysteresisMgDl
            it[STALE] = s.staleMinutes
            it[POLL_SECONDS] = s.pollIntervalSeconds
            it[HISTORY_DAYS] = s.historyRetentionDays
            it[ALARM_ENABLED] = s.alarmEnabled
            it[SNOOZE] = s.alarmSnoozeMinutes
            it[REPEAT] = s.alarmRepeatMinutes
            it[ALARM_VOLUME] = s.alarmVolumePercent
            it[DATA_LOSS_NOTIFY] = s.dataLossNotifications
        }
    }

    suspend fun setLluCredentials(email: String, password: String) {
        store.edit {
            it[LLU_EMAIL] = SecretStore.encrypt(email.trim())
            it[LLU_PASSWORD] = SecretStore.encrypt(password)
        }
    }

    suspend fun lluCredentials(): Pair<String, String>? {
        val p = store.data.first()
        val email = p[LLU_EMAIL] ?: return null
        val password = p[LLU_PASSWORD] ?: return null
        return runCatching { SecretStore.decrypt(email) to SecretStore.decrypt(password) }.getOrNull()
    }

    internal val pcSpotifyPairing: Flow<String?> = store.data
        .map { it[PC_SPOTIFY] }
        .distinctUntilChanged()
        .map { encrypted -> encrypted?.let { runCatching { SecretStore.decrypt(it) }.getOrNull() } }
        .flowOn(Dispatchers.IO)

    internal suspend fun setPcSpotifyPairing(pairing: String?) {
        store.edit {
            if (pairing == null) it.remove(PC_SPOTIFY)
            else it[PC_SPOTIFY] = SecretStore.encrypt(pairing)
        }
    }

    suspend fun setHaToken(token: String) {
        store.edit { it[HA_TOKEN] = SecretStore.encrypt(token.trim()) }
    }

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
            it.remove(PC_SPOTIFY)
        }
    }

    private fun Preferences.toSettings(): Settings {
        val d = Settings()
        val L = SettingsLimits
        return Settings(
            onboardingComplete = this[ONBOARDING] ?: d.onboardingComplete,
            units = enumOr(this[UNITS], d.units),
            lluEmailPresent = this[LLU_EMAIL] != null,
            lluPatientId = this[LLU_PATIENT] ?: d.lluPatientId,
            haBaseUrl = this[HA_BASE_URL] ?: d.haBaseUrl,
            alarmPhoneBluetooth = this[ALARM_PHONE_BLUETOOTH] ?: d.alarmPhoneBluetooth,
            alarmPhoneCheckMinutes = this[ALARM_PHONE_CHECK]?.coerceIn(L.PHONE_CHECK_MINUTES) ?: d.alarmPhoneCheckMinutes,
            clock24h = this[CLOCK_24H] ?: d.clock24h,
            clockShowSeconds = this[CLOCK_SECONDS] ?: d.clockShowSeconds,
            clockLeadingZero = this[CLOCK_LEADING_ZERO] ?: d.clockLeadingZero,
            clockFont = enumOr(this[CLOCK_FONT], d.clockFont),
            clockBold = this[CLOCK_BOLD] ?: d.clockBold,
            clockColorRgb = this[CLOCK_COLOR],
            clockShowGlucose = this[CLOCK_GLUCOSE] ?: d.clockShowGlucose,
            clockMediaControls = this[CLOCK_MEDIA] ?: d.clockMediaControls,
            showPageIndicators = this[PAGE_INDICATORS] ?: d.showPageIndicators,
            animationsEnabled = this[ANIMATIONS] ?: d.animationsEnabled,
            themeMode = enumOr(this[THEME], d.themeMode),
            nightStyle = enumOr(this[NIGHT_STYLE], d.nightStyle),
            webEnabled = this[WEB_ENABLED] ?: d.webEnabled,
            webPort = this[WEB_PORT]?.takeIf { it in 1024..65535 } ?: d.webPort,
            webToken = this[WEB_TOKEN] ?: d.webToken,
            defaultPanel = enumOr(this[DEFAULT_PANEL], d.defaultPanel),
            enabledPanels = decodePanels(this[ENABLED_PANELS])?.toSet() ?: d.enabledPanels,
            panelOrder = decodePanels(this[PANEL_ORDER])
                ?.takeIf { it.size == Panel.entries.size && it.toSet() == Panel.entries.toSet() }
                ?: d.panelOrder,
            startOnLastPanel = this[START_LAST] ?: d.startOnLastPanel,
            autoReturnMinutes = this[AUTO_RETURN]?.coerceIn(L.AUTO_RETURN_MINUTES) ?: d.autoReturnMinutes,
            nightDimStartHour = this[NIGHT_START]?.coerceIn(L.HOURS) ?: d.nightDimStartHour,
            nightDimEndHour = this[NIGHT_END]?.coerceIn(L.HOURS) ?: d.nightDimEndHour,
            nightBrightness = this[NIGHT_BRIGHTNESS]?.coerceIn(L.PERCENT) ?: d.nightBrightness,
            dayBrightnessPercent = this[DAY_BRIGHTNESS]?.coerceIn(L.BRIGHTNESS) ?: d.dayBrightnessPercent,
            alarmBrightnessPercent = this[ALARM_BRIGHTNESS]?.coerceIn(L.BRIGHTNESS) ?: d.alarmBrightnessPercent,
            inactivityDimMinutes = this[INACTIVITY_DIM]?.coerceIn(L.INACTIVITY_MINUTES) ?: d.inactivityDimMinutes,
            screenTimeoutMinutes = this[SCREEN_TIMEOUT]?.coerceIn(L.SCREEN_TIMEOUT_MINUTES) ?: d.screenTimeoutMinutes,
            blankDuringQuietHours = this[QUIET_HOURS_BLANK] ?: d.blankDuringQuietHours,
            urgentLowMgDl = this[URGENT_LOW] ?: d.urgentLowMgDl,
            lowMgDl = this[LOW] ?: d.lowMgDl,
            highMgDl = this[HIGH] ?: d.highMgDl,
            hysteresisMgDl = this[HYSTERESIS]?.coerceIn(L.HYSTERESIS_MGDL) ?: d.hysteresisMgDl,
            staleMinutes = this[STALE] ?: d.staleMinutes,
            pollIntervalSeconds = this[POLL_SECONDS]?.coerceIn(L.POLL_SECONDS) ?: d.pollIntervalSeconds,
            historyRetentionDays = this[HISTORY_DAYS]?.coerceIn(L.HISTORY_DAYS) ?: d.historyRetentionDays,
            alarmEnabled = this[ALARM_ENABLED] ?: d.alarmEnabled,
            alarmSnoozeMinutes = this[SNOOZE]?.coerceIn(L.SNOOZE_MINUTES) ?: d.alarmSnoozeMinutes,
            alarmRepeatMinutes = this[REPEAT]?.coerceIn(L.REPEAT_MINUTES) ?: d.alarmRepeatMinutes,
            alarmVolumePercent = this[ALARM_VOLUME]?.coerceIn(L.PERCENT) ?: d.alarmVolumePercent,
            dataLossNotifications = this[DATA_LOSS_NOTIFY] ?: d.dataLossNotifications,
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
        val ALARM_PHONE_CHECK = intPreferencesKey("alarm_phone_check_minutes")
        val ALARMS_PAUSED_UNTIL = longPreferencesKey("alarms_paused_until")
        val HA_TOKEN = stringPreferencesKey("ha_token_enc")
        val CLOCK_24H = booleanPreferencesKey("clock_24h")
        val CLOCK_SECONDS = booleanPreferencesKey("clock_seconds")
        val CLOCK_LEADING_ZERO = booleanPreferencesKey("clock_leading_zero")
        val CLOCK_FONT = stringPreferencesKey("clock_font")
        val CLOCK_BOLD = booleanPreferencesKey("clock_bold")
        val CLOCK_COLOR = intPreferencesKey("clock_color_rgb")
        val PC_SPOTIFY = stringPreferencesKey("pc_spotify_pairing")
        val CLOCK_GLUCOSE = booleanPreferencesKey("clock_show_glucose")
        val CLOCK_MEDIA = booleanPreferencesKey("clock_media_controls")
        val PAGE_INDICATORS = booleanPreferencesKey("show_page_indicators")
        val ANIMATIONS = booleanPreferencesKey("animations_enabled")
        val THEME = stringPreferencesKey("theme_mode")
        val NIGHT_STYLE = stringPreferencesKey("night_style")
        val WEB_ENABLED = booleanPreferencesKey("web_enabled")
        val WEB_PORT = intPreferencesKey("web_port")
        val WEB_TOKEN = stringPreferencesKey("web_token")
        val DEFAULT_PANEL = stringPreferencesKey("default_panel")
        val ENABLED_PANELS = stringPreferencesKey("enabled_panels")
        val PANEL_ORDER = stringPreferencesKey("panel_order")
        val START_LAST = booleanPreferencesKey("start_on_last_panel")
        val AUTO_RETURN = intPreferencesKey("auto_return_minutes")
        val NIGHT_START = intPreferencesKey("night_start")
        val NIGHT_END = intPreferencesKey("night_end")
        val NIGHT_BRIGHTNESS = intPreferencesKey("night_brightness")
        val DAY_BRIGHTNESS = intPreferencesKey("day_brightness")
        val ALARM_BRIGHTNESS = intPreferencesKey("alarm_brightness")
        val INACTIVITY_DIM = intPreferencesKey("inactivity_dim_minutes")
        val SCREEN_TIMEOUT = intPreferencesKey("screen_timeout_minutes")
        val QUIET_HOURS_BLANK = booleanPreferencesKey("blank_during_quiet_hours")
        val URGENT_LOW = intPreferencesKey("urgent_low_mgdl")
        val LOW = intPreferencesKey("low_mgdl")
        val HIGH = intPreferencesKey("high_mgdl")
        val HYSTERESIS = intPreferencesKey("hysteresis_mgdl")
        val STALE = intPreferencesKey("stale_minutes")
        val POLL_SECONDS = intPreferencesKey("poll_interval_seconds")
        val HISTORY_DAYS = intPreferencesKey("history_retention_days")
        val ALARM_ENABLED = booleanPreferencesKey("alarm_enabled")
        val SNOOZE = intPreferencesKey("alarm_snooze_minutes")
        val REPEAT = intPreferencesKey("alarm_repeat_minutes")
        val ALARM_VOLUME = intPreferencesKey("alarm_volume_percent")
        val DATA_LOSS_NOTIFY = booleanPreferencesKey("data_loss_notifications")
    }
}

private inline fun <reified E : Enum<E>> enumOr(raw: String?, default: E): E =
    runCatching { enumValueOf<E>(raw ?: "") }.getOrDefault(default)

private fun List<Panel>.encodePanels(): String = joinToString(",") { it.name }

private fun decodePanels(raw: String?): List<Panel>? =
    raw?.split(",")?.mapNotNull { n -> Panel.entries.firstOrNull { it.name == n } }?.distinct()?.takeIf { it.isNotEmpty() }
