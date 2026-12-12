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
import com.homedeck.settings.applyRemoteEdits
import com.homedeck.settings.exportJson
import com.homedeck.settings.remoteFields
import com.homedeck.media.PcClient
import com.homedeck.media.PcDiscovery
import com.homedeck.media.isUnreachable
import com.homedeck.media.PcPairing
import com.homedeck.media.SettingsReport
import com.homedeck.media.ShowStatus
import com.homedeck.settings.alarmsQuietUntil
import com.homedeck.ui.formatGlucose
import com.homedeck.ui.trendArrow
import com.homedeck.ui.unitLabel
import com.homedeck.alarm.pairedDevices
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
import com.homedeck.alarm.alarmsActive
import com.homedeck.alarm.phoneAway
import com.homedeck.settings.inAlarmHours
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import kotlinx.coroutines.flow.SharingStarted
import com.homedeck.device.roomLux
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import com.homedeck.alarm.phoneInRange
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val SETTINGS_SYNC_MS = 2_000L
private const val PC_SEARCH_MIN_MS = 60_000L
private const val PC_SEARCH_MAX_MS = 15 * 60_000L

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
        watchMuteButton()
        watchWeather()
        bridgeGlucoseToAlarms()
        runWebDashboard()
        syncCompanionSettings()
    }

    /**
     * While a PC companion is paired, reports the editable settings to it every few seconds and applies
     * any edits made there. The Show calls out, so the PC never needs a route into the device's network.
     */
    private fun syncCompanionSettings() {
        scope.launch {
            settingsRepo.pcPairing.distinctUntilChanged().collectLatest { code ->
                val client = PcClient(code?.let(PcPairing::parse) ?: return@collectLatest)
                var applied = 0L
                var error: String? = null
                var failures = 0
                var searchGap = PC_SEARCH_MIN_MS
                var nextSearch = 0L
                while (true) {
                    var unreachable = false
                    val reply = try {
                        val fields = remoteFields(settingsRepo.settings.first(), pairedDevices(this@HomeDeckApp))
                        client.syncSettings(SettingsReport(fields, applied, error, showStatus()))
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        unreachable = isUnreachable(e)
                        null
                    }
                    // Only a PC that can't be reached at all is searched for; one that answers with an error is there.
                    if (!unreachable) {
                        failures = 0
                        searchGap = PC_SEARCH_MIN_MS
                    } else if (++failures >= 3 && android.os.SystemClock.elapsedRealtime() >= nextSearch) {
                        // Gone quiet: DHCP may have moved the PC. Look for its certificate elsewhere, backing off
                        // while it stays away (switched off overnight, say). Saving the new address restarts this loop.
                        PcDiscovery.relocate(code, com.homedeck.web.localIpv4(this@HomeDeckApp))?.let {
                            settingsRepo.setPcPairing(it)
                            return@collectLatest
                        }
                        nextSearch = android.os.SystemClock.elapsedRealtime() + searchGap
                        searchGap = (searchGap * 2).coerceAtMost(PC_SEARCH_MAX_MS)
                    }
                    // The companion keeps asking until the status it gets back matches.
                    reply?.mute?.let { if (it != muteButton.value) setMute(it) }
                    if (reply != null && reply.id != 0L && reply.id != applied) {
                        val result = applyRemoteEdits(settingsRepo.settings.first(), reply.edits)
                        result.getOrNull()?.let { settingsRepo.save(it) }
                        applied = reply.id
                        error = result.exceptionOrNull()?.message ?: ""
                        continue // report the outcome straight away
                    }
                    delay(SETTINGS_SYNC_MS)
                }
            }
        }
    }

    /** Screen brightness 0-1 as last set by the home screen, or -1 before it has. */
    @Volatile var screenBrightness = -1f

    private suspend fun showStatus(): ShowStatus {
        val s = settingsRepo.settings.first()
        val now = System.currentTimeMillis()
        val g = glucose.state.value
        val r = g.latest?.takeUnless { g.isStale(now) }
        val until = mutedUntil.value
        val paused = settingsRepo.alarmsPausedUntil.first()
        val alarms = when {
            !s.alarmEnabled -> "Alarms off"
            until > now -> "Alarms paused · urgent low still sounds"
            paused > now -> "Paused until ${mutedUntilText(paused)} · urgent low still sounds"
            phoneAway.value -> "Phone away · urgent low still sounds"
            else -> s.alarmsQuietUntil(java.time.LocalDateTime.now())?.let { "Quiet until $it · urgent low still sounds" } ?: "Alarms on"
        }
        return ShowStatus(
            glucose = r?.let { formatGlucose(it.mgdl, s.units) } ?: "",
            unit = unitLabel(s.units),
            trend = r?.let { trendArrow(it.trend) } ?: "",
            level = when {
                r == null -> "stale"
                r.mgdl < s.urgentLowMgDl -> "urgent"
                r.mgdl < s.lowMgDl -> "low"
                r.mgdl > s.highMgDl -> "high"
                else -> "ok"
            },
            muted = until > now,
            mute = if (until <= now) "" else mutedUntilText(until)?.let { "Muted until $it" } ?: "Muted",
            alarms = alarms,
            brightness = if (screenBrightness < 0) -1 else (screenBrightness * 100).roundToInt(),
            lux = roomLux.value,
        )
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
        val settingsAndPause = combine(settingsRepo.settings, settingsRepo.alarmsPausedUntil, ::Pair)
        // The mute button pauses alarms the same way an absent phone does.
        val held = combine(phoneAway, muteButton) { away, muted -> away || muted }
        combine(glucose.state, settingsAndPause, GlucosePollService.health, held, ticks) { state, (settings, pausedUntil), poll, away, _ ->
            val now = System.currentTimeMillis()
            val quietHours = !settings.inAlarmHours(java.time.LocalDateTime.now())
            AlarmInputs(state, settings, poll.startRefused, alarmsActive(settings.alarmEnabled, away || quietHours, pausedUntil, now))
        }
            .onEach { (state, settings, startRefused, active) ->
                GlucosePollService.setPollIntervalMs(settings.pollIntervalSeconds * 1000L)
                glucose.historyRetentionDays = settings.historyRetentionDays
                applyAlarms(state, settings, startRefused, active)
            }
            .launchIn(scope)
    }

    private data class AlarmInputs(val state: GlucoseState, val settings: Settings, val startRefused: Boolean, val active: Boolean)

    /** True while the paired phone has been out of Bluetooth range for [PHONE_AWAY_AFTER_MILLIS]. */
    val phoneAway = MutableStateFlow(false)

    /** Wall-clock time the phone was last in range (or monitoring start); shown in Settings. */
    val phoneLastSeen = MutableStateFlow(System.currentTimeMillis())

    /** Mute mode: alarms pause (urgent low still sounds), the screen dims and a badge shows. */
    /** "12° Cloudy" from the Home Assistant weather entity for the clock; null when off or unavailable. */
    val weather = MutableStateFlow<String?>(null)

    private fun watchWeather() {
        scope.launch {
            settingsRepo.settings.map { it.haWeatherEntity.trim() to it.haBaseUrl }.distinctUntilChanged().collectLatest { (entity, _) ->
                weather.value = null
                if (entity.isEmpty()) return@collectLatest
                while (true) {
                    val (base, token) = haConfig() ?: return@collectLatest
                    ha.weather(base, token, entity).onSuccess { weather.value = it }.onFailure { weather.value = null }
                    delay(15 * 60_000L)
                }
            }
        }
    }

    /** Room light in lux from the ambient light sensor; null until the first reading. */
    val roomLux: StateFlow<Float?> by lazy { roomLux(this).stateIn(scope, SharingStarted.Eagerly, null) }

    val mutedUntil: StateFlow<Long> by lazy { settingsRepo.mutedUntil.stateIn(scope, SharingStarted.Eagerly, 0L) }
    val muteButton: StateFlow<Boolean> by lazy { mutedUntil.map { it > 0L }.stateIn(scope, SharingStarted.Eagerly, false) }

    /** Turns mute mode on for the chosen length, or off. */
    suspend fun toggleMute() = setMute(settingsRepo.mutedUntil.first() <= System.currentTimeMillis())

    suspend fun setMute(on: Boolean) {
        val hours = settingsRepo.settings.first().muteHours
        settingsRepo.setMutedUntil(if (!on) 0L else if (hours == 0) Long.MAX_VALUE else System.currentTimeMillis() + hours * 3_600_000L)
    }

    /**
     * Under LineageOS the Show's top (mic/camera) button is a power key: it turns the screen off. The clock keeps the
     * screen on, so the screen going off while the clock is showing means that button. Each press toggles mute mode
     * and wakes the screen straight back. An alarm screen in front is left alone.
     */
    private fun watchMuteButton() {
        registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (!MainActivity.showingRecently()) return
                scope.launch { toggleMute() }
                @Suppress("DEPRECATION") // still the only way for an app to turn the screen back on from the background
                val flags = PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE
                getSystemService(PowerManager::class.java).newWakeLock(flags, "homedeck:mute-button").acquire(1_000L)
            }
        }, IntentFilter(Intent.ACTION_SCREEN_OFF))
        // A timed mute ends by itself.
        scope.launch {
            while (true) {
                val until = settingsRepo.mutedUntil.first()
                if (until in 1..System.currentTimeMillis()) settingsRepo.setMutedUntil(0L)
                delay(30_000L)
            }
        }
    }

    private fun watchPhonePresence() {
        scope.launch {
            var lastPhone = ""
            var lastCheck = 0L
            while (true) {
                val settings = settingsRepo.settings.first()
                val phone = settings.alarmPhoneBluetooth.trim()
                val now = System.currentTimeMillis()
                if (phone != lastPhone) { phoneLastSeen.value = now; lastPhone = phone; lastCheck = 0L }
                // Wake every minute so setting changes apply quickly, but only page the phone on its interval.
                if (phone.isNotEmpty() && now - lastCheck >= settings.alarmPhoneCheckMinutes * 60_000L - 5_000L) {
                    lastCheck = now
                    if (phoneInRange(this@HomeDeckApp, phone)) phoneLastSeen.value = now
                }
                phoneAway.value = phoneAway(phone.isNotEmpty(), phoneLastSeen.value, now)
                delay(60_000L)
            }
        }
    }

    private suspend fun applyAlarms(state: GlucoseState, settings: Settings, startRefused: Boolean, active: Boolean) {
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
            // Off, paused or phone away: only urgent low (which ignores this flag) can sound.
            enabled = active,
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
