package com.homedeck

import android.app.Application
import com.homedeck.alarm.AlarmController
import com.homedeck.alarm.AlarmSettings
import com.homedeck.alarm.AlarmType
import com.homedeck.alarm.GlucoseReading as AlarmReading
import com.homedeck.deck.ActionRunner
import com.homedeck.deck.DeckRepository
import com.homedeck.deck.HomeAssistantClient
import com.homedeck.glucose.GlucosePollService
import com.homedeck.glucose.GlucoseRepository
import com.homedeck.glucose.GlucoseState
import com.homedeck.glucose.LibreLinkUpCredentials
import com.homedeck.glucose.Trend
import com.homedeck.settings.GlucoseUnit
import com.homedeck.settings.Settings
import com.homedeck.settings.SettingsRepository
import com.homedeck.settings.exportJson
import com.homedeck.settings.importJson
import com.homedeck.web.WebApi
import com.homedeck.web.WebDeps
import com.homedeck.web.WebServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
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
    val processStartMillis = System.currentTimeMillis()

    override fun onCreate() {
        super.onCreate()
        AlarmController.init(this)
        GlucosePollService.credentialsProvider = {
            settingsRepo.lluCredentials()?.let { (email, password) -> LibreLinkUpCredentials(email, password) }
        }
        GlucosePollService.preferredPatientIdProvider = {
            settingsRepo.settings.first().lluPatientId.ifBlank { null }
        }
        scope.launch {
            if (settingsRepo.lluCredentials() != null) GlucosePollService.start(this@HomeDeckApp)
        }
        bridgeGlucoseToAlarms()
        runWebDashboard()
    }

    /** Starts, restarts or stops the LAN dashboard whenever its settings change. */
    private fun runWebDashboard() {
        val api = WebApi(
            WebDeps(
                settings = { settingsRepo.settings.first() },
                glucose = { glucose.state.value },
                history = { from -> glucose.history(from, Long.MAX_VALUE).first() },
                buttons = { deckRepo.buttons.first() },
                exportConfig = { exportJson(settingsRepo.settings.first(), deckRepo.buttons.first()) },
                importConfig = { importJson(it, settingsRepo.settings.first()) },
                saveConfig = { settingsRepo.save(it.settings); deckRepo.save(it.deckButtons) },
                press = { ActionRunner(haConfig = { haConfig() }, ha = ha).run(it) },
                page = { assets.open("web/index.html").use { it.readBytes() } },
            ),
        )
        var server: WebServer? = null
        settingsRepo.settings
            .map { s -> if (s.webEnabled && s.webToken.isNotEmpty()) s.webPort else null }
            .distinctUntilChanged()
            .onEach { port ->
                server?.stop()
                server = port?.let { p ->
                    try {
                        WebServer(p, api::handle).also { it.start(scope) }
                    } catch (e: java.io.IOException) {
                        android.util.Log.w("HomeDeckApp", "Web dashboard could not bind port $p", e)
                        null
                    }
                }
            }
            .launchIn(scope)
    }

    /** Home Assistant (base URL, token) or null when either is not configured. */
    suspend fun haConfig(): Pair<String, String>? {
        val base = settingsRepo.settings.first().haBaseUrl.takeIf { it.isNotBlank() } ?: return null
        val token = settingsRepo.haToken() ?: return null
        return base to token
    }

    /** Settings "Test connection": one LibreLinkUp fetch and one Home Assistant ping. Returns a user-facing report. */
    suspend fun testConnections(): String {
        val lluReport = if (glucose.demoMode) {
            "LibreLinkUp: demo mode is on, real connection not tested"
        } else {
            runCatching { glucose.poll() }.fold(
                onSuccess = { if (it == null) "LibreLinkUp: connected, no readings yet" else "LibreLinkUp: connected, reading received" },
                onFailure = { "LibreLinkUp: ${it.message ?: "failed"}" },
            )
        }
        val haReport = haConfig()?.let { (base, token) ->
            ha.ping(base, token).fold(
                onSuccess = { "Home Assistant: reachable" },
                onFailure = { "Home Assistant: ${it.message ?: "failed"}" },
            )
        } ?: "Home Assistant: not configured"
        return "$lluReport\n$haReport"
    }

    /**
     * Feeds the alarm engine and the glucose repository on every glucose state or settings change,
     * and every 30 s so that staleness is detected even when no new reading arrives.
     */
    private fun bridgeGlucoseToAlarms() {
        val ticks: Flow<Unit> = flow {
            while (true) {
                emit(Unit)
                delay(30_000L)
            }
        }
        combine(glucose.state, settingsRepo.settings, ticks) { state, settings, _ -> state to settings }
            .onEach { (state, settings) ->
                GlucosePollService.setPollIntervalMs(settings.pollIntervalSeconds * 1000L)
                glucose.historyRetentionDays = settings.historyRetentionDays
                applyAlarms(state, settings)
            }
            .launchIn(scope)
    }

    private suspend fun applyAlarms(state: GlucoseState, settings: Settings) {
        val reading = state.latest?.let { AlarmReading(it.timestampMillis, it.mgdl.roundToInt()) }
        // Alarms need a finished onboarding (no silent treatment thresholds) and a source: real credentials or demo.
        val configured = settings.onboardingComplete && (state.demo || settingsRepo.lluCredentials() != null)
        val thresholds = AlarmSettings(
            enabled = settings.alarmEnabled,
            urgentLowMgdl = settings.urgentLowMgDl,
            lowMgdl = settings.lowMgDl,
            highMgdl = settings.highMgDl,
            hysteresisMgdl = settings.hysteresisMgDl,
            staleMinutes = settings.staleMinutes,
            glucoseConfigured = configured,
            monitoringStartedMillis = processStartMillis,
            snoozeMinutes = AlarmType.entries.associateWith { settings.alarmSnoozeMinutes },
        )
        // Inconsistent thresholds (e.g. low above high) fall back to the defaults rather than silencing alarms.
        val alarmSettings = if (thresholds.thresholdsConsistent()) thresholds
        else AlarmSettings().let { d -> thresholds.copy(urgentLowMgdl = d.urgentLowMgdl, lowMgdl = d.lowMgdl, highMgdl = d.highMgdl) }
        val display = AlarmController.Display(
            mmol = settings.units == GlucoseUnit.MMOL,
            brightness = settings.alarmBrightnessPercent / 100f,
            trend = trendLabel(state.latest?.trend),
        )
        AlarmController.update(
            reading,
            alarmSettings,
            volumePercent = settings.alarmVolumePercent,
            display = display,
        )
    }

    private fun trendLabel(trend: Trend?): String? = when (trend) {
        null -> null
        Trend.FALLING_QUICKLY -> "Falling fast"
        Trend.FALLING -> "Falling"
        Trend.STABLE -> "Steady"
        Trend.RISING -> "Rising"
        Trend.RISING_QUICKLY -> "Rising fast"
    }
}
