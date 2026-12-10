package com.homedeck

import android.app.Application
import android.net.ConnectivityManager
import android.os.SystemClock
import com.homedeck.diagnostics.MonitoringAudit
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
import com.homedeck.glucose.LibreLinkUpClient
import com.homedeck.glucose.LibreLinkUpCredentials
import com.homedeck.glucose.MonitoringIssue
import com.homedeck.glucose.Trend
import com.homedeck.glucose.monitoringIssue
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
import kotlinx.coroutines.flow.MutableStateFlow
import com.homedeck.alarm.PHONE_AWAY_AFTER_MILLIS
import com.homedeck.alarm.phoneAway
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
open class HomeDeckApp : Application() {
    // The instrumented test application supplies its own loopback client.
    internal open fun createLibreLinkUpClient(): LibreLinkUpClient = LibreLinkUpClient()

    val settingsRepo by lazy { SettingsRepository(this) }
    val glucose: GlucoseRepository by lazy { GlucosePollService.repository(this) }
    val deckRepo by lazy { DeckRepository(this) }
    val ha by lazy { HomeAssistantClient() }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val processStartMillis = System.currentTimeMillis()
    private val monitoringAudit by lazy { MonitoringAudit(this) }
    private var offlineSince: Long? = null
    private var monitoringSince: Long? = null
    private var awaitingFirstAlarmInput = true
    private var alarmSource: Pair<Boolean, String>? = null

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
            if (settingsRepo.settings.first().lluEmailPresent) GlucosePollService.start(this@HomeDeckApp)
        }
        watchPhonePresence()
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
                onSuccess = {
                    GlucosePollService.start(this)
                    if (it == null) "LibreLinkUp: connected, no readings yet" else "LibreLinkUp: connected, reading received"
                },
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
        combine(glucose.state, settingsRepo.settings, GlucosePollService.health, phoneAway, ticks) { state, settings, poll, away, _ ->
            AlarmInputs(state, settings, poll.startRefused, away)
        }
            .onEach { (state, settings, startRefused, away) ->
                GlucosePollService.setPollIntervalMs(settings.pollIntervalSeconds * 1000L)
                glucose.historyRetentionDays = settings.historyRetentionDays
                applyAlarms(state, settings, startRefused, away)
            }
            .launchIn(scope)
    }

    private data class AlarmInputs(val state: GlucoseState, val settings: Settings, val startRefused: Boolean, val away: Boolean)

    /** True while the configured phone has not answered on Wi-Fi for [PHONE_AWAY_AFTER_MILLIS]. */
    val phoneAway = MutableStateFlow(false)

    /** Wall-clock time the phone last answered (or monitoring start); shown in Settings. */
    val phoneLastSeen = MutableStateFlow(System.currentTimeMillis())

    private fun watchPhonePresence() {
        scope.launch(Dispatchers.IO) {
            var lastAddress = ""
            while (true) {
                val address = settingsRepo.settings.first().alarmPhoneAddress.trim()
                val now = System.currentTimeMillis()
                if (address != lastAddress) { phoneLastSeen.value = now; lastAddress = address }
                val online = getSystemService(ConnectivityManager::class.java).activeNetwork != null
                // Our own network down proves nothing about the phone: keep it "seen" so alarms stay on.
                if (address.isNotEmpty() && (!online || phoneAnswers(address))) phoneLastSeen.value = now
                phoneAway.value = phoneAway(address.isNotEmpty(), phoneLastSeen.value, now)
                delay(60_000L)
            }
        }
    }

    /**
     * Reachability: a TCP connect that is refused still proves the phone is there (it sent a reset),
     * so probe a couple of ports and the platform echo check. ponytail: no ARP access on Android 11+.
     */
    private fun phoneAnswers(address: String): Boolean = runCatching {
        val ip = java.net.InetAddress.getByName(address)
        if (ip.isReachable(3_000)) return@runCatching true
        listOf(62078, 5353, 80).any { port ->
            try {
                java.net.Socket().use { it.connect(java.net.InetSocketAddress(ip, port), 1_500) }
                true
            } catch (e: java.net.ConnectException) {
                true // refused: host is up
            } catch (e: java.io.IOException) {
                false // timeout / unreachable
            }
        }
    }.getOrDefault(false)

    private suspend fun applyAlarms(state: GlucoseState, settings: Settings, startRefused: Boolean, away: Boolean) {
        val now = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        val selected = settings.lluPatientId
        val latest = state.latest?.takeIf { state.demo || selected.isBlank() || it.connectionId == selected }
        val reading = latest?.let { AlarmReading(it.timestampMillis, it.mgdl.roundToInt()) }
        val configured = settings.onboardingComplete && (state.demo || settings.lluEmailPresent)
        val offline = configured && !state.demo &&
            getSystemService(ConnectivityManager::class.java).activeNetwork == null
        offlineSince = if (offline) offlineSince ?: elapsed else null
        monitoringSince = if (configured) monitoringSince ?: elapsed else null
        val monitoringStarted = now - (elapsed - (monitoringSince ?: elapsed))
        val issue = if (configured) state.copy(latest = latest).monitoringIssue(
            nowMillis = now,
            elapsedMillis = elapsed,
            offlineSince = offlineSince,
            monitoringStartedMillis = monitoringStarted,
            staleMinutes = settings.staleMinutes,
            startRefused = startRefused,
            credentialsUnavailable = !state.demo && state.notConfigured,
        ) else null
        if (!state.demo) {
            monitoringAudit.record(
                issue = issue ?: if (offline) MonitoringIssue.OFFLINE else state.failure,
                configured = configured,
                receiving = state.lastSuccessMillis != null && latest != null,
                now = now,
            )
        }
        if (awaitingFirstAlarmInput && configured && !state.demo && reading == null && issue == null) return
        awaitingFirstAlarmInput = false
        val source = state.demo to (latest?.connectionId ?: selected)
        val sourceChanged = alarmSource != null && alarmSource != source
        alarmSource = source
        val thresholds = AlarmSettings(
            // Phone away: only urgent low (which ignores this flag) can sound.
            enabled = settings.alarmEnabled && !away,
            urgentLowMgdl = settings.urgentLowMgDl,
            lowMgdl = settings.lowMgDl,
            highMgdl = settings.highMgDl,
            hysteresisMgdl = settings.hysteresisMgDl,
            staleMinutes = settings.staleMinutes,
            glucoseConfigured = configured,
            monitoringStartedMillis = monitoringStarted,
            monitoringInterrupted = issue != null,
            snoozeMinutes = AlarmType.entries.associateWith { settings.alarmSnoozeMinutes },
        )
        // Inconsistent thresholds (e.g. low above high) fall back to the defaults rather than silencing alarms.
        val alarmSettings = if (thresholds.thresholdsConsistent()) thresholds
        else AlarmSettings().let { d -> thresholds.copy(urgentLowMgdl = d.urgentLowMgdl, lowMgdl = d.lowMgdl, highMgdl = d.highMgdl) }
        val display = AlarmController.Display(
            mmol = settings.units == GlucoseUnit.MMOL,
            brightness = settings.alarmBrightnessPercent / 100f,
            trend = trendLabel(latest?.trend),
            trendDirection = latest?.trend,
            monitoringIssue = issue,
            snoozeMinutes = settings.alarmSnoozeMinutes,
        )
        AlarmController.update(
            reading,
            alarmSettings,
            volumePercent = settings.alarmVolumePercent,
            nowMillis = now,
            display = display,
            resetEpisode = sourceChanged,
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
