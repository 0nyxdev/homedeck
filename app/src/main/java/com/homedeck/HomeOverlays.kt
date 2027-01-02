package com.homedeck

import android.os.SystemClock
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.IntState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homedeck.media.HaCode
import com.homedeck.alarm.AlarmController
import com.homedeck.diagnostics.DiagnosticsScreen
import com.homedeck.glucose.GlucosePollService
import com.homedeck.glucose.GlucoseState
import com.homedeck.media.PcSettings
import com.homedeck.media.localIpv4
import com.homedeck.remote.PhoneSettings
import com.homedeck.settings.ConfigIOSection
import com.homedeck.settings.Settings
import com.homedeck.settings.SettingsScreen
import com.homedeck.settings.alarmHoursText
import com.homedeck.settings.alarmsQuietUntil
import com.homedeck.settings.sameServer
import com.homedeck.ui.LocalPalette
import com.homedeck.ui.clock.localDateTime
import com.homedeck.ui.quick.QuickPanel
import com.homedeck.ui.rememberNowMillis
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Settings over the pager, with Diagnostics one level down. */
@Composable
internal fun SettingsOverlay(app: HomeDeckApp, settings: Settings, glucose: GlucoseState, pcPairing: String?, onClose: () -> Unit) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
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
            val haStatus by app.haSignInStatus.collectAsState("")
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
                haStatus = haStatus,
                onHaSignIn = { base, code -> app.signInToHa(HaCode(code, "${base.trimEnd('/')}/", base)) },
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
                onUpdate = { if (app.updater.state.value.version != null) app.updater.prompt.value = true else app.updateNow() },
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
                someoneHere = app.someoneHere.collectAsState().value,
                pcScreen = app.pcScreen.collectAsState().value,
                phoneStatus = run {
                    val away by app.phone.away.collectAsState()
                    val seen by app.phone.lastSeen.collectAsState()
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
                phoneSettings = {
                    val phones by app.settingsRepo.phones.collectAsState(emptyList())
                    PhoneSettings(app.phoneDoor, phones.associate { it.tokenHash to it.name }, { localIpv4(context) }) { hash ->
                        app.scope.launch {
                            app.settingsRepo.removePhone(hash)
                            app.phoneDoor.forget(hash)
                        }
                    }
                },
                configuration = {
                    ConfigIOSection(
                        settings = settings,
                        onImport = { imported ->
                            if (settings.haBaseUrl.isNotBlank() && !sameServer(imported.haBaseUrl, settings.haBaseUrl)) {
                                Toast.makeText(context, "Imported. The Home Assistant address changed, so sign in to it again.", Toast.LENGTH_LONG).show()
                            }
                            app.scope.launch { app.settingsRepo.saveFromOutside(imported) }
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
    val away by app.phone.away.collectAsState()
    val mutedUntil by app.mutedUntil.collectAsState()
    val night by app.night.collectAsState()
    val level by app.screenLevel.collectAsState()
    val roomScale by app.roomScale.collectAsState()
    val brightnessSet by app.brightnessSet.collectAsState()
    val hereLevel by app.hereLevel.collectAsState()
    val here = app.someoneHere.collectAsState().value == true
    fun update(change: (Settings) -> Settings) = scope.launch { app.settingsRepo.update(change) }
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
        nightMode = settings.themeMode,
        brightness = if (level > 0f) (level * 100).roundToInt() else settings.dayBrightnessPercent,
        brightnessSet = brightnessSet,
        personHere = here,
        brightnessReason = when {
            here -> if (hereLevel == null) "Person detected" else "Person · set by you"
            night -> "Night"
            roomScale < 1f -> "Auto · room light"
            else -> null
        },
        onPause = { m -> scope.launch { app.settingsRepo.pauseAlarmsUntil(System.currentTimeMillis() + m * MINUTE_MS) } },
        onResume = { scope.launch { app.settingsRepo.pauseAlarmsUntil(0L) } },
        onAlarmsOn = { on -> update { it.copy(alarmEnabled = on) } },
        onNight = { mode -> update { it.copy(themeMode = mode) } },
        onScreenOff = onScreenOff,
        onSettings = onSettings,
        onBrightnessPreview = { pct ->
            val window = (context as ComponentActivity).window
            window.attributes = window.attributes.apply { screenBrightness = pct / 100f }
            (context as? MainActivity)?.hideBars()
        },
        onBrightness = { pct ->
            // With someone here the day level isn't in use: keep this one until they leave, and the saved level as it was.
            if (here) app.hereLevel.value = pct / 100f
            scope.launch {
                if (!here) app.settingsRepo.update {
                    val saved = dayBrightnessFor(pct, roomScale)
                    if (night) it.copy(nightBrightness = saved) else it.copy(dayBrightnessPercent = saved)
                }
                app.brightnessSet.value++
            }
        },
        modifier = Modifier.fillMaxSize(),
    )
}

/**
 * What is in the update that is waiting, before it is installed, and what came with the last one, after. The second waits
 * for a touch: an update can install itself, and the clock isn't to be covered while nobody is there to read it.
 */
@Composable
internal fun UpdatePrompts(app: HomeDeckApp, touches: IntState) {
    val updater = app.updater
    val asked by updater.prompt.collectAsState()
    val update by updater.state.collectAsState()
    val installed by updater.installed.collectAsState()
    val touched by remember { derivedStateOf { touches.intValue > 0 } }
    val new = installed
    when {
        asked && update.version != null -> UpdateNotes(
            "HomeDeck ${update.version} is ready", "New since ${updater.current}, the version on this Echo Show", update.notes,
            onClose = { updater.prompt.value = false },
        ) {
            Button(onClick = { app.updateNow() }, enabled = !update.busy) { Text(update.message ?: "Restart to update") }
        }
        new != null && touched -> UpdateNotes(
            "HomeDeck is now ${updater.current}", "New since ${new.from}", new.notes, onClose = updater::notesRead,
        ) {}
    }
}

@Composable
private fun UpdateNotes(title: String, since: String, notes: List<String>, onClose: () -> Unit, action: @Composable () -> Unit) {
    BackHandler(onBack = onClose)
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = .7f)).pointerInput(Unit) { detectTapGestures { } },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(16.dp).widthIn(max = 640.dp).clip(RoundedCornerShape(24.dp)).background(Color(0xFF1C1C1E)).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Text(since, color = Color.White.copy(alpha = .6f), fontSize = 14.sp)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                notes.ifEmpty { listOf("The list of changes couldn't be loaded.") }.forEach {
                    Row {
                        Text("•", color = Color.White, fontSize = 16.sp, modifier = Modifier.padding(end = 10.dp))
                        Text(it, color = Color.White, fontSize = 16.sp, lineHeight = 22.sp)
                    }
                }
            }
            Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(onClick = onClose) { Text(if (title.endsWith("ready")) "Later" else "OK") }
                action()
            }
        }
    }
}
