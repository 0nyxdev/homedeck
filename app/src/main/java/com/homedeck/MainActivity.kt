package com.homedeck

import android.content.Intent
import android.media.AudioManager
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
import androidx.compose.foundation.pager.HorizontalPager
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
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.homedeck.alarm.AlarmController
import com.homedeck.alarm.AlarmType
import com.homedeck.diagnostics.DiagnosticsScreen
import com.homedeck.settings.ConfigIOSection
import com.homedeck.ui.deck.DeckPanel
import com.homedeck.deck.ActionRunner
import com.homedeck.deck.DeckAction
import com.homedeck.deck.EntityState
import android.net.Uri
import com.homedeck.glucose.GlucosePollService
import com.homedeck.glucose.GlucoseState
import com.homedeck.media.ClockPcMedia
import com.homedeck.media.PcSpotifyScreen
import com.homedeck.media.PcSpotifySettings
import com.homedeck.media.rememberPcMedia
import com.homedeck.settings.OnboardingScreen
import com.homedeck.settings.Panel
import com.homedeck.settings.Settings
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
import kotlin.math.roundToInt

private const val PAGE_CLOCK = 0
private const val PAGE_GLUCOSE = 1
private const val PAGE_QUICK = 2
private const val PAGE_DECK = 3
private const val PAGE_COUNT = 4
private const val MINUTE_MS = 60_000L

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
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
        window.decorView.post { hideBars() }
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
    val nowMs by rememberNowMillis()

    // Any touch counts as activity: it restarts the inactivity dim timer and the idle return on the pager.
    var touches by remember { mutableIntStateOf(0) }
    var dimmed by remember { mutableStateOf(false) }
    val hour = localHour(nowMs)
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
    LaunchedEffect(touches, standbyMinutes, scheduledStandby) {
        if (standbyMinutes > 0) {
            delay(standbyMinutes * MINUTE_MS)
            blanked = true
        }
    }
    LaunchedEffect(touches, settings.inactivityDimMinutes) {
        dimmed = false
        if (settings.inactivityDimMinutes > 0) {
            delay(settings.inactivityDimMinutes * MINUTE_MS)
            dimmed = true
        }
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
    LaunchedEffect(blanked, night, dimmed, settings.nightBrightness, settings.dayBrightnessPercent) {
        val window = (context as ComponentActivity).window
        window.attributes = window.attributes.apply {
            screenBrightness = when {
                blanked -> 0f
                night -> settings.nightBrightness / 100f
                dimmed -> max(settings.nightBrightness, 1) / 100f
                else -> settings.dayBrightnessPercent / 100f
            }
        }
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
                            if (event.changes.any { it.changedToDown() }) touches++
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
                    if (blanked) {
                        Box(
                            Modifier.fillMaxSize()
                                .background(Color.Black)
                                .semantics { contentDescription = "Display in standby" }
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClickLabel = "Wake screen",
                                ) { blanked = false },
                        )
                    }
                }
            }
        }
    }
}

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
private fun HomePager(app: HomeDeckApp, settings: Settings, glucose: GlucoseState, touches: Int, onScreenOff: () -> Unit) {
    val p = LocalPalette.current
    // Saved, so rotation or process restore keeps the page; a cold start uses the configured default.
    var lastPage by rememberSaveable { mutableIntStateOf(-1) }
    val pagerState = rememberPagerState(
        initialPage = if (lastPage >= 0) lastPage else pageOf(settings.defaultPanel),
        pageCount = { PAGE_COUNT },
    )
    val scope = rememberCoroutineScope()
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var spotifyOpen by rememberSaveable { mutableStateOf(false) }
    val pcPairing by app.settingsRepo.pcSpotifyPairing.collectAsState(initial = null)
    val pcMedia = rememberPcMedia(pcPairing, spotifyOpen ||
        (!settingsOpen && pagerState.currentPage == PAGE_CLOCK))

    fun goTo(page: Int) {
        scope.launch { pagerState.animateScrollToPage(page) }
    }

    LaunchedEffect(pagerState.currentPage) { lastPage = pagerState.currentPage }

    // Alarm overlay, Home presses and rotation all land here; the clock is the resting page.
    LaunchedEffect(Unit) {
        MainActivity.homeEvents.collect {
            spotifyOpen = false
            settingsOpen = false
            pagerState.animateScrollToPage(PAGE_CLOCK)
        }
    }

    // Idle return to the clock; any touch restarts the countdown. 0 disables it.
    LaunchedEffect(touches, pagerState.currentPage, settings.autoReturnMinutes) {
        if (settings.autoReturnMinutes > 0 && pagerState.currentPage != PAGE_CLOCK) {
            delay(settings.autoReturnMinutes * MINUTE_MS)
            pagerState.animateScrollToPage(PAGE_CLOCK)
        }
    }

    // Back closes settings, then returns to the clock page. It never exits the launcher.
    BackHandler {
        when {
            spotifyOpen -> spotifyOpen = false
            settingsOpen -> settingsOpen = false
            pagerState.currentPage != PAGE_CLOCK -> goTo(PAGE_CLOCK)
        }
    }

    if (spotifyOpen && pcMedia != null) {
        PcSpotifyScreen(pcMedia, onBack = { spotifyOpen = false })
        return
    }

    Box(modifier = Modifier.fillMaxSize()) {
        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
            Box(modifier = Modifier.fillMaxSize().testTag(pageTag(page))) {
                when (page) {
                    PAGE_CLOCK -> ClockPanel(
                        settings = settings,
                        glucose = glucose,
                        onGlucoseTap = { goTo(PAGE_GLUCOSE) },
                        onLongPress = { settingsOpen = true },
                        monitoringIssue = AlarmController.status.collectAsState().value.display.monitoringIssue,
                        mediaControls = pcMedia?.let { state ->
                            { ClockPcMedia(state, onOpen = { spotifyOpen = true }) }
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
                    PAGE_QUICK -> QuickPage(app, settings, onScreenOff, onSettings = { settingsOpen = true })
                    else -> DeckPage(app, onNavigate = { goTo(it) })
                }
            }
        }

        // Page indicators, tap to navigate.
        if (settings.showPageIndicators) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 4.dp),
            ) {
                for (i in 0 until PAGE_COUNT) {
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 6.dp)
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(if (pagerState.currentPage == i) p.text else p.muted)
                            .clickable { goTo(i) },
                    )
                }
            }
        }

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
                        pcSpotify = { PcSpotifySettings(pcPairing, app.settingsRepo::setPcSpotifyPairing) },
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
    PAGE_CLOCK -> "panel-clock"
    PAGE_GLUCOSE -> "panel-glucose"
    PAGE_QUICK -> "panel-quick"
    else -> "panel-deck"
}

private fun pageOf(panel: Panel): Int = when (panel) {
    Panel.CLOCK -> PAGE_CLOCK
    Panel.GLUCOSE -> PAGE_GLUCOSE
    Panel.DECK -> PAGE_DECK
}

/** Quick actions: alarm pause, toggles, screen off and brightness. Brightness edits the night or day level, whichever is showing. */
@Composable
private fun QuickPage(app: HomeDeckApp, settings: Settings, onScreenOff: () -> Unit, onSettings: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val now by rememberNowMillis(15_000L)
    val pausedUntil by app.settingsRepo.alarmsPausedUntil.collectAsState(initial = 0L)
    val away by app.phoneAway.collectAsState()
    val night = resolveNight(settings.themeMode, localHour(now), settings.nightDimStartHour, settings.nightDimEndHour)
    // Settings are read fresh before each save so a toggle never writes back a stale copy.
    fun update(change: (Settings) -> Settings) = scope.launch { app.settingsRepo.save(change(app.settingsRepo.settings.first())) }
    QuickPanel(
        alarmsOn = settings.alarmEnabled,
        pausedUntil = pausedUntil,
        nowMillis = now,
        phoneAway = away,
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

/** Deck page: HA states refreshed every 15 s; presses and edits go through [app]. */
@Composable
private fun DeckPage(app: HomeDeckApp, onNavigate: (Int) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val buttons by app.deckRepo.buttons.collectAsState(emptyList())
    val states = remember { mutableStateMapOf<String, Boolean>() }
    var unavailable by remember { mutableStateOf(emptySet<String>()) }

    LaunchedEffect(buttons) {
        while (true) {
            app.haConfig()?.let { (base, token) ->
                val down = mutableSetOf<String>()
                buttons.map { it.entityId }.filter { it.isNotBlank() }.distinct().forEach { entity ->
                    app.ha.entityState(base, token, entity).onSuccess { st ->
                        when (st) {
                            EntityState.On -> states[entity] = true
                            EntityState.Off -> states[entity] = false
                            EntityState.Unavailable -> { states.remove(entity); down += entity }
                            EntityState.Unknown -> states.remove(entity)
                        }
                    }
                }
                unavailable = down
            }
            delay(15_000L)
        }
    }

    val runner = remember {
        ActionRunner(
            haConfig = { app.haConfig() },
            ha = app.ha,
            local = { action ->
                when (action) {
                    is DeckAction.OpenPage -> runCatching { onNavigate(action.page) }
                    is DeckAction.OpenPanel -> Panel.entries.firstOrNull { it.name.equals(action.panel, true) }
                        ?.let { runCatching { onNavigate(pageOf(it)) } }
                        ?: Result.failure(IllegalArgumentException("Unknown panel ${action.panel}"))
                    is DeckAction.OpenUrl -> runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(action.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                    is DeckAction.LaunchApp -> runCatching {
                        val intent = context.packageManager.getLaunchIntentForPackage(action.packageName)
                            ?: throw IllegalArgumentException("${action.packageName} is not installed")
                        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                    is DeckAction.Brightness -> runCatching {
                        val window = (context as ComponentActivity).window
                        window.attributes = window.attributes.apply { screenBrightness = action.percent.coerceIn(0, 100) / 100f }
                        (context as? MainActivity)?.hideBars()
                    }
                    is DeckAction.MediaVolume -> runCatching {
                        val audio = context.getSystemService(AudioManager::class.java)
                        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                        audio.setStreamVolume(AudioManager.STREAM_MUSIC, (action.percent.coerceIn(0, 100) * max / 100f).roundToInt(), 0)
                    }
                    is DeckAction.NightMode -> runCatching {
                        // Saved settings are read fresh: the runner outlives recompositions.
                        val current = app.settingsRepo.settings.first()
                        app.settingsRepo.save(current.copy(themeMode = if (action.enabled) ThemeMode.NIGHT else ThemeMode.AUTO))
                    }
                    else -> Result.failure(UnsupportedOperationException("Not available on this screen"))
                }
            },
        )
    }

    DeckPanel(
        buttons = buttons,
        states = states,
        unavailable = unavailable,
        onPress = { button -> runner.run(button) },
        onButtonsChange = { updated -> scope.launch { app.deckRepo.save(updated) } },
    )
}
