package com.homedeck

import android.os.SystemClock
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.homedeck.alarm.AlarmController
import com.homedeck.alarm.AlarmType
import com.homedeck.diagnostics.DiagnosticsScreen
import com.homedeck.glucose.GlucosePollService
import com.homedeck.glucose.GlucoseState
import com.homedeck.media.PcSettings
import com.homedeck.settings.ConfigIOSection
import com.homedeck.settings.Settings
import com.homedeck.settings.SettingsScreen
import com.homedeck.settings.ThemeMode
import com.homedeck.settings.alarmHoursText
import com.homedeck.settings.alarmsQuietUntil
import com.homedeck.settings.inQuietHours
import com.homedeck.settings.sameServer
import com.homedeck.settings.withHeadersFrom
import com.homedeck.ui.LocalPalette
import com.homedeck.ui.clock.localDateTime
import com.homedeck.ui.quick.QuickPanel
import com.homedeck.ui.rememberNowMillis
import com.homedeck.ui.resolveNight
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Settings over the pager, with Diagnostics one level down. */
@Composable
internal fun SettingsOverlay(app: HomeDeckApp, settings: Settings, glucose: GlucoseState, pcPairing: String?, onClose: () -> Unit) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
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
                onSave = { s -> app.scope.launch { app.settingsRepo.save(s) } },
                onSaveLluCredentials = { email, password ->
                    app.scope.launch {
                        app.settingsRepo.setLluCredentials(email, password)
                        app.restartMonitoring { app.glucose.forgetSession() }
                    }
                },
                onSaveHaToken = { token -> app.scope.launch { app.settingsRepo.setHaToken(token) } },
                onClearCredentials = {
                    app.scope.launch {
                        app.settingsRepo.clearCredentials()
                        app.glucose.forgetSession()
                        GlucosePollService.stop(app)
                    }
                },
                onTestAlarm = { type, volume, sound -> AlarmController.test(type, volume, sound = sound) },
                onTestConnection = { report -> scope.launch { report(app.testConnections()) } },
                version = app.updater.current,
                update = app.updater.state.collectAsState().value,
                onUpdate = { app.updateNow() },
                onClearHistory = {
                    app.scope.launch {
                        app.restartMonitoring {
                            if (!app.glucose.deleteAll()) withContext(Dispatchers.Main) {
                                Toast.makeText(app, "The glucose history could not be deleted.", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                },
                roomLux = app.roomLux.collectAsState().value,
                phoneStatus = run {
                    val away by app.phoneAway.collectAsState()
                    val seen by app.phoneLastSeen.collectAsState()
                    val mins = ((SystemClock.elapsedRealtime() - seen) / 60_000).coerceAtLeast(0)
                    when {
                        away -> "Away · alarms paused except urgent low"
                        mins == 0L -> "Seen just now"
                        else -> "Seen $mins min ago"
                    }
                },
                onBack = onClose,
                onOpenDiagnostics = { diagnosticsOpen = true },
                pcSettings = { PcSettings(pcPairing, app.settingsRepo::setPcPairing) },
                configuration = {
                    ConfigIOSection(
                        settings = settings,
                        deckButtons = deckButtons,
                        onImport = { c ->
                            if (settings.haBaseUrl.isNotBlank() && !sameServer(c.settings.haBaseUrl, settings.haBaseUrl)) {
                                Toast.makeText(context, "Imported. The Home Assistant address changed, so enter its token again.", Toast.LENGTH_LONG).show()
                            }
                            app.scope.launch {
                                app.settingsRepo.saveFromOutside(c.settings)
                                app.deckRepo.save(c.deckButtons.withHeadersFrom(app.deckRepo.buttons.first()))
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

/** Quick actions: alarm pause, toggles, screen off and brightness. Brightness edits the night or day level, whichever is showing. */
@Composable
internal fun QuickPage(app: HomeDeckApp, settings: Settings, onScreenOff: () -> Unit, onSettings: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val now by rememberNowMillis(15_000L)
    val pausedUntil by app.settingsRepo.alarmsPausedUntil.collectAsState(initial = 0L)
    val away by app.phoneAway.collectAsState()
    val mutedUntil by app.mutedUntil.collectAsState()
    val night = resolveNight(settings.themeMode, settings.inQuietHours(localDateTime(now)))
    // Settings are read fresh before each save so a toggle never writes back a stale copy.
    fun update(change: (Settings) -> Settings) = scope.launch { app.settingsRepo.save(change(app.settingsRepo.settings.first())) }
    QuickPanel(
        glucoseOn = settings.glucoseEnabled,
        alarmsOn = settings.alarmEnabled,
        pausedUntil = pausedUntil,
        nowMillis = now,
        phoneAway = away,
        muteButton = mutedUntil > 0L,
        mutedUntil = mutedUntilText(mutedUntil),
        alarmHours = settings.alarmHoursText(localDateTime(now)),
        quietUntil = settings.alarmsQuietUntil(localDateTime(now)),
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
