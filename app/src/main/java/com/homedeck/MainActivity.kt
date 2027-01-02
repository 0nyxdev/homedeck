package com.homedeck

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Notifications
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.platform.LocalGraphicsContext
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
import com.homedeck.media.PcClient
import com.homedeck.media.PcPairing
import com.homedeck.ui.clock.formatClockTime
import com.homedeck.wheel.NIGHT_TITLE
import com.homedeck.wheel.PLAN_NIGHT
import com.homedeck.wheel.NightPage
import com.homedeck.wheel.NightState
import com.homedeck.wheel.agendaLine
import com.homedeck.wheel.news
import com.homedeck.wheel.nightLine
import com.homedeck.wheel.nightWhen
import java.io.File
import java.time.ZoneId
import com.homedeck.update.UpdateState
import com.homedeck.alarm.AlarmController
import com.homedeck.alarm.AlarmType
import android.Manifest
import android.content.pm.PackageManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.homedeck.device.humanPresence
import com.homedeck.device.nextDark
import com.homedeck.device.roomScale
import com.homedeck.nerdochat.NerdoChatEvent
import com.homedeck.nerdochat.NerdoChatPage
import com.homedeck.pet.PetPage
import com.homedeck.nerdochat.NerdoChatSounds.Sound
import com.homedeck.nerdochat.rememberNerdoChat
import com.homedeck.nerdochat.rememberNerdoChatSounds
import com.homedeck.games.GamesPage
import com.homedeck.glucose.GlucosePollService
import com.homedeck.glucose.GlucoseState
import com.homedeck.home.HomePage
import com.homedeck.media.ClockPcMedia
import com.homedeck.media.MonitorPage
import com.homedeck.media.MusicWatch
import com.homedeck.media.NowPlayingPage
import com.homedeck.media.PcMediaAction
import com.homedeck.media.PcPage
import com.homedeck.media.rememberPcMedia
import com.homedeck.settings.NightStyle
import com.homedeck.settings.OnboardingScreen
import com.homedeck.settings.Page
import com.homedeck.settings.Settings
import com.homedeck.settings.inQuietHours
import com.homedeck.settings.screenOffHours
import com.homedeck.settings.page
import com.homedeck.settings.pagesShown
import com.homedeck.settings.restingPage
import com.homedeck.ui.DayPalette
import com.homedeck.ui.InterTypography
import com.homedeck.ui.LocalPalette
import com.homedeck.ui.NightPalette
import com.homedeck.ui.Palette
import com.homedeck.ui.clock.ClockPanel
import com.homedeck.ui.clock.burnInShift
import com.homedeck.ui.clock.PageBackground
import com.homedeck.ui.clock.SeasonButton
import com.homedeck.ui.clock.SeasonLayer
import com.homedeck.ui.clock.rememberTimeShape
import com.homedeck.ui.clock.rememberBackgroundPicture
import com.homedeck.ui.clock.localDateTime
import com.homedeck.ui.glucose.GlucosePanel
import com.homedeck.ui.rememberAnimatedPalette
import com.homedeck.ui.rememberNowMillis
import com.homedeck.ui.resolveNight
import com.homedeck.wheel.WheelPage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.Date
import kotlin.math.max

/** Easter egg: seven quick taps on the clock (null here), or the dots of these pages. */
private val PONGUS_COMBOS = listOf(List(7) { null }, listOf(Page.QUICK, Page.PC, Page.QUICK, Page.PC))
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

/** Whether the camera sees someone. The camera is open only while [enabled], [looking] and HomeDeck is in front. */
@Composable
private fun rememberSomeoneHere(app: HomeDeckApp, enabled: Boolean, looking: Boolean, holdMs: Long): Boolean {
    val activity = LocalActivity.current as ComponentActivity
    val granted = { activity.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED }
    // Asked here rather than in Settings, so turning it on from the phone or PC asks too.
    LaunchedEffect(enabled) {
        if (enabled && !granted()) activity.requestPermissions(arrayOf(Manifest.permission.CAMERA), 0)
    }
    LaunchedEffect(enabled, looking, holdMs) {
        if (!enabled || !looking) return@LaunchedEffect
        activity.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (!granted()) return@repeatOnLifecycle
            try {
                humanPresence(app, holdMs).collect { app.someoneHere.value = it }
            } finally {
                app.someoneHere.value = null
            }
        }
    }
    return app.someoneHere.collectAsState().value == true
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
    // Room light: scales brightness, and a dark room can turn the screen off after two minutes untouched.
    // Read only inside derived state and snapshot flows, so a lux change redraws nothing unless brightness or darkness changes.
    val lux = app.roomLux.collectAsState()
    var roomDark by remember { mutableStateOf(false) }
    LaunchedEffect(settings.darkLux) {
        snapshotFlow { lux.value }.collect { l -> if (l != null) roomDark = nextDark(roomDark, l, settings.darkLux) }
    }
    // A lamp on in the night hours: the screen stays on with its day look until the room goes dark again.
    val litRoom by remember(settings.litRoomOverridesNight) {
        derivedStateOf { settings.litRoomOverridesNight && lux.value != null && !roomDark }
    }
    val scheduledStandby = settings.onboardingComplete && settings.screenOffHours(hour) && !litRoom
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
    LaunchedEffect(Unit) {
        app.screenOn.collect {
            blanked = false
            darkBlanked = false
            touches.intValue++ // starts the timers again
        }
    }
    LaunchedEffect(Unit) { app.screenOff.collect { blanked = true } }
    // The cover alone leaves the backlight glowing. Never with an alarm or another app in front.
    LaunchedEffect(blanked && scheduledStandby) {
        while (blanked && scheduledStandby) {
            delay(2_000)
            if (MainActivity.showingRecently() && AlarmController.status.value.sounding == null) app.sleepForOffHours()
        }
    }
    val muted by app.muteButton.collectAsState()
    val off = blanked || darkBlanked || (settings.muteScreenControl && muted)
    val scale by remember(settings.ambientDim, settings.fullLux) {
        derivedStateOf { lux.value?.takeIf { settings.ambientDim }?.let { roomScale(it, settings.fullLux) } ?: 1f }
    }

    val covered by app.coverDims.collectAsState()
    val night = covered || resolveNight(settings.themeMode, quiet && !litRoom)
    val palette: Palette = rememberAnimatedPalette(
        when {
            night && settings.nightStyle == NightStyle.RED -> NightPalette
            else -> DayPalette
        },
        if (settings.animationsEnabled) 1500 else 0,
    )
    val here = rememberSomeoneHere(
        app,
        enabled = settings.onboardingComplete && settings.presenceBright,
        looking = !night && !off && !muted,
        holdMs = settings.presenceHoldMinutes * MINUTE_MS,
    )
    LaunchedEffect(here) { if (!here) app.hereLevel.value = null }
    val hereLevel by app.hereLevel.collectAsState()
    val brightnessSet by app.brightnessSet.collectAsState()
    LaunchedEffect(brightnessSet, hereLevel, off, night, here, dimmed, muted, scale, settings.nightBrightness, settings.dayBrightnessPercent, settings.mutedBrightnessPercent) {
        val window = (context as ComponentActivity).window
        val level = screenLevel(settings, off, night, dimmed, muted, scale, if (here) hereLevel ?: 1f else null)
        window.attributes = window.attributes.apply { screenBrightness = level }
        app.screenLevel.value = level
        app.roomScale.value = scale
        app.night.value = night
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
    val away by app.phone.away.collectAsState()
    val answered by app.phone.answered.collectAsState()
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

/** A small arrow on the clock while an update is waiting, which opens what is new in it. Words only while it installs, or if it can't. */
@Composable
internal fun UpdateButton(update: UpdateState, modifier: Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    val version = update.version ?: return
    Row(
        modifier.clip(RoundedCornerShape(24.dp)).clickable(enabled = !update.busy, role = Role.Button, onClickLabel = "See what's new", onClick = onClick)
            .semantics { contentDescription = "Update to $version" }.heightIn(min = 48.dp).padding(horizontal = 12.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        update.message?.let {
            Text(it, Modifier.widthIn(max = 360.dp), color = p.muted, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Icon(painterResource(R.drawable.ic_update), null, Modifier.size(24.dp), tint = p.muted)
    }
}

/** A small bell in the corner while something waits to be seen. It swings for each new thing ([news] changes), then hangs still. Never over the PC's screen. */
@Composable
private fun Bell(news: String, label: String, pagerState: PagerState, pages: List<Page>, modifier: Modifier, onClick: () -> Unit) {
    val shown by remember(pages) { derivedStateOf {
        // Both pages in a swipe: not over the edge of the PC's screen either.
        val at = pagerState.currentPage
        val beside = at + pagerState.currentPageOffsetFraction.compareTo(0f)
        pages.getOrNull(at) != Page.NERDOCHAT && pages.getOrNull(at) != Page.SCREEN && pages.getOrNull(beside) != Page.SCREEN
    } }
    if (!shown) return
    val swing = remember { Animatable(0f) }
    LaunchedEffect(news) {
        for (to in listOf(22f, -22f, 18f, -18f, 12f, -12f, 6f, 0f)) swing.animateTo(to, tween(130))
    }
    Box(modifier.size(48.dp, 36.dp).clickable(role = Role.Button, onClickLabel = "Open it", onClick = onClick).semantics { contentDescription = label }) {
        Icon(
            Icons.Filled.Notifications, null, tint = LocalPalette.current.text,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 10.dp, bottom = 6.dp).size(20.dp).graphicsLayer {
                rotationZ = swing.value
                transformOrigin = TransformOrigin(.5f, 0f)
            },
        )
    }
}

@Composable
private fun PageDots(pagerState: PagerState, pages: List<Page>, modifier: Modifier, onTap: (Page) -> Unit) {
    val p = LocalPalette.current
    if (pages.getOrNull(pagerState.currentPage) == Page.SCREEN) return // they would cover the PC's taskbar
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
    val pages by rememberUpdatedState(pagesShown(settings, app.pcScreen.collectAsState().value))
    val startPanel by rememberUpdatedState(settings.defaultPanel)
    fun restingPage() = restingPage(pages, startPanel)
    val pagerState = rememberPagerState(
        initialPage = pages.indexOf(listOf(Page.entries.getOrNull(lastPage), startPanel.page, restingPage()).first { it in pages }),
        pageCount = { pages.size },
    )
    /** The page on screen; the pager itself counts positions. */
    fun currentPage() = pages.getOrElse(pagerState.currentPage) { restingPage() }
    val scope = rememberCoroutineScope()
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var pongus by remember { mutableStateOf(false) }
    var overview by remember { mutableStateOf(false) }
    /** The game night screen, over the page it was opened from. */
    var nightOpen by rememberSaveable { mutableStateOf(false) }
    val graphics = LocalGraphicsContext.current
    // Not the PC's screen: that is video, and only there while its page is.
    val shots = remember { (Page.entries - Page.SCREEN).associateWith { graphics.createGraphicsLayer() } }
    DisposableEffect(Unit) { onDispose { shots.values.forEach(graphics::releaseGraphicsLayer) } }
    val recentTaps = remember { mutableListOf<Pair<Page?, Long>>() }
    val pcPairing by app.settingsRepo.pcPairing.collectAsState(initial = null)
    // Page reads stay out of this scope (derived state, snapshot flows, PageDots): recomposing here
    // recomposes every page, which costs a dropped frame mid-swipe on the Show.
    val clockMedia by rememberUpdatedState(settings.clockMediaControls)
    val musicOpens by rememberUpdatedState(settings.musicPage && settings.musicOpens)
    val settingsShown by rememberUpdatedState(settingsOpen)
    val pcShown = { !settingsShown && currentPage().let { it == Page.PC || it == Page.MUSIC || (it == Page.CLOCK && (clockMedia || musicOpens)) } }
    // "Screen off" is a black cover over these pages, so whatever polls or animates has to stop by itself.
    val covered by rememberUpdatedState(screenOff)
    // The volume buttons still work under it, and need to know whether the PC is there.
    val pcMedia = rememberPcMedia(pcPairing) { if (!pcShown()) null else if (covered) 30_000L else 1_000L }
    // While PC music is on screen, the Show's volume buttons change the PC's volume instead of the Show's.
    val volumeKeys by rememberUpdatedState(settings.volumeKeysPc)
    DisposableEffect(pcMedia) {
        MainActivity.pcVolume = pcMedia?.let { state ->
            { up: Boolean, press: Boolean ->
                (volumeKeys && pcShown() && (clockMedia || currentPage() != Page.CLOCK) && state.playback?.available == true).also { taken ->
                    if (taken && press) scope.launch { state.send(if (up) PcMediaAction.VolumeUp else PcMediaAction.VolumeDown) }
                }
            }
        }
        onDispose { MainActivity.pcVolume = null }
    }

    fun secretTap(tap: Page?) {
        val now = SystemClock.elapsedRealtime()
        recentTaps.removeAll { now - it.second > 4_000 }
        recentTaps += tap to now
        if (PONGUS_COMBOS.any { combo -> recentTaps.map { it.first }.takeLast(combo.size) == combo }) {
            recentTaps.clear()
            pongus = true
        }
    }

    fun goTo(page: Page) {
        scope.launch { pagerState.animateScrollToPage(pages.indexOf(page)) }
    }

    // Music opens its page, but only from the clock: nobody is moved off something they are using.
    LaunchedEffect(pcMedia, musicOpens) {
        if (pcMedia == null || !musicOpens) return@LaunchedEffect
        val watch = MusicWatch()
        var opened = false
        while (true) {
            delay(1_000)
            val playback = pcMedia.playback?.takeIf { pcShown() } ?: continue
            when (watch.see(playback.available && playback.playing, SystemClock.elapsedRealtime())) {
                MusicWatch.Change.Started -> if (currentPage() == Page.CLOCK && !covered && !pongus && !nightOpen && !pagerState.isScrollInProgress) {
                    opened = true
                    goTo(Page.MUSIC)
                }
                MusicWatch.Change.Stopped -> {
                    if (opened && currentPage() == Page.MUSIC) goTo(restingPage())
                    opened = false
                }
                MusicWatch.Change.None -> Unit
            }
        }
    }

    val latest by rememberUpdatedState(settings)
    fun atNight() = LocalDateTime.now().let { latest.inQuietHours(it) || latest.screenOffHours(it) }
    val nerdoChatSound = rememberNerdoChatSounds {
        !latest.nerdoChatSounds || covered || app.muteButton.value || AlarmController.status.value.sounding != null || atNight()
    }
    /** The count of touches when the last message arrived, until someone has seen it; -1 when nothing is waiting. */
    var unseen by rememberSaveable { mutableIntStateOf(-1) }
    var arrived by remember { mutableIntStateOf(0) }
    val nerdoChat = rememberNerdoChat(pcPairing, settings.nerdoChatPage, room = { !covered && !settingsShown && !nightOpen && currentPage() == Page.NERDOCHAT }) { events ->
        if (NerdoChatEvent.MESSAGE in events) {
            unseen = touches.intValue
            arrived++
        }
        // As with music: nobody is moved off something they are using, nor is the clock changed at night.
        if (NerdoChatEvent.MESSAGE in events && latest.nerdoChatOpens && currentPage() == Page.CLOCK && !settingsShown && !covered && !pongus && !nightOpen && !pagerState.isScrollInProgress && !atNight()) goTo(Page.NERDOCHAT)
        nerdoChatSound(when {
            NerdoChatEvent.MESSAGE in events -> Sound.ARRIVED
            NerdoChatEvent.ENTER in events -> Sound.ENTER
            else -> Sound.LEAVE
        })
    }

    // Seen once the page is touched: it also opens by itself, and returns to the clock, with nobody there.
    LaunchedEffect(Unit) {
        snapshotFlow { unseen >= 0 && touches.intValue != unseen && currentPage() == Page.NERDOCHAT && !covered }.collect { if (it) unseen = -1 }
    }

    val agendaNow = rememberNowMillis()
    val zone = ZoneId.systemDefault()
    val clockTime = { t: java.time.LocalTime -> formatClockTime(t, settings.clock24h, false, settings.clockLeadingZero) + if (settings.clock24h) "" else if (t.hour < 12) " am" else " pm" }
    val events by app.agenda.collectAsState()
    val night = remember(pcPairing) { NightState(pcPairing?.let(PcPairing::parse)?.let(::PcClient), File(app.filesDir, "night.json")) }
    val nightOn = settings.wheelPage && pcPairing != null
    LaunchedEffect(night, nightOn) {
        if (nightOn) snapshotFlow { nightOpen }.collectLatest { open ->
            while (true) {
                night.refresh()
                delay(if (open) 1_500 else 10_000)
            }
        }
    }
    val nightNews = if (nightOn) night.view?.news(agendaNow.value, zone, night.seen) else null
    LaunchedEffect(nightNews, nightOpen) {
        if (nightNews == null) return@LaunchedEffect
        if (nightOpen && !covered) night.look(nightNews) else nerdoChatSound(Sound.ARRIVED)
    }
    // Left open with nobody there, it makes way for the clock as any page does.
    LaunchedEffect(nightOpen) {
        if (nightOpen) snapshotFlow { touches.intValue }.collectLatest {
            delay(settings.autoReturnMinutes.coerceAtLeast(2) * MINUTE_MS)
            nightOpen = false
        }
    }

    LaunchedEffect(pagerState) {
        snapshotFlow { currentPage() }.collect {
            lastPage = it.ordinal
            app.pageShown.value = it
        }
    }

    // Swiped on the phone. The latest wins, also in the middle of a move.
    LaunchedEffect(Unit) {
        app.pageMoves.collectLatest { (page, offset) ->
            settingsOpen = false
            pongus = false
            overview = false
            nightOpen = false
            val at = pages.indexOf(page).takeIf { it >= 0 } ?: return@collectLatest
            if (offset != null) {
                // Under a finger on the phone. Not animated: the next position is there before an animation has drawn a frame.
                pagerState.scrollToPage(at, offset)
                delay(1_000) // the phone is gone: don't stay between two pages
            }
            pagerState.animateScrollToPage(at)
        }
    }

    // For the phone's picture of this screen. Nothing typed in Settings, nor a pairing code there, is ever in it.
    LaunchedEffect(pagerState) {
        snapshotFlow { currentPage().takeUnless { pagerState.isScrollInProgress || pagerState.currentPageOffsetFraction != 0f || settingsShown || covered || pongus || overview || nightOpen } }.collect { app.pageStill.value = it }
    }
    val window = LocalActivity.current?.window
    DisposableEffect(window) {
        app.window = window
        onDispose { if (app.window === window) app.window = null }
    }

    // Alarm overlay, Home presses and rotation all land here; the clock is the resting page.
    LaunchedEffect(Unit) {
        MainActivity.homeEvents.collect {
            settingsOpen = false
            pongus = false
            overview = false
            app.updater.prompt.value = false
            pagerState.animateScrollToPage(pages.indexOf(restingPage()))
        }
    }

    // Idle return to the clock; any touch restarts the countdown. 0 disables it. Never in the middle of a spin or a vote,
    // nor from the PC's screen, which is there to be looked at.
    var wheelTurning by remember { mutableStateOf(false) }
    var monitorLive by remember { mutableStateOf(false) }
    LaunchedEffect(settings.autoReturnMinutes, pcMedia) {
        snapshotFlow { Triple(touches.intValue, currentPage(), when (currentPage()) {
            Page.WHEEL -> wheelTurning
            Page.MUSIC -> pcMedia?.playback?.playing == true
            else -> monitorLive
        }) }.collectLatest { (_, page, busy) ->
            if (settings.autoReturnMinutes > 0 && page != restingPage() && !busy) {
                delay(settings.autoReturnMinutes * MINUTE_MS)
                pagerState.animateScrollToPage(pages.indexOf(restingPage()))
            }
        }
    }

    // Back closes settings, then returns to the clock page. It never exits the launcher.
    BackHandler {
        when {
            pongus -> pongus = false
            nightOpen -> nightOpen = false
            overview -> overview = false
            settingsOpen -> settingsOpen = false
            currentPage() != restingPage() -> goTo(restingPage())
        }
    }

    // A pixel or few each minute, so nothing is lit in the same place for hours. The time itself moves further, see ClockPanel.
    // Read only while drawing: it moves what is drawn already, and recomposes nothing.
    val now = rememberNowMillis()
    val shift by remember { derivedStateOf { localDateTime(now.value).let { burnInShift(it.hour * 60 + it.minute) } } }
    val shifted = Modifier.graphicsLayer {
        translationX = (shift.first / 3).dp.roundToPx().toFloat()
        translationY = (shift.second / 3).dp.roundToPx().toFloat()
    }
    val picture = rememberBackgroundPicture(settings, app.wallpaper.file.collectAsState().value)
    Box(modifier = Modifier.fillMaxSize().onPinchIn { if (!settingsOpen && !pongus && !nightOpen && !covered) overview = true }) {
        // Every page stays composed: composing one when a swipe brings it into range costs the Show 40-70 ms,
        // a visible stutter, and there are only a few pages.
        // Keyed, so turning the games or glucose page on or off leaves the page on screen where it is.
        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize(), beyondViewportPageCount = pages.size - 1, key = { pages[it].tag }) { position ->
            val page = pages[position]
            val shot = shots[page]
            // Recorded only for the overview; otherwise drawn as if this weren't here.
            val recorded = Modifier.drawWithContent {
                if (overview && shot != null) {
                    shot.record { this@drawWithContent.drawContent() }
                    drawLayer(shot)
                } else drawContent()
            }
            Box(modifier = PageLayer.testTag(page.tag).then(recorded)) { PageBackground(settings, page.name, picture, { !covered && !settingsShown && currentPage() == page }) { Box(shifted) {
                when (page) {
                    Page.WHEEL -> WheelPage(
                        pcPairing,
                        onPage = { !covered && !settingsShown && !nightOpen && currentPage() == Page.WHEEL },
                        silent = { app.muteButton.value },
                        onTurning = { wheelTurning = it },
                        night = night.view?.night?.let { "$NIGHT_TITLE ${nightWhen(it.at, agendaNow.value, zone, clockTime)}" } ?: PLAN_NIGHT,
                        onNight = { nightOpen = true },
                    )
                    Page.PET -> PetPage(
                        File(app.filesDir, "pet.json"),
                        onPage = { !covered && !settingsShown && !nightOpen && currentPage() == Page.PET },
                        silent = { app.muteButton.value || atNight() },
                    )
                    Page.NERDOCHAT -> NerdoChatPage(nerdoChat, settings.nerdoChatColour, nerdoChatSound)
                    Page.MUSIC -> NowPlayingPage(pcMedia, settings, onPage = { !covered && !settingsShown && currentPage() == Page.MUSIC })
                    Page.HOME -> HomePage(app.home, settings, onPage = { !covered && !settingsShown && currentPage() == Page.HOME })
                    Page.GAMES -> GamesPage(pcPairing, onPage = { !covered && !settingsShown && currentPage() == Page.GAMES })
                    Page.SCREEN -> MonitorPage(pcPairing, onPage = { !covered && !settingsShown && currentPage() == Page.SCREEN }, keep = app.pcScreenKeep, onLive = { monitorLive = it })
                    Page.PC -> PcPage(pcMedia, pcPairing, app.settingsRepo::setPcPairing,
                        macs = app.settingsRepo.pcMacs.collectAsState(emptyList()).value, onPage = { !settingsShown && currentPage() == Page.PC })
                    Page.CLOCK -> {
                    val onClock = { !covered && !settingsShown && currentPage() == Page.CLOCK }
                    var clockTaps by remember { mutableIntStateOf(0) }
                    val shape = if (settings.clockSeasonOn) rememberTimeShape() else null
                    if (shape != null) SeasonLayer(settings.clockSeason, shape, (agendaNow.value / 60_000).toInt(), settings.clockShowSeconds, onClock, {
                        (pagerState.currentPage + pagerState.currentPageOffsetFraction - pages.indexOf(Page.CLOCK)).coerceIn(-1f, 1f)
                    }, Modifier.matchParentSize())
                    ClockPanel(
                        timeModifier = shape?.modifier ?: Modifier,
                        settings = settings,
                        glucose = glucose,
                        onGlucoseTap = { goTo(Page.GLUCOSE) },
                        onLongPress = { settingsOpen = true },
                        onTap = { secretTap(null); clockTaps++ },
                        monitoringIssue = AlarmController.status.collectAsState().value.display.monitoringIssue,
                        weather = app.weather.collectAsState().value,
                        agenda = listOfNotNull(
                            if (nightOn) nightLine(night.view, agendaNow.value, zone, clockTime) else null,
                            events?.let { agendaLine(it, night.view?.night, agendaNow.value, zone, clockTime) },
                            if (app.calendarWrong.collectAsState().value) "Check the calendar link in Settings" else null,
                        ).joinToString("  ·  ").ifEmpty { null },
                        onAgendaTap = { nightOpen = true }.takeIf { nightOn && night.view?.night != null },
                        mediaControls = pcMedia?.takeIf { settings.clockMediaControls }?.let { state ->
                            { ClockPcMedia(state, onOpen = { goTo(Page.PC) }) }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                    var seasonButton by remember { mutableStateOf(false) }
                    LaunchedEffect(clockTaps) {
                        if (clockTaps == 0) return@LaunchedEffect
                        seasonButton = true
                        delay(6_000)
                        seasonButton = false
                    }
                    if (seasonButton) SeasonButton(settings.clockSeason, settings.clockSeasonOn, Modifier.align(Alignment.TopStart).padding(12.dp)) {
                        clockTaps++
                        scope.launch { app.settingsRepo.update { it.copy(clockSeasonOn = !it.clockSeasonOn) } }
                    }
                    UpdateButton(app.updater.state.collectAsState().value, Modifier.align(Alignment.TopEnd).padding(8.dp)) { app.updater.prompt.value = true }
                    }
                    Page.GLUCOSE -> GlucosePanel(
                        repo = app.glucose,
                        glucose = glucose,
                        settings = settings,
                        monitoringIssue = AlarmController.status.collectAsState().value.display.monitoringIssue,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Page.QUICK -> QuickPage(app, settings, onScreenOff, onSettings = { settingsOpen = true })
                }
            } } }
        }

        if (Page.CLOCK !in pages && Page.QUICK !in pages && !settingsOpen) {
            TextButton(
                onClick = { settingsOpen = true },
                modifier = Modifier.align(Alignment.TopEnd),
            ) { Text("Settings") }
        }

        // Page indicators, tap to navigate.
        if (settings.showPageIndicators) PageDots(pagerState, pages, Modifier.align(Alignment.BottomCenter).then(shifted)) { goTo(it); secretTap(it) }

        // Muting has its own label in the same corner; with alarms off the phone makes no difference.
        val muted by app.muteButton.collectAsState()
        if (settings.glucoseEnabled && settings.alarmPhoneBluetooth.isNotBlank() && settings.alarmEnabled && !muted) {
            PhoneIndicator(app, Modifier.align(Alignment.BottomStart).padding(start = 20.dp, bottom = 3.dp))
        }

        // One bell for both. It opens what it rings for, the game night first, and then rings for the other.
        val chat = unseen >= 0 && Page.NERDOCHAT in pages
        if (nightNews != null || chat) Bell(nightNews ?: "$arrived", if (nightNews != null) "$NIGHT_TITLE news" else "New NerdoChat message", pagerState, pages, Modifier.align(Alignment.BottomEnd).then(shifted)) {
            if (nightNews != null) nightOpen = true else goTo(Page.NERDOCHAT)
        }

        if (nightOpen) NightPage(night, events, agendaNow.value, clockTime, onClose = { nightOpen = false })

        if (overview) PageOverview(pages, currentPage(), shots, onClose = { overview = false }, onPick = {
            overview = false
            scope.launch { pagerState.scrollToPage(pages.indexOf(it)) }
        })

        if (settingsOpen) {
            SettingsOverlay(app, settings, glucose, pcPairing, onClose = { settingsOpen = false })
        }

        if (pongus) Pongus(onClose = { pongus = false })

        UpdatePrompts(app, touches)
    }
}

/**
 * What every page is drawn in. Its own layer: a swipe just moves each page's recorded drawing instead of redrawing it.
 * Clipped: the pages lie side by side, and what one draws past its edge would show on the next.
 */
internal val PageLayer = Modifier.fillMaxSize().graphicsLayer(clip = true)
