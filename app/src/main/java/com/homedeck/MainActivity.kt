package com.homedeck

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.homedeck.ui.deck.DeckPanel
import com.homedeck.glucose.GlucosePollService
import com.homedeck.settings.Settings
import com.homedeck.settings.SettingsScreen
import com.homedeck.ui.DayPalette
import com.homedeck.ui.LocalPalette
import com.homedeck.ui.NightPalette
import com.homedeck.ui.Palette
import com.homedeck.ui.clock.ClockPanel
import com.homedeck.ui.glucose.GlucosePanel
import com.homedeck.ui.isNightAt
import com.homedeck.ui.localHour
import com.homedeck.ui.rememberNowMillis
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val PAGE_CLOCK = 0
private const val PAGE_GLUCOSE = 1
private const val PAGE_DECK = 2
private const val PAGE_COUNT = 3

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        setContent {
            HomeRoot()
        }
    }
}

@Composable
private fun HomeRoot() {
    val context = LocalContext.current
    val app = context.applicationContext as HomeDeckApp
    val settings by app.settingsRepo.settings.collectAsState(Settings())
    val glucose by app.glucose.state.collectAsState()
    val nowMs by rememberNowMillis()

    // Ticker-driven: night starts/ends within 30 s of the configured hour.
    val night = isNightAt(localHour(nowMs), settings.nightDimStartHour, settings.nightDimEndHour)
    val palette: Palette = if (night) NightPalette else DayPalette
    LaunchedEffect(night, settings.nightBrightness) {
        val window = (context as ComponentActivity).window
        window.attributes = window.attributes.apply {
            screenBrightness = if (night) settings.nightBrightness / 100f
            else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
    }

    MaterialTheme(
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
            Surface(modifier = Modifier.fillMaxSize(), color = palette.background) {
                HomePager(app, settings, glucose)
            }
        }
    }
}

@Composable
private fun HomePager(app: HomeDeckApp, settings: Settings, glucose: com.homedeck.glucose.GlucoseState) {
    val p = LocalPalette.current
    val pagerState = rememberPagerState(initialPage = PAGE_CLOCK, pageCount = { PAGE_COUNT })
    val scope = rememberCoroutineScope()
    var settingsOpen by rememberSaveable { mutableStateOf(false) }

    fun goTo(page: Int) {
        scope.launch { pagerState.animateScrollToPage(page) }
    }

    // Back closes settings, then returns to the clock page. It never exits the launcher.
    BackHandler {
        when {
            settingsOpen -> settingsOpen = false
            pagerState.currentPage != PAGE_CLOCK -> goTo(PAGE_CLOCK)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
            when (page) {
                PAGE_CLOCK -> ClockPanel(
                    settings = settings,
                    glucose = glucose,
                    onGlucoseTap = { goTo(PAGE_GLUCOSE) },
                    onLongPress = { settingsOpen = true },
                    modifier = Modifier.fillMaxSize(),
                )
                PAGE_GLUCOSE -> GlucosePanel(
                    repo = app.glucose,
                    glucose = glucose,
                    settings = settings,
                    modifier = Modifier.fillMaxSize(),
                )
                else -> DeckPage(app)
            }
        }

        // Page indicators, tap to navigate.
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

        if (settingsOpen) {
            val context = LocalContext.current
            Box(modifier = Modifier.fillMaxSize().background(p.background)) {
                SettingsScreen(
                    settings = settings,
                    onSave = { s -> scope.launch { app.settingsRepo.save(s) } },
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
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                )
            }
        }
    }
}

/** Deck page: HA states refreshed every 15 s; presses and edits go through [app]. */
@Composable
private fun DeckPage(app: HomeDeckApp) {
    val scope = rememberCoroutineScope()
    val buttons by app.deckRepo.buttons.collectAsState(emptyList())
    val states = remember { mutableStateMapOf<String, Boolean>() }

    LaunchedEffect(buttons) {
        while (true) {
            app.haConfig()?.let { (base, token) ->
                buttons.map { it.entityId }.filter { it.isNotBlank() }.distinct().forEach { entity ->
                    app.ha.isOn(base, token, entity).onSuccess { states[entity] = it }
                }
            }
            delay(15_000L)
        }
    }

    DeckPanel(
        buttons = buttons,
        states = states,
        onPress = { button ->
            app.haConfig()?.let { (base, token) -> app.ha.callService(base, token, button) }
                ?: Result.failure(IllegalStateException("Home Assistant is not configured"))
        },
        onButtonsChange = { updated -> scope.launch { app.deckRepo.save(updated) } },
    )
}
