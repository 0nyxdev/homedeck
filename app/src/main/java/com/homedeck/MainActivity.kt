package com.homedeck

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import java.text.DateFormat
import java.util.Date
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.unit.sp
import com.homedeck.device.nextDark
import com.homedeck.device.roomScale
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.runtime.rememberUpdatedState
import android.view.KeyEvent
import androidx.compose.runtime.DisposableEffect
import com.homedeck.media.PcMediaAction
import androidx.compose.runtime.IntState
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.pager.PagerState
import com.homedeck.ui.quick.QuickPanel
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.widget.Toast
import com.homedeck.alarm.AlarmController
import com.homedeck.alarm.AlarmType
import com.homedeck.diagnostics.DiagnosticsScreen
import com.homedeck.settings.ConfigIOSection
import com.homedeck.glucose.GlucosePollService
import com.homedeck.glucose.GlucoseState
import com.homedeck.media.ClockPcMedia
import com.homedeck.media.PcPage
import com.homedeck.media.PcSettings
import com.homedeck.media.rememberPcMedia
import com.homedeck.settings.OnboardingScreen
import com.homedeck.settings.Panel
import com.homedeck.settings.Settings
import com.homedeck.settings.alarmHoursText
import com.homedeck.settings.alarmsQuietUntil
import com.homedeck.settings.SettingsScreen
import com.homedeck.settings.ThemeMode
import com.homedeck.ui.DayPalette
import com.homedeck.ui.LocalPalette
import com.homedeck.ui.NightPalette
import com.homedeck.ui.Palette
import com.homedeck.ui.clock.ClockPanel
import com.homedeck.ui.glucose.GlucosePanel
import com.homedeck.ui.rememberAnimatedPalette
import com.homedeck.ui.resolveNight
import com.homedeck.ui.isNightAt
import com.homedeck.ui.localHour
import com.homedeck.ui.rememberNowMillis
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.max

private const val PAGE_PC = 0
private const val PAGE_CLOCK = 1
private const val PAGE_GLUCOSE = 2
private const val PAGE_QUICK = 3
private const val PAGE_COUNT = 4
private const val MINUTE_MS = 60_000L

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // A press of the top (power) button must never leave the clock stuck behind the lock screen.
        setShowWhenLocked(true)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideBars()
        setContent {
            HomeRoot()
        }
    }

    // Bars return after a system swipe, a dialog or an app switch; hide them again whenever focus comes back.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }

    // Hiding from onCreate can be dropped before the decor view is attached; repeat once it is.
    override fun onResume() {
        super.onResume()
        showingUntil = Long.MAX_VALUE
        window.decorView.post { hideBars() }
    }

    // Android pauses the clock as the screen goes off, just before the screen-off broadcast: allow a moment.
    override fun onPause() {
        super.onPause()
        showingUntil = android.os.SystemClock.elapsedRealtime() + 2_000L
    }

    // Both the press and its release are taken, so the Show's own volume panel never appears.
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = pcKey(keyCode, true) || super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean = pcKey(keyCode, false) || super.onKeyUp(keyCode, event)

    private fun pcKey(keyCode: Int, press: Boolean): Boolean {
        val up = when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> true
            KeyEvent.KEYCODE_VOLUME_DOWN -> false
            else -> return false
        }
        return pcVolume?.invoke(up, press) == true
    }

    // singleTask: a Home press while running arrives here and resets to the clock page.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        homeEvents.tryEmit(Unit)
    }

    /** Android 11 drops the hidden-bars request whenever window attributes change, so callers re-hide after. */
    internal fun hideBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    companion object {
        val homeEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

        @Volatile private var showingUntil = 0L

        /** Set while PC music can take the volume buttons: (up, pressed) -> whether the PC took the key. */
        var pcVolume: ((up: Boolean, press: Boolean) -> Boolean)? = null

        /** Whether the clock is in front, or was until a moment ago. */
        fun showingRecently() = android.os.SystemClock.elapsedRealtime() <= showingUntil
    }
}

@Composable
private fun HomeRoot() {
    val app = LocalContext.current.applicationContext as HomeDeckApp
    // Null until the first load, so the onboarding screen never flashes before saved settings arrive.
    val settings by app.settingsRepo.settings.collectAsState(initial = null)
    settings?.let { HomeContent(app, it) }
}

@Composable
private fun HomeContent(app: HomeDeckApp, settings: Settings) {
    val context = LocalContext.current
    val glucose by app.glucose.state.collectAsState()
    // The hour, not the minute, so this whole tree recomposes once an hour rather than every minute.
    val now = rememberNowMillis()
    val hour by remember { derivedStateOf { localHour(now.value) } }

    // Any touch counts as activity: it restarts the inactivity dim timer and the idle return on the pager.
    // Only read in snapshot flows: reading it in composition would recompose every page on each touch.
    val touches = remember { mutableIntStateOf(0) }
    var dimmed by remember { mutableStateOf(false) }
    val scheduledStandby = settings.onboardingComplete && settings.blankDuringQuietHours &&
        isNightAt(hour, settings.nightDimStartHour, settings.nightDimEndHour)
    val standbyMinutes = when {
        !settings.onboardingComplete -> 0
        scheduledStandby -> max(settings.screenTimeoutMinutes, 1)
        else -> settings.screenTimeoutMinutes
    }
    var blanked by remember { mutableStateOf(scheduledStandby) }
    LaunchedEffect(scheduledStandby) {
        blanked = scheduledStandby
    }
    // No timeout: leave blanked alone, so the touch that pressed "Screen off" doesn't undo it; tapping the black screen wakes.
    LaunchedEffect(standbyMinutes, scheduledStandby) {
        snapshotFlow { touches.intValue }.collectLatest {
            if (standbyMinutes > 0) {
                delay(standbyMinutes * MINUTE_MS)
                blanked = true
            }
        }
    }
    LaunchedEffect(settings.inactivityDimMinutes) {
        snapshotFlow { touches.intValue }.collectLatest {
            dimmed = false
            if (settings.inactivityDimMinutes > 0) {
                delay(settings.inactivityDimMinutes * MINUTE_MS)
                dimmed = true
            }
        }
    }

    // Room light: scales brightness, and a dark room can turn the screen off after two minutes untouched.
    // Read only inside derived state and snapshot flows, so a lux change redraws nothing unless brightness or darkness changes.
    val lux = app.roomLux.collectAsState()
    var roomDark by remember { mutableStateOf(false) }
    LaunchedEffect(settings.darkLux) {
        snapshotFlow { lux.value }.collect { l -> if (l != null) roomDark = nextDark(roomDark, l, settings.darkLux) }
    }
    val dark = settings.onboardingComplete && settings.darkScreenOff && roomDark
    var darkBlanked by remember { mutableStateOf(false) }
    LaunchedEffect(dark) {
        darkBlanked = false
        if (dark) {
            snapshotFlow { touches.intValue }.collectLatest {
                darkBlanked = false
                delay(DARK_SCREEN_OFF_MS)
                darkBlanked = true
            }
        }
    }
    val off = blanked || darkBlanked
    val muted by app.muteButton.collectAsState()
    val scale by remember(settings.ambientDim, settings.fullLux) {
        derivedStateOf { lux.value?.takeIf { settings.ambientDim }?.let { roomScale(it, settings.fullLux) } ?: 1f }
    }

    val night = resolveNight(settings.themeMode, hour, settings.nightDimStartHour, settings.nightDimEndHour)
    val palette: Palette = rememberAnimatedPalette(
        when {
            !night -> DayPalette
            settings.nightStyle == com.homedeck.settings.NightStyle.RED -> NightPalette
            else -> com.homedeck.ui.DimNightPalette
        },
        if (settings.animationsEnabled) 1500 else 0,
    )
    LaunchedEffect(off, night, dimmed, muted, scale, settings.nightBrightness, settings.dayBrightnessPercent) {
        val window = (context as ComponentActivity).window
        val low = max(settings.nightBrightness, 1) / 100f
        val chosen = when {
            night -> settings.nightBrightness / 100f * scale
            dimmed -> low
            else -> settings.dayBrightnessPercent / 100f * scale
        }
        val level = when {
            off -> 0f
            muted -> minOf(chosen, MUTED_BRIGHTNESS)
            else -> chosen
        }.coerceAtLeast(if (off) 0f else 0.01f)
        window.attributes = window.attributes.apply { screenBrightness = level }
        app.screenBrightness = level
        (context as? MainActivity)?.hideBars()
    }

    MaterialTheme(
        typography = com.homedeck.ui.InterTypography,
        colorScheme = darkColorScheme(
            background = palette.background,
            surface = palette.background,
            onBackground = palette.text,
            onSurface = palette.text,
            primary = palette.text,
            onPrimary = palette.background,
        ),
    ) {
        CompositionLocalProvider(LocalPalette provides palette) {
            Surface(
                modifier = Modifier.fillMaxSize().pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            // Initial pass: observe presses without consuming them.
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.any { it.changedToDown() }) touches.intValue++
                        }
                    }
                },
                color = palette.background,
            ) {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().then(if (blanked) Modifier.clearAndSetSemantics {} else Modifier)) {
                        if (settings.onboardingComplete) {
                            HomePager(app, settings, glucose, touches, onScreenOff = { blanked = true })
                        } else {
                            Onboarding(app, settings)
                        }
                    }
                    val onAir by app.pcOnAir.collectAsState()
                    if (onAir && !off) OnAirBadge(Modifier.align(Alignment.TopCenter).padding(top = 10.dp))
                    if (muted && !off) {
                        val scope = rememberCoroutineScope()
                        val until by app.mutedUntil.collectAsState()
                        // A red frame round the whole screen, readable from across the room, and a quiet label in the corner.
                        Box(Modifier.fillMaxSize().border(3.dp, palette.alarm.copy(alpha = 0.8f)))
                        MutedLabel(Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 8.dp), mutedUntilText(until)) {
                            scope.launch { app.setMute(false) }
                        }
                    }
                    if (off) {
                        Box(
                            Modifier.fillMaxSize()
                                .background(Color.Black)
                                .semantics { contentDescription = "Display in standby" }
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClickLabel = "Wake screen",
                                ) {
                                    blanked = false
                                    darkBlanked = false
                                },
                        )
                    }
                }
            }
        }
    }
}

/** The PC's microphone or camera is in use: a sign for anyone about to walk in. */
@Composable
private fun OnAirBadge(modifier: Modifier) {
    val p = LocalPalette.current
    Row(
        modifier.clip(CircleShape).background(p.alarm).padding(horizontal = 16.dp, vertical = 6.dp)
            .semantics { contentDescription = "On a call: the PC's microphone or camera is in use" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(Color.White))
        Spacer(Modifier.width(8.dp))
        Text("ON AIR", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
    }
}

/** Says why the screen has a red frame: alarms are paused. Tapping it unmutes. */
@Composable
private fun MutedLabel(modifier: Modifier, until: String?, onUnmute: () -> Unit) {
    val p = LocalPalette.current
    Column(
        modifier.clip(RoundedCornerShape(8.dp))
            .clickable(onClickLabel = "Unmute", onClick = onUnmute)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Text(if (until != null) "Muted until $until" else "Muted", color = p.alarm, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text("Alarms paused · urgent low still sounds", color = p.muted, fontSize = 12.sp)
    }
}

private fun localTime(millis: Long): java.time.LocalDateTime =
    java.time.Instant.ofEpochMilli(millis).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime()

/** "07:00" for a timed mute, null for one that lasts until the button is pressed again. */
internal fun mutedUntilText(until: Long): String? =
    if (until <= 0L || until == Long.MAX_VALUE) null else DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(until))

private const val DARK_SCREEN_OFF_MS = 2 * 60_000L

/** Mute mode dims the screen to at most this. */
private const val MUTED_BRIGHTNESS = 0.1f

@Composable
private fun Onboarding(app: HomeDeckApp, settings: Settings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    OnboardingScreen(
        settings = settings,
        onDone = { s -> scope.launch { app.settingsRepo.save(s) } },
        modifier = Modifier.fillMaxSize().padding(16.dp),
        onSaveLluCredentials = { email, password ->
            scope.launch {
                app.settingsRepo.setLluCredentials(email, password)
                app.glucose.forgetSession()
                GlucosePollService.start(context)
            }
        },
        onTestConnection = { report -> scope.launch { report(app.testConnections()) } },
        onTestAlarm = { AlarmController.test(AlarmType.LOW) },
    )
}

@Composable
private fun PageDots(pagerState: PagerState, modifier: Modifier, onTap: (Int) -> Unit) {
    val p = LocalPalette.current
    Row(modifier.padding(bottom = 4.dp)) {
        for (i in 0 until PAGE_COUNT) {
            Box(
                modifier = Modifier
                    .padding(horizontal = 6.dp)
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(if (pagerState.currentPage == i) p.text else p.muted)
                    .clickable { onTap(i) },
            )
        }
    }
}

@Composable
private fun HomePager(app: HomeDeckApp, settings: Settings, glucose: GlucoseState, touches: IntState, onScreenOff: () -> Unit) {
    val p = LocalPalette.current
    // Saved, so rotation or process restore keeps the page; a cold start uses the configured default.
    var lastPage by rememberSaveable { mutableIntStateOf(-1) }
    val pagerState = rememberPagerState(
        initialPage = if (lastPage >= 0) lastPage else pageOf(settings.defaultPanel),
        pageCount = { PAGE_COUNT },
    )
    val scope = rememberCoroutineScope()
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    val pcPairing by app.settingsRepo.pcPairing.collectAsState(initial = null)
    // Page reads stay out of this scope (derived state, snapshot flows, PageDots): recomposing here
    // recomposes every page, which costs a dropped frame mid-swipe on the Show.
    val clockMedia by rememberUpdatedState(settings.clockMediaControls)
    val settingsShown by rememberUpdatedState(settingsOpen)
    val pcShown = { !settingsShown && pagerState.currentPage.let { it == PAGE_PC || (clockMedia && it == PAGE_CLOCK) } }
    val pcMedia = rememberPcMedia(pcPairing, pcShown)
    // While PC music is on screen, the Show's volume buttons change the PC's volume instead of the Show's.
    val volumeKeys by rememberUpdatedState(settings.volumeKeysPc)
    DisposableEffect(pcMedia) {
        MainActivity.pcVolume = pcMedia?.let { state ->
            { up: Boolean, press: Boolean ->
                (volumeKeys && pcShown() && state.playback?.available == true).also { taken ->
                    if (taken && press) scope.launch { state.send(if (up) PcMediaAction.VolumeUp else PcMediaAction.VolumeDown) }
                }
            }
        }
        onDispose { MainActivity.pcVolume = null }
    }

    fun goTo(page: Int) {
        scope.launch { pagerState.animateScrollToPage(page) }
    }

    LaunchedEffect(pagerState) { snapshotFlow { pagerState.currentPage }.collect { lastPage = it } }

    // Alarm overlay, Home presses and rotation all land here; the clock is the resting page.
    LaunchedEffect(Unit) {
        MainActivity.homeEvents.collect {
            settingsOpen = false
            pagerState.animateScrollToPage(PAGE_CLOCK)
        }
    }

    // Idle return to the clock; any touch restarts the countdown. 0 disables it.
    LaunchedEffect(settings.autoReturnMinutes) {
        snapshotFlow { touches.intValue to pagerState.currentPage }.collectLatest { (_, page) ->
            if (settings.autoReturnMinutes > 0 && page != PAGE_CLOCK) {
                delay(settings.autoReturnMinutes * MINUTE_MS)
                pagerState.animateScrollToPage(PAGE_CLOCK)
            }
        }
    }

    // Back closes settings, then returns to the clock page. It never exits the launcher.
    BackHandler {
        when {
            settingsOpen -> settingsOpen = false
            pagerState.currentPage != PAGE_CLOCK -> goTo(PAGE_CLOCK)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Every page stays composed: composing one when a swipe brings it into range costs the Show 40-70 ms,
        // a visible stutter, and there are only four pages.
        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize(), beyondViewportPageCount = PAGE_COUNT - 1) { page ->
            // Own layer per page: a swipe just moves each page's recorded drawing instead of redrawing it.
            Box(modifier = Modifier.fillMaxSize().graphicsLayer().testTag(pageTag(page))) {
                when (page) {
                    PAGE_PC -> PcPage(pcMedia, pcPairing, app.settingsRepo::setPcPairing)
                    PAGE_CLOCK -> ClockPanel(
                        settings = settings,
                        glucose = glucose,
                        onGlucoseTap = { goTo(PAGE_GLUCOSE) },
                        onLongPress = { settingsOpen = true },
                        monitoringIssue = AlarmController.status.collectAsState().value.display.monitoringIssue,
                        weather = app.weather.collectAsState().value,
                        mediaControls = pcMedia?.takeIf { settings.clockMediaControls }?.let { state ->
                            { ClockPcMedia(state, onOpen = { goTo(PAGE_PC) }) }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                    PAGE_GLUCOSE -> GlucosePanel(
                        repo = app.glucose,
                        glucose = glucose,
                        settings = settings,
                        monitoringIssue = AlarmController.status.collectAsState().value.display.monitoringIssue,
                        modifier = Modifier.fillMaxSize(),
                    )
                    else -> QuickPage(app, settings, onScreenOff, onSettings = { settingsOpen = true })
                }
            }
        }

        // Page indicators, tap to navigate.
        if (settings.showPageIndicators) PageDots(pagerState, Modifier.align(Alignment.BottomCenter), ::goTo)

        if (settingsOpen) {
            val context = LocalContext.current
            val deckButtons by app.deckRepo.buttons.collectAsState(emptyList())
            var diagnosticsOpen by rememberSaveable { mutableStateOf(false) }
            Box(modifier = Modifier.fillMaxSize().background(p.background)) {
                if (diagnosticsOpen) {
                    DiagnosticsScreen(
                        glucose = glucose,
                        poll = GlucosePollService.health.collectAsState().value,
                        alarm = AlarmController.status.collectAsState().value,
                        processStartMillis = app.processStartMillis,
                        onBack = { diagnosticsOpen = false },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    SettingsScreen(
                        settings = settings,
                        onSave = { s ->
                            scope.launch {
                                app.settingsRepo.save(s)
                                // A different person needs a fresh session to resolve the new connection.
                                if (s.lluPatientId != settings.lluPatientId) app.glucose.forgetSession()
                            }
                        },
                        onSaveLluCredentials = { email, password ->
                            scope.launch {
                                app.settingsRepo.setLluCredentials(email, password)
                                app.glucose.forgetSession()
                                GlucosePollService.start(context)
                            }
                        },
                        onSaveHaToken = { token -> scope.launch { app.settingsRepo.setHaToken(token) } },
                        onClearCredentials = {
                            scope.launch {
                                app.settingsRepo.clearCredentials()
                                app.glucose.forgetSession()
                                GlucosePollService.stop(context)
                            }
                        },
                        onTestAlarm = { AlarmController.test(AlarmType.LOW) },
                        onTestConnection = { report -> scope.launch { report(app.testConnections()) } },
                        onClearHistory = { scope.launch { app.glucose.deleteAll() } },
                        roomLux = app.roomLux.collectAsState().value,
                        phoneStatus = run {
                            val away by app.phoneAway.collectAsState()
                            val seen by app.phoneLastSeen.collectAsState()
                            val mins = ((System.currentTimeMillis() - seen) / 60_000).coerceAtLeast(0)
                            when {
                                away -> "Away · alarms paused except urgent low"
                                mins == 0L -> "Seen just now"
                                else -> "Seen $mins min ago"
                            }
                        },
                        onBack = { settingsOpen = false },
                        onOpenDiagnostics = { diagnosticsOpen = true },
                        pcSettings = { PcSettings(pcPairing, app.settingsRepo::setPcPairing) },
                        configuration = {
                            ConfigIOSection(
                                settings = settings,
                                deckButtons = deckButtons,
                                onImport = { c ->
                                    scope.launch {
                                        app.settingsRepo.save(c.settings)
                                        app.deckRepo.save(c.deckButtons)
                                    }
                                },
                                onMessage = { msg -> Toast.makeText(context, msg, Toast.LENGTH_LONG).show() },
                            )
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

/** Test tag per pager page; the instrumented pager test finds pages by these. */
internal fun pageTag(page: Int): String = when (page) {
    PAGE_PC -> "panel-pc"
    PAGE_CLOCK -> "panel-clock"
    PAGE_GLUCOSE -> "panel-glucose"
    else -> "panel-quick"
}

private fun pageOf(panel: Panel): Int = when (panel) {
    Panel.CLOCK -> PAGE_CLOCK
    Panel.GLUCOSE -> PAGE_GLUCOSE
}

/** Quick actions: alarm pause, toggles, screen off and brightness. Brightness edits the night or day level, whichever is showing. */
@Composable
private fun QuickPage(app: HomeDeckApp, settings: Settings, onScreenOff: () -> Unit, onSettings: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val now by rememberNowMillis(15_000L)
    val pausedUntil by app.settingsRepo.alarmsPausedUntil.collectAsState(initial = 0L)
    val away by app.phoneAway.collectAsState()
    val mutedUntil by app.mutedUntil.collectAsState()
    val night = resolveNight(settings.themeMode, localHour(now), settings.nightDimStartHour, settings.nightDimEndHour)
    // Settings are read fresh before each save so a toggle never writes back a stale copy.
    fun update(change: (Settings) -> Settings) = scope.launch { app.settingsRepo.save(change(app.settingsRepo.settings.first())) }
    QuickPanel(
        alarmsOn = settings.alarmEnabled,
        pausedUntil = pausedUntil,
        nowMillis = now,
        phoneAway = away,
        muteButton = mutedUntil > 0L,
        mutedUntil = mutedUntilText(mutedUntil),
        alarmHours = settings.alarmHoursText(localTime(now)),
        quietUntil = settings.alarmsQuietUntil(localTime(now)),
        nightOn = settings.themeMode == ThemeMode.NIGHT,
        brightness = if (night) max(settings.nightBrightness, 1) else settings.dayBrightnessPercent,
        onPause = { m -> scope.launch { app.settingsRepo.pauseAlarmsUntil(System.currentTimeMillis() + m * MINUTE_MS) } },
        onResume = { scope.launch { app.settingsRepo.pauseAlarmsUntil(0L) } },
        onAlarmsOn = { on -> update { it.copy(alarmEnabled = on) } },
        onNight = { on -> update { it.copy(themeMode = if (on) ThemeMode.NIGHT else ThemeMode.AUTO) } },
        onScreenOff = onScreenOff,
        onSettings = onSettings,
        onBrightnessPreview = { pct ->
            val window = (context as ComponentActivity).window
            window.attributes = window.attributes.apply { screenBrightness = pct / 100f }
            (context as? MainActivity)?.hideBars()
        },
        onBrightness = { pct -> update { if (night) it.copy(nightBrightness = pct) else it.copy(dayBrightnessPercent = pct) } },
        modifier = Modifier.fillMaxSize(),
    )
}
