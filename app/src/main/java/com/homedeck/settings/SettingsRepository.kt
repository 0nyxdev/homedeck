package com.homedeck.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

internal val Context.homeDeckStore: DataStore<Preferences> by preferencesDataStore(name = "homedeck")

enum class GlucoseUnit { MG_DL, MMOL }

/** Glucose thresholds and stale time are stored canonically in mg/dL and minutes. */
data class Settings(
    val units: GlucoseUnit = GlucoseUnit.MMOL,
    val lluEmailPresent: Boolean = false,
    val haBaseUrl: String = "",
    val clock24h: Boolean = true,
    val nightDimStartHour: Int = 22,
    val nightDimEndHour: Int = 7,
    val nightBrightness: Int = 5,
    val urgentLowMgDl: Int = 55,
    val lowMgDl: Int = 70,
    val highMgDl: Int = 250,
    val staleMinutes: Int = 20,
    val alarmEnabled: Boolean = true,
)

class SettingsRepository(context: Context) {
    private val store: DataStore<Preferences> = context.applicationContext.homeDeckStore

    val settings: Flow<Settings> = store.data.map { p ->
        Settings(
            units = runCatching { GlucoseUnit.valueOf(p[UNITS] ?: "") }.getOrDefault(GlucoseUnit.MMOL),
            lluEmailPresent = p[LLU_EMAIL] != null,
            haBaseUrl = p[HA_BASE_URL] ?: "",
            clock24h = p[CLOCK_24H] ?: true,
            nightDimStartHour = p[NIGHT_START] ?: 22,
            nightDimEndHour = p[NIGHT_END] ?: 7,
            nightBrightness = p[NIGHT_BRIGHTNESS] ?: 5,
            urgentLowMgDl = p[URGENT_LOW] ?: 55,
            lowMgDl = p[LOW] ?: 70,
            highMgDl = p[HIGH] ?: 180,
            staleMinutes = p[STALE] ?: 15,
            alarmEnabled = p[ALARM_ENABLED] ?: true,
        )
    }

    /** Saves all non-secret settings. */
    suspend fun save(s: Settings) {
        store.edit {
            it[UNITS] = s.units.name
            it[HA_BASE_URL] = s.haBaseUrl.trim()
            it[CLOCK_24H] = s.clock24h
            it[NIGHT_START] = s.nightDimStartHour
            it[NIGHT_END] = s.nightDimEndHour
            it[NIGHT_BRIGHTNESS] = s.nightBrightness
            it[URGENT_LOW] = s.urgentLowMgDl
            it[LOW] = s.lowMgDl
            it[HIGH] = s.highMgDl
            it[STALE] = s.staleMinutes
            it[ALARM_ENABLED] = s.alarmEnabled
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
        }
    }

    private companion object {
        val UNITS = stringPreferencesKey("units")
        val LLU_EMAIL = stringPreferencesKey("llu_email_enc")
        val LLU_PASSWORD = stringPreferencesKey("llu_password_enc")
        val HA_BASE_URL = stringPreferencesKey("ha_base_url")
        val HA_TOKEN = stringPreferencesKey("ha_token_enc")
        val CLOCK_24H = booleanPreferencesKey("clock_24h")
        val NIGHT_START = intPreferencesKey("night_start")
        val NIGHT_END = intPreferencesKey("night_end")
        val NIGHT_BRIGHTNESS = intPreferencesKey("night_brightness")
        val URGENT_LOW = intPreferencesKey("urgent_low_mgdl")
        val LOW = intPreferencesKey("low_mgdl")
        val HIGH = intPreferencesKey("high_mgdl")
        val STALE = intPreferencesKey("stale_minutes")
        val ALARM_ENABLED = booleanPreferencesKey("alarm_enabled")
    }
}
