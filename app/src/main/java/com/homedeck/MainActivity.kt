package com.homedeck

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.IntState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.homedeck.alarm.AlarmController
import com.homedeck.alarm.AlarmType
import com.homedeck.device.nextDark
import com.homedeck.device.roomScale
import com.homedeck.glucose.GlucosePollService
import com.homedeck.glucose.GlucoseState
import com.homedeck.home.HomePage
import com.homedeck.media.ClockPcMedia
import com.homedeck.media.PcMediaAction
import com.homedeck.media.GamesPage
import com.homedeck.media.WheelPage
import com.homedeck.media.PcPage
import com.homedeck.media.rememberPcMedia
import com.homedeck.settings.NightStyle
import com.homedeck.settings.OnboardingScreen
import com.homedeck.settings.Panel
import com.homedeck.settings.Settings
import com.homedeck.settings.inQuietHours
import com.homedeck.ui.DayPalette
import com.homedeck.ui.InterTypography
import com.homedeck.ui.LocalPalette
import com.homedeck.ui.NightPalette
import com.homedeck.ui.Palette
import com.homedeck.ui.clock.ClockPanel
import com.homedeck.ui.clock.localDateTime
import com.homedeck.ui.glucose.GlucosePanel
import com.homedeck.ui.rememberAnimatedPalette
import com.homedeck.ui.rememberNowMillis
import com.homedeck.ui.resolveNight
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.time.temporal.ChronoUnit
import java.util.Date
import kotlin.math.max

private const val PAGE_PC = 0
private const val PAGE_CLOCK = 1
private const val PAGE_GLUCOSE = 2
private const val PAGE_QUICK = 3
/** Only with the games page turned on. Left of the PC page, so its number is out of order: see [pagesShown]. */
private const val PAGE_GAMES = 4
/** Only with the game wheel turned on. The furthest left. */
private const val PAGE_WHEEL = 5
/** Only with the Home page turned on. Between the clock (or glucose) and the quick page. */
private const val PAGE_HOME = 6

/** Page numbers in the order they are swiped through. */
private fun pagesShown(s: Settings) = listOfNotNull(
    PAGE_WHEEL.takeIf { s.wheelPage }, PAGE_GAMES.takeIf { s.gamesPage }, PAGE_PC.takeIf { s.pcPage }, PAGE_CLOCK.takeIf { s.clockPage },
    PAGE_GLUCOSE.takeIf { s.glucoseEnabled && s.glucosePage }, PAGE_HOME.takeIf { s.homePage }, PAGE_QUICK.takeIf { s.quickPage },
).ifEmpty { listOf(PAGE_QUICK) }

/** Easter egg: seven quick taps on the clock, or the page dots last, first, last, first. */
private const val CLOCK_TAP = -1
private val PONGUS_COMBOS = listOf(List(7) { CLOCK_TAP }, listOf(PAGE_QUICK, PAGE_PC, PAGE_QUICK, PAGE_PC))
internal const val MINUTE_MS = 60_000L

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
        showingUntil = SystemClock.elapsedRealtime() + 2_000L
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
        fun showingRecently() = SystemClock.elapsedRealtime() <= showingUntil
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
    val hour by remember { derivedStateOf { localDateTime(now.value).truncatedTo(ChronoUnit.HOURS) } }
    val quiet = settings.inQuietHours(hour)

    // Any touch counts as activity: it restarts the inactivity dim timer and the idle return on the pager.
    // Only read in snapshot flows: reading it in composition would recompose every page on each touch.
    val touches = remember { mutableIntStateOf(0) }
    var dimmed by remember { mutableStateOf(false) }
    val scheduledStandby = settings.onboardingComplete && settings.blankDuringQuietHours && quiet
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
    LaunchedEffect(dark, settings.darkScreenOffMinutes) {
        darkBlanked = false
        if (dark) {
            snapshotFlow { touches.intValue }.collectLatest {
                darkBlanked = false
                delay(settings.darkScreenOffMinutes * MINUTE_MS)
                darkBlanked = true
            }
        }
    }
    val muted by app.muteButton.collectAsState()
    val off = blanked || darkBlanked || (settings.muteScreenControl && muted)
    val scale by remember(settings.ambientDim, settings.fullLux) {
        derivedStateOf { lux.value?.takeIf { settings.ambientDim }?.let { roomScale(it, settings.fullLux) } ?: 1f }
    }

    // A lamp on in the night hours: day look and brightness until the room goes dark again.
    val litRoom by remember(settings.litRoomOverridesNight) {
        derivedStateOf { settings.litRoomOverridesNight && lux.value != null && !roomDark }
    }
    val night = resolveNight(settings.themeMode, quiet && !litRoom)
    val palette: Palette = rememberAnimatedPalette(
        when {
            night && settings.nightStyle == NightStyle.RED -> NightPalette
            else -> DayPalette
        },
        if (settings.animationsEnabled) 1500 else 0,
    )
    LaunchedEffect(off, night, dimmed, muted, scale, settings.nightBrightness, settings.dayBrightnessPercent, settings.mutedBrightnessPercent) {
        val window = (context as ComponentActivity).window
        val low = max(settings.nightBrightness, 1) / 100f
        val chosen = when {
            night -> settings.nightBrightness / 100f * scale
            dimmed -> low
            else -> settings.dayBrightnessPercent / 100f * scale
        }
        val level = when {
            off -> 0f
            muted -> minOf(chosen, settings.mutedBrightnessPercent / 100f)
            else -> chosen
        }.coerceAtLeast(if (off) 0f else 0.01f)
        window.attributes = window.attributes.apply { screenBrightness = level }
        app.screenBrightness = level
        (context as? MainActivity)?.hideBars()
    }

    MaterialTheme(
        typography = InterTypography,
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
                            if (event.changes.any { it.changedToDown() }) {
                                touches.intValue++
                                app.updater.lastTouch = SystemClock.elapsedRealtime()
                            }
                        }
                    }
                },
                color = palette.background,
            ) {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().then(if (blanked) Modifier.clearAndSetSemantics {} else Modifier)) {
                        if (settings.onboardingComplete) {
                            HomePager(app, settings, glucose, touches, screenOff = off, onScreenOff = { blanked = true })
                        } else {
                            Onboarding(app, settings)
                        }
                    }
                    if (muted && !off && settings.onboardingComplete) {
                        val scope = rememberCoroutineScope()
                        val until by app.mutedUntil.collectAsState()
                        // A red frame round the whole screen, readable from across the room, and a quiet label in the corner.
                        Box(Modifier.fillMaxSize().border(3.dp, palette.alarm.copy(alpha = 0.8f)))
                        MutedLabel(Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 8.dp), mutedUntilText(until), settings.glucoseEnabled) {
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

/** Says why the screen has a red frame: alarms are paused. Tapping it unmutes. */
@Composable
private fun MutedLabel(modifier: Modifier, until: String?, alarms: Boolean, onUnmute: () -> Unit) {
    val p = LocalPalette.current
    // No wider than the Settings sidebar it sits under, so it never runs over a settings row.
    Column(
        modifier.widthIn(max = 156.dp).clip(RoundedCornerShape(8.dp))
            .clickable(onClickLabel = "Unmute", onClick = onUnmute)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Text(if (until != null) "Muted until $until" else "Muted", color = p.alarm, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        if (alarms) Text("Alarms paused\nUrgent low still sounds", color = p.muted, fontSize = 12.sp)
    }
}

/**
 * The paired phone on every page, in the strip beside the page dots: a tick when it answered the last check, no mark
 * while checking or after a missed check, and a cross with the reason once it counts as away and alarms pause.
 */
@Composable
private fun PhoneIndicator(app: HomeDeckApp, modifier: Modifier) {
    val p = LocalPalette.current
    val away by app.phoneAway.collectAsState()
    val answered by app.phoneAnswered.collectAsState()
    val label = if (away) "Phone away, alarms paused" else if (answered) "Phone in range" else "Checking for phone"
    Row(modifier.clearAndSetSemantics { contentDescription = label }, verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_phone), null, Modifier.size(16.dp), tint = if (away) p.warn else p.muted)
        if (away) {
            Icon(Icons.Filled.Close, null, Modifier.size(14.dp), tint = p.warn)
            Text("Phone away · alarms paused", Modifier.padding(start = 4.dp), color = p.warn, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1)
        } else if (answered) {
            Icon(Icons.Filled.Check, null, Modifier.size(14.dp), tint = p.ok)
        }
    }
}

/** "07:00" for a timed mute, null for one that lasts until the button is pressed again. */
internal fun mutedUntilText(until: Long): String? =
    if (until <= 0L || until == Long.MAX_VALUE) null else DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(until))

@Composable
private fun Onboarding(app: HomeDeckApp, settings: Settings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    OnboardingScreen(
        settings = settings,
        onDone = { s -> app.scope.launch { app.settingsRepo.save(s) } },
        modifier = Modifier.fillMaxSize().padding(16.dp),
        onSaveLluCredentials = { email, password ->
            app.scope.launch {
                app.settingsRepo.setLluCredentials(email, password)
                app.restartMonitoring { app.glucose.forgetSession() }
                GlucosePollService.start(app)
            }
        },
        onTestConnection = { report -> scope.launch { report(app.testConnections()) } },
        onTestAlarm = { AlarmController.test(AlarmType.LOW) },
    )
}

/** On the clock while an update is waiting; gone otherwise. */
@Composable
private fun UpdateButton(app: HomeDeckApp, modifier: Modifier) {
    val p = LocalPalette.current
    val update by app.updater.state.collectAsState()
    if (update.version == null) return
    Text(
        update.message ?: "Restart to update",
        modifier.widthIn(max = 420.dp).clip(RoundedCornerShape(24.dp)).background(p.text.copy(alpha = .12f))
            .clickable(enabled = !update.busy, role = Role.Button, onClickLabel = "Update HomeDeck", onClick = app::updateNow)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        color = p.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun PageDots(pagerState: PagerState, pages: List<Int>, modifier: Modifier, onTap: (Int) -> Unit) {
    val p = LocalPalette.current
    Row(modifier.padding(bottom = 4.dp)) {
        pages.forEachIndexed { i, page ->
            Box(
                modifier = Modifier
                    .padding(horizontal = 6.dp)
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(if (pagerState.currentPage == i) p.text else p.muted)
                    .clickable { onTap(page) },
            )
        }
    }
}

@Composable
private fun HomePager(app: HomeDeckApp, settings: Settings, glucose: GlucoseState, touches: IntState, screenOff: Boolean, onScreenOff: () -> Unit) {
    val p = LocalPalette.current
    // Saved, so rotation or process restore keeps the page; a cold start uses the configured default.
    var lastPage by rememberSaveable { mutableIntStateOf(-1) }
    val pages by rememberUpdatedState(pagesShown(settings))
    val startPanel by rememberUpdatedState(settings.defaultPanel)
    fun restingPage() = if (PAGE_CLOCK in pages) PAGE_CLOCK else pageOf(startPanel).takeIf { it in pages } ?: pages.first()
    val pagerState = rememberPagerState(
        initialPage = pages.indexOf(listOf(lastPage, pageOf(startPanel), restingPage()).first { it in pages }),
        pageCount = { pages.size },
    )
    /** The page number on screen; the pager itself counts positions. */
    fun currentPage() = pages.getOrElse(pagerState.currentPage) { restingPage() }
    val scope = rememberCoroutineScope()
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var pongus by remember { mutableStateOf(false) }
    val recentTaps = remember { mutableListOf<Pair<Int, Long>>() }
    val pcPairing by app.settingsRepo.pcPairing.collectAsState(initial = null)
    // Page reads stay out of this scope (derived state, snapshot flows, PageDots): recomposing here
    // recomposes every page, which costs a dropped frame mid-swipe on the Show.
    val clockMedia by rememberUpdatedState(settings.clockMediaControls)
    val settingsShown by rememberUpdatedState(settingsOpen)
    val pcShown = { !settingsShown && currentPage().let { it == PAGE_PC || (clockMedia && it == PAGE_CLOCK) } }
    // "Screen off" is a black cover over these pages, so whatever polls or animates has to stop by itself.
    val covered by rememberUpdatedState(screenOff)
    // The volume buttons still work under it, and need to know whether the PC is there.
    val pcMedia = rememberPcMedia(pcPairing) { if (!pcShown()) null else if (covered) 30_000L else 1_000L }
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

    fun secretTap(tap: Int) {
        val now = SystemClock.elapsedRealtime()
        recentTaps.removeAll { now - it.second > 4_000 }
        recentTaps += tap to now
        if (PONGUS_COMBOS.any { combo -> recentTaps.map { it.first }.takeLast(combo.size) == combo }) {
            recentTaps.clear()
            pongus = true
        }
    }

    fun goTo(page: Int) {
        scope.launch { pagerState.animateScrollToPage(pages.indexOf(page)) }
    }

    LaunchedEffect(pagerState) { snapshotFlow { currentPage() }.collect { lastPage = it } }

    // Alarm overlay, Home presses and rotation all land here; the clock is the resting page.
    LaunchedEffect(Unit) {
        MainActivity.homeEvents.collect {
            settingsOpen = false
            pongus = false
            pagerState.animateScrollToPage(pages.indexOf(restingPage()))
        }
    }

    // Idle return to the clock; any touch restarts the countdown. 0 disables it. Never in the middle of a spin or a vote.
    var wheelTurning by remember { mutableStateOf(false) }
    LaunchedEffect(settings.autoReturnMinutes) {
        snapshotFlow { Triple(touches.intValue, currentPage(), wheelTurning) }.collectLatest { (_, page, turning) ->
            if (settings.autoReturnMinutes > 0 && page != restingPage() && !(page == PAGE_WHEEL && turning)) {
                delay(settings.autoReturnMinutes * MINUTE_MS)
                pagerState.animateScrollToPage(pages.indexOf(restingPage()))
            }
        }
    }

    // Back closes settings, then returns to the clock page. It never exits the launcher.
    BackHandler {
        when {
            pongus -> pongus = false
            settingsOpen -> settingsOpen = false
            currentPage() != restingPage() -> goTo(restingPage())
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Every page stays composed: composing one when a swipe brings it into range costs the Show 40-70 ms,
        // a visible stutter, and there are only a few pages.
        // Keyed, so turning the games or glucose page on or off leaves the page on screen where it is.
        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize(), beyondViewportPageCount = pages.size - 1, key = { pages[it] }) { position ->
            val page = pages[position]
            // Own layer per page: a swipe just moves each page's recorded drawing instead of redrawing it.
            Box(modifier = Modifier.fillMaxSize().graphicsLayer().testTag(pageTag(page))) {
                when (page) {
                    PAGE_WHEEL -> WheelPage(
                        pcPairing,
                        onPage = { !covered && !settingsShown && currentPage() == PAGE_WHEEL },
                        silent = { app.muteButton.value },
                        onTurning = { wheelTurning = it },
                    )
                    PAGE_HOME -> HomePage(app, settings, onPage = { !covered && !settingsShown && currentPage() == PAGE_HOME })
                    PAGE_GAMES -> GamesPage(pcPairing, onPage = { !covered && !settingsShown && currentPage() == PAGE_GAMES })
                    PAGE_PC -> PcPage(pcMedia, pcPairing, app.settingsRepo::setPcPairing, onPage = { !settingsShown && currentPage() == PAGE_PC })
                    PAGE_CLOCK -> {
                    ClockPanel(
                        settings = settings,
                        glucose = glucose,
                        onGlucoseTap = { goTo(PAGE_GLUCOSE) },
                        onLongPress = { settingsOpen = true },
                        onTap = { secretTap(CLOCK_TAP) },
                        monitoringIssue = AlarmController.status.collectAsState().value.display.monitoringIssue,
                        weather = app.weather.collectAsState().value,
                        mediaControls = pcMedia?.takeIf { settings.clockMediaControls }?.let { state ->
                            { ClockPcMedia(state, onOpen = { goTo(PAGE_PC) }) }
                        },
                        visible = { !covered && !settingsShown && currentPage() == PAGE_CLOCK },
                        modifier = Modifier.fillMaxSize(),
                    )
                    UpdateButton(app, Modifier.align(Alignment.TopEnd).padding(16.dp))
                    }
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

        if (PAGE_CLOCK !in pages && PAGE_QUICK !in pages && !settingsOpen) {
            TextButton(
                onClick = { settingsOpen = true },
                modifier = Modifier.align(Alignment.TopEnd),
            ) { Text("Settings") }
        }

        // Page indicators, tap to navigate.
        if (settings.showPageIndicators) PageDots(pagerState, pages, Modifier.align(Alignment.BottomCenter)) { goTo(it); secretTap(it) }

        // Muting has its own label in the same corner; with alarms off the phone makes no difference.
        val muted by app.muteButton.collectAsState()
        if (settings.glucoseEnabled && settings.alarmPhoneBluetooth.isNotBlank() && settings.alarmEnabled && !muted) {
            PhoneIndicator(app, Modifier.align(Alignment.BottomStart).padding(start = 20.dp, bottom = 3.dp))
        }

        if (settingsOpen) {
            SettingsOverlay(app, settings, glucose, pcPairing, onClose = { settingsOpen = false })
        }

        if (pongus) Pongus(onClose = { pongus = false })
    }
}

/** Grows from the middle of the screen; a swipe any way throws it off. Leaves by itself so it can't hide the clock all night. */
@Composable
private fun Pongus(onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val grow = remember { Animatable(0f) }
    val drag = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    LaunchedEffect(Unit) { grow.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 120f)) }
    LaunchedEffect(Unit) {
        delay(30_000)
        onClose()
    }
    Box(
        Modifier.fillMaxSize()
            .drawBehind { drawRect(Color.White, alpha = (grow.value - drag.value.getDistance() / size.width).coerceIn(0f, 1f)) }
            .pointerInput(Unit) {
                fun release() {
                    scope.launch {
                        val d = drag.value
                        if (d.getDistance() > 48.dp.toPx()) {
                            drag.animateTo(d / d.getDistance() * size.width.toFloat(), tween(250))
                            onClose()
                        } else {
                            drag.animateTo(Offset.Zero)
                        }
                    }
                }
                detectDragGestures(onDragEnd = ::release, onDragCancel = ::release) { change, by ->
                    change.consume()
                    scope.launch { drag.snapTo(drag.value + by) }
                }
            },
    ) {
        Image(
            painterResource(R.drawable.pongus), "Pongus",
            Modifier.fillMaxSize().padding(32.dp).graphicsLayer {
                scaleX = grow.value
                scaleY = grow.value
                translationX = drag.value.x
                translationY = drag.value.y
            },
        )
    }
}

/** Test tag per pager page; the instrumented pager test finds pages by these. */
internal fun pageTag(page: Int): String = when (page) {
    PAGE_WHEEL -> "panel-wheel"
    PAGE_GAMES -> "panel-games"
    PAGE_HOME -> "panel-home"
    PAGE_PC -> "panel-pc"
    PAGE_CLOCK -> "panel-clock"
    PAGE_GLUCOSE -> "panel-glucose"
    else -> "panel-quick"
}

private fun pageOf(panel: Panel): Int = when (panel) {
    Panel.CLOCK -> PAGE_CLOCK
    Panel.GLUCOSE -> PAGE_GLUCOSE
}
