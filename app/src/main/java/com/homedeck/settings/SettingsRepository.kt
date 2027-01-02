package com.homedeck.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.homedeck.diagnostics.DiagLog
import com.homedeck.glucose.LibreLinkUpException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

internal val Context.homeDeckStore: DataStore<Preferences> by preferencesDataStore(
    name = "homedeck",
    // An unreadable file is replaced: HomeDeck then starts at setup, where it would otherwise crash at every start.
    corruptionHandler = ReplaceFileCorruptionHandler {
        DiagLog.log("settings", "file damaged; starting afresh")
        emptyPreferences()
    },
    produceMigrations = { listOf(doodlesToNerdoChat) },
)

class SettingsRepository(context: Context) {
    private val store: DataStore<Preferences> = context.applicationContext.homeDeckStore

    val settings: Flow<Settings> = store.data.map { it.settings() }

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

    private fun Preferences.settings() = toSettings().copy(lluEmailPresent = LLU_EMAIL in this)

    /** Saves all non-secret settings. Callers validate with [Settings.validationError] first. */
    suspend fun save(s: Settings) {
        store.edit { it.write(s) }
    }

    /** Changes the settings as they are now, in one step, so nothing saved from elsewhere meanwhile is lost. */
    suspend fun update(change: (Settings) -> Settings) {
        store.edit { it.write(change(it.settings())) }
    }

    /** Applies the companion's [edits] to the settings as they are now, or saves nothing and says why. */
    internal suspend fun applyEdits(edits: Map<String, String>): Result<Settings> {
        var result = Result.failure<Settings>(IllegalStateException())
        store.edit { stored ->
            result = applyRemoteEdits(stored.settings(), edits).onSuccess { stored.writeFromOutside(it) }
        }
        return result
    }

    /** Saves settings that weren't typed on the Show: from the companion or a file. */
    suspend fun saveFromOutside(s: Settings) {
        store.edit { it.writeFromOutside(s) }
    }

    /**
     * If these settings point Home Assistant somewhere else, its token is forgotten;
     * otherwise whoever sent them could have it sent to their own server.
     */
    private fun MutablePreferences.writeFromOutside(s: Settings) {
        if (!sameServer(this[HA_BASE_URL].orEmpty(), s.haBaseUrl)) remove(HA_TOKEN)
        write(s)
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
            if (pairing == null) {
                it.remove(PC_PAIRING)
                it.remove(PC_MACS)
            } else it[PC_PAIRING] = SecretStore.encrypt(pairing)
        }
    }

    /** The paired PC's network cards, for waking it; empty until its companion has said. */
    internal val pcMacs: Flow<List<String>> = store.data
        .map { it[PC_MACS].orEmpty().split(',').filter(String::isNotEmpty) }
        .distinctUntilChanged()

    internal suspend fun setPcMacs(macs: List<String>) {
        store.edit { it[PC_MACS] = macs.joinToString(",") }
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
            it.remove(PC_MACS)
            it.remove(PHONES)
        }
    }

    /** Phones whose HomeDeck app may change settings here. */
    internal val phones: Flow<List<PairedPhone>> = store.data
        .map { it[PHONES].orEmpty().lines().filter(String::isNotEmpty).map { line -> PairedPhone(line.substringBefore(' '), line.substringAfter(' ')) } }
        .distinctUntilChanged()

    internal suspend fun addPhone(tokenHash: String, name: String) {
        store.edit { it[PHONES] = it[PHONES].orEmpty() + "$tokenHash $name\n" }
    }

    internal suspend fun removePhone(tokenHash: String) {
        store.edit { it[PHONES] = it[PHONES].orEmpty().lines().filterNot { l -> l.startsWith("$tokenHash ") }.joinToString("\n") }
    }

    /** What the settings file holds besides [storedSettings]. */
    private companion object {
        val LLU_EMAIL = stringPreferencesKey("llu_email_enc")
        val LLU_PASSWORD = stringPreferencesKey("llu_password_enc")
        val ALARMS_PAUSED_UNTIL = longPreferencesKey("alarms_paused_until")
        val MUTED_UNTIL = longPreferencesKey("muted_until")
        val HA_TOKEN = stringPreferencesKey("ha_token_enc")
        val PC_PAIRING = stringPreferencesKey("pc_spotify_pairing")
        val PC_MACS = stringPreferencesKey("pc_macs")
        val PHONES = stringPreferencesKey("phones")
    }
}

/** [tokenHash] is the SHA-256 of its token, which only the phone has. */
internal data class PairedPhone(val tokenHash: String, val name: String)
