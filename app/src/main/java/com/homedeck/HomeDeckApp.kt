package com.homedeck

import android.app.Application
import com.homedeck.alarm.AlarmController
import com.homedeck.alarm.AlarmSettings
import com.homedeck.alarm.GlucoseReading as AlarmReading
import com.homedeck.deck.DeckRepository
import com.homedeck.deck.HomeAssistantClient
import com.homedeck.glucose.GlucosePollService
import com.homedeck.glucose.GlucoseRepository
import com.homedeck.glucose.GlucoseState
import com.homedeck.glucose.LibreLinkUpCredentials
import com.homedeck.settings.Settings
import com.homedeck.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Application-level wiring. Plain lazy singletons, no DI container. */
class HomeDeckApp : Application() {
    val settingsRepo by lazy { SettingsRepository(this) }
    val glucose: GlucoseRepository by lazy { GlucosePollService.repository(this) }
    val deckRepo by lazy { DeckRepository(this) }
    val ha by lazy { HomeAssistantClient() }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val processStartMillis = System.currentTimeMillis()

    override fun onCreate() {
        super.onCreate()
        AlarmController.init(this)
        GlucosePollService.credentialsProvider = {
            settingsRepo.lluCredentials()?.let { (email, password) -> LibreLinkUpCredentials(email, password) }
        }
        scope.launch {
            if (settingsRepo.lluCredentials() != null) GlucosePollService.start(this@HomeDeckApp)
        }
        bridgeGlucoseToAlarms()
    }

    /** Home Assistant (base URL, token) or null when either is not configured. */
    suspend fun haConfig(): Pair<String, String>? {
        val base = settingsRepo.settings.first().haBaseUrl.takeIf { it.isNotBlank() } ?: return null
        val token = settingsRepo.haToken() ?: return null
        return base to token
    }

    /**
     * Feeds the alarm engine on every glucose state or settings change, and every 30 s so that
     * staleness is detected even when no new reading arrives.
     */
    private fun bridgeGlucoseToAlarms() {
        val ticks: Flow<Unit> = flow {
            while (true) {
                emit(Unit)
                delay(30_000L)
            }
        }
        combine(glucose.state, settingsRepo.settings, ticks) { state, settings, _ -> state to settings }
            .onEach { (state, settings) -> applyAlarms(state, settings) }
            .launchIn(scope)
    }

    private suspend fun applyAlarms(state: GlucoseState, settings: Settings) {
        val reading = state.latest?.let { AlarmReading(it.timestampMillis, it.mgdl.roundToInt()) }
        val thresholds = AlarmSettings(
            enabled = settings.alarmEnabled,
            urgentLowMgdl = settings.urgentLowMgDl,
            lowMgdl = settings.lowMgDl,
            highMgdl = settings.highMgDl,
            staleMinutes = settings.staleMinutes,
            glucoseConfigured = settingsRepo.lluCredentials() != null,
            monitoringStartedMillis = processStartMillis,
        )
        // Inconsistent thresholds (e.g. low above high) fall back to the defaults rather than silencing alarms.
        val alarmSettings = if (thresholds.thresholdsConsistent()) thresholds
        else AlarmSettings().copy(
            enabled = settings.alarmEnabled,
            glucoseConfigured = thresholds.glucoseConfigured,
            monitoringStartedMillis = processStartMillis,
        )
        AlarmController.update(reading, alarmSettings)
    }
}
