package com.homedeck

import kotlinx.coroutines.withTimeoutOrNull
import androidx.core.content.edit
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.ConnectivityManager
import android.os.PowerManager
import android.os.SystemClock
import com.homedeck.alarm.AlarmController
import com.homedeck.alarm.AlarmFeed
import com.homedeck.alarm.PHONE_AWAY_AFTER_CHECKS
import com.homedeck.alarm.bluetoothReady
import com.homedeck.alarm.phoneAway
import com.homedeck.alarm.phoneInRange
import com.homedeck.home.HomeAssistantClient
import com.homedeck.home.HomeAssistantException
import com.homedeck.device.roomLux
import com.homedeck.diagnostics.MonitoringAudit
import com.homedeck.glucose.GlucosePollService
import com.homedeck.glucose.GlucoseRepository
import com.homedeck.glucose.GlucoseState
import com.homedeck.glucose.LibreLinkUpClient
import com.homedeck.glucose.LibreLinkUpCredentials
import com.homedeck.media.syncCompanionSettings
import com.homedeck.settings.Settings
import com.homedeck.settings.SettingsRepository
import com.homedeck.settings.exportJson
import com.homedeck.settings.importJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.LocalDateTime

/** Application-level wiring. Plain lazy singletons, no DI container. */
open class HomeDeckApp : Application() {
    // The instrumented test application supplies its own loopback client.
    internal open fun createLibreLinkUpClient(): LibreLinkUpClient = LibreLinkUpClient()

    val settingsRepo by lazy { SettingsRepository(this) }
    val glucose: GlucoseRepository by lazy { GlucosePollService.repository(this) }
    val ha by lazy { HomeAssistantClient() }
    internal val updater by lazy { com.homedeck.update.Updater(this) }

    /** Lives as long as the app: saves started from a screen finish even when that screen closes straight after. */
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val home by lazy { com.homedeck.home.HomeState(ha, ::haConfig, CoroutineScope(scope.coroutineContext + Dispatchers.Main.immediate), java.io.File(cacheDir, "home-tiles.json")) }
    val processStartMillis = System.currentTimeMillis()
    private val monitoringAudit by lazy { MonitoringAudit(this) }
    private val alarmFeed = AlarmFeed()

    override fun onCreate() {
        super.onCreate()
        AlarmController.init(this)
        GlucosePollService.credentialsProvider = {
            settingsRepo.lluCredentials()?.let { (email, password) -> LibreLinkUpCredentials(email, password) }
        }
        GlucosePollService.preferredPatientIdProvider = {
            settingsRepo.settings.first().lluPatientId.ifBlank { null }
        }
        GlucosePollService.enabledProvider = { settingsRepo.settings.first().glucoseEnabled }
        settingsRepo.settings.map { it.glucoseEnabled }.distinctUntilChanged()
            .onEach { on ->
                if (!on) {
                    GlucosePollService.stop(this)
                    glucose.forgetSession() // nothing left to show or alarm on
                } else if (settingsRepo.settings.first().lluEmailPresent) {
                    GlucosePollService.start(this)
                }
            }
            .launchIn(scope)
        // Another person, chosen here or on the PC, needs a fresh session to resolve the new connection.
        settingsRepo.settings.map { it.lluPatientId }.distinctUntilChanged().drop(1)
            .onEach { restartMonitoring { glucose.forgetSession() } }
            .launchIn(scope)
        watchPhonePresence()
        watchMuteButton()
        watchMutedMedia()
        watchWeather()
        bridgeGlucoseToAlarms()
        // Remote support follows its setting; a no-op unless HomeDeck is device owner.
        settingsRepo.settings.map { it.remoteSupport }.distinctUntilChanged()
            .onEach { com.homedeck.admin.RemoteSupport.apply(this, it) }
            .launchIn(scope)
        syncCompanionSettings(scope)
        updater.start(scope)
    }

    /** Screen brightness 0-1 as last set by the home screen, or -1 before it has. */
    @Volatile var screenBrightness = -1f

    /** The update button: installs the update that is waiting, or looks for one. */
    internal fun updateNow() {
        scope.launch { if (updater.state.value.version != null) updater.install() else updater.check() }
    }

    /**
     * Runs [reset] (a new login, another person, cleared history), then fetches at once. The no-data alarm starts
     * counting afresh: nothing is overdue yet, and it would otherwise sound at full volume until the next poll.
     */
    internal suspend fun restartMonitoring(reset: suspend () -> Unit) {
        alarmFeed.restartMonitoring()
        reset()
        GlucosePollService.pollNow()
        // A refused login ended the polling, and the reset cleared its alarm: one more try finds out again.
        val settings = settingsRepo.settings.first()
        if (settings.glucoseEnabled && settings.lluEmailPresent) GlucosePollService.start(this)
    }

    /** Home Assistant (base URL, token) or null when either is not configured. */
    suspend fun haConfig(): Pair<String, String>? {
        val base = settingsRepo.settings.first().haBaseUrl.takeIf { it.isNotBlank() } ?: return null
        val token = settingsRepo.haToken() ?: return null
        return base to token
    }

    private val haSigningIn = MutableStateFlow<String?>(null)

    /** "Signed in" and the like, for Settings here and in the companion. */
    val haSignInStatus: Flow<String> by lazy {
        combine(haSigningIn, settingsRepo.haTokenSaved) { now, saved -> now ?: if (saved) "Signed in" else "Not signed in" }
    }

    /** Finishes sign-in in the app scope so closing Settings does not interrupt the one-time exchange. */
    internal fun signInToHa(code: com.homedeck.media.HaCode) = scope.launch {
        val base = code.baseUrl
        val changed = "The Home Assistant address changed. Sign in again."
        if (base.isBlank() || !com.homedeck.settings.sameServer(base, settingsRepo.settings.first().haBaseUrl)) {
            haSigningIn.value = changed
            return@launch
        }
        haSigningIn.value = "Signing in…"
        // Home Assistant wants a name it hasn't seen.
        val name = "HomeDeck ${java.time.LocalDateTime.now().withNano(0)}"
        val token = ha.enrol(base, code.code, name, code.clientId)
        haSigningIn.value = token.fold(
            onSuccess = { if (settingsRepo.saveEnrolledHaToken(base, it)) null else changed },
            onFailure = { it.message ?: "Sign-in failed" },
        )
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
        combine(glucose.state, settingsAndPause, GlucosePollService.health, held, ticks) { state, (settings, pausedUntil), poll, isHeld, _ ->
            AlarmInputs(state, settings, pausedUntil, poll.startRefused, isHeld)
        }
            .onEach {
                GlucosePollService.setPollIntervalMs(it.settings.pollIntervalSeconds * 1000L)
                glucose.historyRetentionDays = it.settings.historyRetentionDays
                applyAlarms(it)
            }
            .launchIn(scope)
    }

    private data class AlarmInputs(val state: GlucoseState, val settings: Settings, val pausedUntil: Long, val startRefused: Boolean, val held: Boolean)

    /** True while the paired phone has missed its last [PHONE_AWAY_AFTER_CHECKS] checks. */
    val phoneAway = MutableStateFlow(false)

    /** Whether the phone answered the latest check; false until the first one finishes. */
    val phoneAnswered = MutableStateFlow(false)

    /**
     * When the phone was last in range (or monitoring start), in [SystemClock.elapsedRealtime] time. Not wall-clock:
     * the Show boots with a clock weeks behind, and the jump once it syncs would count as weeks away and pause alarms.
     */
    val phoneLastSeen = MutableStateFlow(SystemClock.elapsedRealtime())

    /** "12° Cloudy" from the Home Assistant weather entity for the clock; null when off or unavailable. */
    val weather = MutableStateFlow<String?>(null)

    private fun watchWeather() {
        scope.launch {
            settingsRepo.settings.map { it.haWeatherEntity.trim() to it.haBaseUrl }.distinctUntilChanged().collectLatest { (entity, _) ->
                weather.value = null
                if (entity.isEmpty()) return@collectLatest
                while (true) {
                    // Tried again soon after a failure, and while the token is still to be entered. Not when the token
                    // is refused: Home Assistant can ban an address that keeps trying.
                    val now = haConfig()?.let { (base, token) -> ha.weather(base, token, entity) }
                    weather.value = now?.getOrNull()
                    val refused = (now?.exceptionOrNull() as? HomeAssistantException)?.refused == true
                    delay(if (now?.isSuccess == true || refused) 15 * 60_000L else 60_000L)
                }
            }
        }
    }

    /** Room light in lux from the ambient light sensor; null until the first reading. */
    val roomLux: StateFlow<Float?> by lazy { roomLux(this).stateIn(scope, SharingStarted.Eagerly, null) }

    val mutedUntil: StateFlow<Long> by lazy { settingsRepo.mutedUntil.stateIn(scope, SharingStarted.Eagerly, 0L) }
    /** Mute mode: alarms pause (urgent low still sounds), the screen dims and a badge shows. */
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
                // During setup the screen times out and the top button is how people turn it off; neither is a mute.
                scope.launch { if (settingsRepo.settings.first().onboardingComplete) toggleMute() }
                @Suppress("DEPRECATION") // still the only way for an app to turn the screen back on from the background
                val flags = PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE
                getSystemService(PowerManager::class.java).newWakeLock(flags, "homedeck:mute-button").acquire(1_000L)
            }
        }, IntentFilter(Intent.ACTION_SCREEN_OFF))
        // A timed mute ends by itself.
        scope.launch {
            while (true) {
                val until = settingsRepo.mutedUntil.first()
                val expired = until in 1..System.currentTimeMillis()
                if (expired || until != 0L && !settingsRepo.settings.first().onboardingComplete) settingsRepo.setMutedUntil(0L)
                delay(30_000L)
            }
        }
    }

    private fun watchMutedMedia() {
        val audio = getSystemService(AudioManager::class.java)
        scope.launch {
            val audioPrefs = getSharedPreferences("mute_button_audio", Context.MODE_PRIVATE)
            combine(settingsRepo.settings, muteButton) { settings, muted ->
                settings.onboardingComplete && settings.muteScreenControl && muted
            }.distinctUntilChanged().collect { mute ->
                if (mute && !audio.isStreamMute(AudioManager.STREAM_MUSIC)) {
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
                    audioPrefs.edit { putBoolean("owns_media_mute", audio.isStreamMute(AudioManager.STREAM_MUSIC)) }
                } else if (!mute && audioPrefs.getBoolean("owns_media_mute", false)) {
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
                    audioPrefs.edit { remove("owns_media_mute") }
                }
            }
        }
    }

    /** Replaced in tests. */
    internal var phoneCheck: suspend (String) -> Boolean = { phoneInRange(this, it) }

    /**
     * Address of the phone that is away, kept over a restart: an update or power cut must not sound an alarm that
     * was paused. SharedPreferences, because it has to be known before the first alarm evaluation.
     */
    private val presence by lazy { getSharedPreferences("phone_presence", Context.MODE_PRIVATE) }

    private fun setPhoneAway(phone: String, away: Boolean) {
        phoneAway.value = away
        if (away != (presence.getString("away", null) == phone)) presence.edit { if (away) putString("away", phone) else remove("away") }
    }

    private fun watchPhonePresence() {
        phoneAway.value = presence.contains("away")
        scope.launch {
            // Restarts at once when another phone is chosen, so the new phone starts afresh.
            settingsRepo.settings.map { if (it.glucoseEnabled) it.alarmPhoneBluetooth.trim() else "" }.distinctUntilChanged().collectLatest { phone ->
                val wasAway = phone.isNotEmpty() && presence.getString("away", null) == phone
                phoneLastSeen.value = SystemClock.elapsedRealtime()
                var missed = if (wasAway) PHONE_AWAY_AFTER_CHECKS else 0
                if (!wasAway) presence.edit { remove("away") }
                phoneAway.value = wasAway
                phoneAnswered.value = false
                if (phone.isEmpty()) return@collectLatest
                // A phone that can't be checked counts as here, so give Bluetooth a minute to start before asking.
                if (wasAway) withTimeoutOrNull(60_000L) { while (!bluetoothReady(this@HomeDeckApp)) delay(1_000L) }
                var lastCheck: Long? = null
                while (true) {
                    // Wake often so a new interval applies quickly, but only page the phone on its interval.
                    val interval = settingsRepo.settings.first().alarmPhoneCheckSeconds * 1_000L
                    val now = SystemClock.elapsedRealtime()
                    if (lastCheck == null || now - lastCheck >= interval) {
                        lastCheck = now
                        phoneAnswered.value = phoneCheck(phone)
                        if (phoneAnswered.value) phoneLastSeen.value = SystemClock.elapsedRealtime()
                        missed = if (phoneAnswered.value) 0 else missed + 1
                        setPhoneAway(phone, phoneAway(missed))
                    }
                    delay(10_000L)
                }
            }
        }
    }

    private fun applyAlarms(inputs: AlarmInputs) {
        val now = System.currentTimeMillis()
        val settings = inputs.settings
        val decision = alarmFeed.decide(
            state = inputs.state,
            settings = settings,
            held = inputs.held,
            pausedUntil = inputs.pausedUntil,
            startRefused = inputs.startRefused,
            online = getSystemService(ConnectivityManager::class.java).activeNetwork != null,
            now = now,
            elapsed = SystemClock.elapsedRealtime(),
            at = LocalDateTime.now(),
        )
        if (!inputs.state.demo) monitoringAudit.record(decision.issue, decision.configured, decision.receiving, now)
        val update = decision.update ?: return
        AlarmController.update(
            update.reading,
            update.settings,
            volumePercent = settings.alarmVolumePercent,
            nowMillis = now,
            display = update.display,
            resetEpisode = update.newEpisode,
            sounds = settings.alarmSounds,
            startFull = settings.alarmStartFull,
        )
    }
}
