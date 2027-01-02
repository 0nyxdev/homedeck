package com.homedeck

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
import android.util.Log
import com.homedeck.agenda.CalendarEvent
import com.homedeck.agenda.calendarLinks
import com.homedeck.agenda.fetchCalendar
import com.homedeck.ui.clock.ClockWallpaper
import com.homedeck.alarm.AlarmController
import com.homedeck.alarm.AlarmFeed
import com.homedeck.alarm.PhoneWatch
import com.homedeck.home.HomeAssistantClient
import com.homedeck.home.HomeAssistantException
import com.homedeck.device.cameraCovered
import com.homedeck.admin.DisplayOffService
import com.homedeck.admin.turnDisplayOff
import com.homedeck.admin.turnDisplayOn
import com.homedeck.device.nextDark
import com.homedeck.device.roomLux
import com.homedeck.diagnostics.MonitoringAudit
import com.homedeck.glucose.GlucosePollService
import com.homedeck.glucose.GlucoseRepository
import com.homedeck.glucose.GlucoseState
import com.homedeck.glucose.LibreLinkUpClient
import com.homedeck.glucose.LibreLinkUpCredentials
import com.homedeck.settings.Settings
import com.homedeck.settings.inQuietHours
import com.homedeck.settings.screenOffHours
import com.homedeck.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDateTime

/** Application-level wiring. Plain lazy singletons, no DI container. */
open class HomeDeckApp : Application() {
    // The instrumented test application supplies its own loopback client.
    internal open fun createLibreLinkUpClient(): LibreLinkUpClient = LibreLinkUpClient()

    val settingsRepo by lazy { SettingsRepository(this) }
    val glucose: GlucoseRepository by lazy { GlucosePollService.repository(this) }
    val ha by lazy { HomeAssistantClient() }
    val phone by lazy { PhoneWatch(this, settingsRepo.settings) }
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
        GlucosePollService.createClient = ::createLibreLinkUpClient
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
        phone.start(scope)
        watchMuteButton()
        scope.launch { // updated in the night, with the display off
            if (!getSystemService(PowerManager::class.java).isInteractive && settingsRepo.settings.first().screenOffHours(LocalDateTime.now())) sleepForOffHours()
        }
        watchMutedMedia()
        watchWeather()
        watchCalendars()
        bridgeGlucoseToAlarms()
        // Remote support follows its setting; a no-op unless HomeDeck is device owner.
        settingsRepo.settings.map { it.remoteSupport }.distinctUntilChanged()
            .onEach { com.homedeck.admin.RemoteSupport.apply(this, it) }
            .launchIn(scope)
        syncCompanionSettings(scope)
        listenForPhones(scope)
        updater.start(scope)
    }

    /** Whether the camera sees someone, or null while it isn't looking. Kept by the home screen. */
    val someoneHere = MutableStateFlow<Boolean?>(null)

    /** Screen brightness 0-1 as last set by the home screen, or -1 before it has. */
    val screenLevel = MutableStateFlow(-1f)
    val screenBrightness get() = screenLevel.value

    /** The share of the day brightness in use for the room's light, 0-1. Kept by the home screen. */
    val roomScale = MutableStateFlow(1f)

    /** A brightness dragged to while someone is here, in place of full, until they leave. */
    val hereLevel = MutableStateFlow<Float?>(null)

    /** Goes up when the brightness bar is let go, so the screen and the bar settle on the real level even if it didn't change. */
    val brightnessSet = MutableStateFlow(0)

    /** Whether the screen has its night look and brightness now. */
    val night = MutableStateFlow(false)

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
        val held = combine(phone.away, muteButton) { away, muted -> away || muted }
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

    suspend fun inQuietHours() = settingsRepo.settings.first().inQuietHours(LocalDateTime.now())

    val wallpaper by lazy { ClockWallpaper(filesDir) }

    /** The paired PC offers one of its screens, as it last said. */
    val pcScreen = MutableStateFlow(false)
    val pcScreenKeep = MutableStateFlow(false)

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

    /** What is in the calendars for the next two weeks; null without one. */
    internal val agenda = MutableStateFlow<List<CalendarEvent>?>(null)
    /** None of the links gave a calendar yet, and not for want of a network. */
    val calendarWrong = MutableStateFlow(false)

    private fun watchCalendars() {
        scope.launch {
            settingsRepo.settings.map { calendarLinks(it.calendars) }.distinctUntilChanged().collectLatest { links ->
                agenda.value = null
                calendarWrong.value = false
                if (links.isEmpty()) return@collectLatest
                // What each last said stays while it can't be reached.
                val known = mutableMapOf<String, List<CalendarEvent>>()
                while (true) {
                    var wrong = false
                    for (link in links) try {
                        known[link] = fetchCalendar(link)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (link !in known && (e is IllegalArgumentException || e.message?.startsWith("HTTP 4") == true)) wrong = true
                    }
                    calendarWrong.value = wrong
                    if (known.isNotEmpty()) agenda.value = known.values.flatten().distinct().sortedBy { it.start }
                    delay(if (known.size == links.size) 10 * 60_000L else 2 * 60_000L)
                }
            }
        }
    }

    /** Room light in lux from the ambient light sensor; null until the first reading. */
    val roomLux: StateFlow<Float?> by lazy { roomLux(this).stateIn(scope, SharingStarted.Eagerly, null) }

    /** The camera cover is closed, and that is set to dim the screen. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val coverDims: StateFlow<Boolean> by lazy {
        settingsRepo.settings.map { it.cameraCoverDims }.distinctUntilChanged()
            .flatMapLatest { if (it) cameraCovered() else flowOf(false) }.stateIn(scope, SharingStarted.Eagerly, false)
    }

    val mutedUntil: StateFlow<Long> by lazy {
        combine(settingsRepo.mutedUntil, settingsRepo.settings) { until, s -> if (s.canMute) until else 0L }.stateIn(scope, SharingStarted.Eagerly, 0L)
    }
    /** Mute mode: alarms pause (urgent low still sounds), the screen dims and a badge shows. */
    val muteButton: StateFlow<Boolean> by lazy { mutedUntil.map { it > 0L }.stateIn(scope, SharingStarted.Eagerly, false) }

    /** Turns mute mode on for the chosen length, or off. */
    suspend fun toggleMute() = setMute(settingsRepo.mutedUntil.first() <= System.currentTimeMillis())

    suspend fun setMute(on: Boolean) {
        val hours = settingsRepo.settings.first().muteHours
        settingsRepo.setMutedUntil(if (!on) 0L else if (hours == 0) Long.MAX_VALUE else System.currentTimeMillis() + hours * 3_600_000L)
    }

    /** HomeDeck turned the display off itself: not a press of the top button. */
    @Volatile private var sleeping = false
    private var sleep: Job? = null

    /**
     * Turns the display off until the off hours end or the room is lit. The top button or an alarm wakes it as well.
     * Watched from here, as the pages stand still while the display is off. Without device owner the black cover has to do.
     */
    fun sleepForOffHours() {
        val power = getSystemService(PowerManager::class.java)
        if (sleep?.isActive == true) return
        sleep = scope.launch {
            val awake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "homedeck:off-hours").apply { acquire(24 * 3_600_000L) }
            try {
                sleeping = true
                // Already off after an update in the night: then there is only the waking to do.
                if (power.isInteractive && !turnDisplayOff(this@HomeDeckApp)) {
                    sleeping = false
                    return@launch delay(10 * 60_000L) // the cover stays; no use asking every two seconds
                }
                DisplayOffService.start(this@HomeDeckApp)
                var dark = true
                do {
                    delay(1_000)
                    val s = settingsRepo.settings.first()
                    roomLux.value?.let { dark = nextDark(dark, it, s.darkLux) }
                    if (!s.screenOffHours(LocalDateTime.now()) || (s.litRoomOverridesNight && !dark)) turnDisplayOn(this@HomeDeckApp)
                } while (!power.isInteractive)
                sleeping = false
                delay(3_000) // long enough for the pages to hear of it before they may ask again
            } finally {
                sleeping = false
                DisplayOffService.stop(this@HomeDeckApp)
                awake.release()
            }
        }
    }

    /** The Show has woken up. */
    val screenOn = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Turned off from a phone, like the quick controls do. */
    val screenOff = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** The page on screen, and the ones a paired phone moves to. */
    /** The page standing still and in full view, and the window it is in; null while there is none. */
    internal val pageStill = MutableStateFlow<com.homedeck.settings.Page?>(null)
    @Volatile internal var window: android.view.Window? = null
    internal val pageShown = MutableStateFlow<com.homedeck.settings.Page?>(null)
    internal val pageMoves = MutableSharedFlow<PageMove>(extraBufferCapacity = 1, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
    internal val phoneDoor by lazy { phoneDoor() }

    /**
     * Under LineageOS the Show's top (mic/camera) button is a power key: it turns the screen off. The clock keeps the
     * screen on, so the screen going off while the clock is showing means that button. See [topButton] for what a press
     * does; unless it is to sleep, the screen is woken straight back. An alarm screen in front is left alone.
     */
    private fun watchMuteButton() {
        registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (sleeping || !MainActivity.showingRecently()) return
                val covered = screenBrightness == 0f
                val pending = goAsync() // keeps the Show awake until this is done
                scope.launch {
                    try {
                        val press = topButton(settingsRepo.settings.first(), covered, muteButton.value)
                        Log.i("TopButton", press.name)
                        if (press == TopButton.TOGGLE_MUTE) toggleMute()
                        if (press == TopButton.SLEEP) return@launch
                        turnDisplayOn(this@HomeDeckApp)
                    } finally {
                        pending.finish()
                    }
                }
            }
        }, IntentFilter(Intent.ACTION_SCREEN_OFF))
        // Waking must never lead to HomeDeck's own black cover, which can come up while the Show sleeps.
        registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                screenOn.tryEmit(Unit)
            }
        }, IntentFilter(Intent.ACTION_SCREEN_ON))
        // A timed mute ends by itself.
        scope.launch {
            while (true) {
                val until = settingsRepo.mutedUntil.first()
                val expired = until in 1..System.currentTimeMillis()
                if (expired || until != 0L && !settingsRepo.settings.first().canMute) settingsRepo.setMutedUntil(0L)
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
