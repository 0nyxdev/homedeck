package com.homedeck.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homedeck.alarm.pairedDevices
import com.homedeck.alarm.soundChoices
import com.homedeck.alarm.soundLabel
import com.homedeck.alarm.AlarmType
import com.homedeck.glucose.GlucoseUnit
import com.homedeck.glucose.formatGlucose
import com.homedeck.update.UpdateState
import com.homedeck.alarm.BUILT_IN_SOUND
import com.homedeck.alarm.addAlarmSound
import com.homedeck.alarm.alarmSoundFiles
import com.homedeck.alarm.AlarmController
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import com.homedeck.home.HaSignIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.format.TextStyle
import android.provider.Settings as AndroidSettings

private val TouchHeight = 56.dp

// Settings type scale: one title size, one body size for everything read or tapped, one caption size.
private val TitleSize = 22.sp
private val BodySize = 16.sp
private val CaptionSize = 13.sp

private enum class SettingsPage(val label: String) {
    DISPLAY("Display"),
    GLUCOSE("Glucose"),
    ALARMS("Alarms"),
    PANELS("Screens"),
    CONNECTIONS("Connections"),
    TOOLS("Tools"),
}

@Composable
private fun AndroidSettingsMenu() {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }

    fun open(action: String) {
        expanded = false
        try {
            context.startActivity(Intent(action))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "Android settings are unavailable on this device.", Toast.LENGTH_SHORT).show()
        }
    }

    Box {
        IconButton(onClick = { expanded = true }, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Filled.MoreVert, contentDescription = "Android settings")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("System settings", fontSize = BodySize) },
                onClick = { open(AndroidSettings.ACTION_SETTINGS) },
            )
            DropdownMenuItem(
                text = { Text("Android launcher", fontSize = BodySize) },
                onClick = {
                    expanded = false
                    // Any other installed home screen (the stock launcher). HomeDeck stays the default,
                    // so Home brings it back; its icon is also in the launcher's app list.
                    val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    val other = context.packageManager.queryIntentActivities(home, 0)
                        .map { it.activityInfo }
                        .firstOrNull { it.packageName != context.packageName && it.packageName != "com.android.settings" }
                    if (other == null) {
                        Toast.makeText(context, "No other launcher installed.", Toast.LENGTH_SHORT).show()
                    } else {
                        context.startActivity(home.setClassName(other.packageName, other.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                },
            )
            DropdownMenuItem(
                text = { Text("Default home app", fontSize = BodySize) },
                onClick = { open(AndroidSettings.ACTION_HOME_SETTINGS) },
            )
        }
    }
}

/**
 * Settings hub. Non-secret values go through [onSave] only after [validationError] passes.
 * Credentials are entered masked, cleared after saving, and never prefilled.
 * Optional callbacks show their control only when provided.
 */
@Composable
internal fun SettingsScreen(
    settings: Settings,
    onSave: (Settings) -> Unit,
    onSaveLluCredentials: (email: String, password: String) -> Unit,
    onSaveHaToken: (token: String) -> Unit,
    haStatus: String,
    /** Finishes signing in to Home Assistant at an address, with the one-time code from its sign-in page. */
    onHaSignIn: (baseUrl: String, code: String) -> Unit,
    onClearCredentials: () -> Unit,
    onBack: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    modifier: Modifier = Modifier,
    /** Export/import controls, shown under Configuration. */
    configuration: @Composable () -> Unit = {},
    /** PC companion pairing controls, shown under Connections. */
    pcSettings: @Composable () -> Unit = {},
    /** Pairing with the phone app, shown under Connections. */
    phoneSettings: @Composable () -> Unit = {},
    /** Plays a 10-second test of an alarm sound at the given volume percent. */
    onTestAlarm: ((AlarmType, Int, String) -> Unit)? = null,
    /** Reports a connection-test result message. The caller performs the fetch. */
    onTestConnection: ((report: (String) -> Unit) -> Unit)? = null,
    onClearHistory: (() -> Unit)? = null,
    /** Installed version, any update waiting, and the action that checks or installs. */
    version: String = "",
    update: UpdateState = UpdateState(),
    onUpdate: () -> Unit = {},
    /** "Seen 2 min ago" / "Away" for the saved phone address, or null. */
    phoneStatus: String? = null,
    /** The light sensor's reading now, in lux; null without a sensor or reading yet. */
    roomLux: Float? = null,
    someoneHere: Boolean? = null,
    /** The page for the PC's screen is on, so it has a place in the order. */
    pcScreen: Boolean = false,
) {
    val context = LocalContext.current
    // One draft of every plain value. The typed thresholds and colour keep their own text, so "3." survives typing.
    var d by remember(settings) { mutableStateOf(settings) }
    var urgentLow by remember(settings) { mutableStateOf(formatGlucose(settings.urgentLowMgDl.toDouble(), settings.units)) }
    var low by remember(settings) { mutableStateOf(formatGlucose(settings.lowMgDl.toDouble(), settings.units)) }
    var high by remember(settings) { mutableStateOf(formatGlucose(settings.highMgDl.toDouble(), settings.units)) }
    var clockColorHex by remember(settings) { mutableStateOf(settings.clockColorRgb?.let { "%06X".format(it) } ?: "") }
    var error by remember { mutableStateOf<String?>(null) }
    var connResult by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Confirm?>(null) }

    var lluEmail by remember { mutableStateOf("") }
    var lluPassword by remember { mutableStateOf("") }
    var haToken by remember { mutableStateOf("") }
    var haSigningIn by remember { mutableStateOf<String?>(null) }

    val unitLabel = if (d.units == GlucoseUnit.MMOL) "mmol/L" else "mg/dL"

    var page by rememberSaveable { mutableStateOf(SettingsPage.DISPLAY) }

    fun draft() = d.copy(
        urgentLowMgDl = typedThreshold(urgentLow, settings.urgentLowMgDl, d.units) ?: -1,
        lowMgDl = typedThreshold(low, settings.lowMgDl, d.units) ?: -1,
        highMgDl = typedThreshold(high, settings.highMgDl, d.units) ?: -1,
        clockColorRgb = clockColorHex.trim().takeIf { it.isNotEmpty() }?.let { it.removePrefix("#").toIntOrNull(16) ?: -1 },
        lluPatientId = d.lluPatientId.trim(),
        haBaseUrl = d.haBaseUrl.trim(),
        haWeatherEntity = d.haWeatherEntity.trim(),
        homeEntities = d.homeEntities.trim(),
        homeGroups = d.homeGroups.trim(),
        kumaUrl = d.kumaUrl.trim(),
        calendars = d.calendars.trim(),
        birthdays = d.birthdays.trim(),
        alarmPhoneBluetooth = d.alarmPhoneBluetooth.trim(),
    )
    // Compare against the untouched form, not [settings]: unit rounding (mmol/L) would otherwise read as a change.
    val initial = remember(settings) { draft() }
    val dirty = draft() != initial
    val muted = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f)
    fun save(): Boolean {
        val d = draft()
        error = d.validationError()
        if (error == null) onSave(d.glucoseSetupAfter(settings))
        return error == null
    }
    // Leaving with unsaved edits asks first, from the Back button or the system back gesture.
    var confirmLeave by remember { mutableStateOf(false) }
    fun leave() {
        if (dirty) confirmLeave = true else onBack()
    }
    BackHandler(enabled = dirty) { confirmLeave = true }
    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text("Save changes?") },
            text = { Text("You changed settings without saving them.") },
            confirmButton = { Button(onClick = { confirmLeave = false; if (save()) onBack() }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { confirmLeave = false; onBack() }) { Text("Discard") } },
        )
    }

    haSigningIn?.let { address ->
        Column(modifier.fillMaxSize().padding(top = 8.dp)) {
            TextButton(onClick = { haSigningIn = null }, modifier = Modifier.padding(start = 12.dp).heightIn(min = 48.dp)) {
                Text("Cancel sign-in", fontSize = BodySize)
            }
            HaSignIn(address) { code ->
                haSigningIn = null
                if (code != null) onHaSignIn(address, code)
            }
        }
        return
    }

    Column(modifier = modifier.fillMaxSize().padding(start = 12.dp, end = 24.dp, top = 8.dp)) {
        // Header: back, title, overflow, save. Save is only live when something changed.
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = ::leave, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text("Back", fontSize = BodySize)
            }
            Text(
                "Settings",
                fontSize = TitleSize,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f).padding(start = 8.dp),
            )
            AndroidSettingsMenu()
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = { save() },
                enabled = dirty,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text("Save", fontSize = BodySize) }
        }
        error?.let {
            Text(
                it,
                color = MaterialTheme.colorScheme.error,
                fontSize = CaptionSize,
                modifier = Modifier.padding(start = 172.dp, bottom = 4.dp),
            )
        }
        Row(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Category rail: quiet text, the selected one in a soft pill.
            Column(
                modifier = Modifier.width(156.dp).selectableGroup().verticalScroll(rememberScrollState()).padding(top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                // Alarms stays until glucose being off is saved: until then they still sound.
                val alarms = d.glucoseEnabled || settings.glucoseEnabled || page == SettingsPage.ALARMS
                SettingsPage.entries.filter { it != SettingsPage.ALARMS || alarms }.forEach { item ->
                    val selected = item == page
                    val fg = MaterialTheme.colorScheme.onSurface
                    Text(
                        item.label,
                        color = if (selected) fg else muted,
                        fontSize = BodySize,
                        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) fg.copy(alpha = .10f) else Color.Transparent)
                            .selectable(selected = selected, role = Role.Tab, onClick = { page = item })
                            .heightIn(min = 48.dp)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                    )
                }
            }
            key(page) {
                Column(
                    modifier = Modifier.weight(1f).fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(top = 4.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    when (page) {
                        SettingsPage.DISPLAY -> {
                            Group("Appearance") {
                                ChoiceRow("Theme", d.themeMode, ThemeMode.entries, ::themeLabel) { d = d.copy(themeMode = it) }
                                ChoiceRow("Night look", d.nightStyle, NightStyle.entries, {
                                    if (it == NightStyle.RED) "Red" else "Dimmed colour"
                                }) { d = d.copy(nightStyle = it) }
                                IntRow("Day brightness", d.dayBrightnessPercent, "%", 5) { d = d.copy(dayBrightnessPercent = it) }
                                IntRow("Night brightness", d.nightBrightness, "%", 5) { d = d.copy(nightBrightness = it) }
                            }
                            Group(
                                "Quiet hours",
                                footer = (if (d.blankDuringQuietHours) "The screen goes black during quiet hours. Tap once to wake it."
                                else "The screen dims to night brightness during quiet hours.") +
                                    " Days are the nights quiet hours start on, so Friday covers early Saturday." +
                                    (if (d.quietWeekendSeparate) " Weekend hours cover Friday and Saturday nights, or Saturday and Sunday for daytime hours." else ""),
                            ) {
                                val hourText = { h: Int -> "%02d:00".format(h) }
                                ChoiceRow("Starts", d.nightDimStartHour, (0..23).toList(), hourText) { d = d.copy(nightDimStartHour = it) }
                                ChoiceRow("Ends", d.nightDimEndHour, (0..23).toList(), hourText) { d = d.copy(nightDimEndHour = it) }
                                DaysRow("On", d.quietDays) { d = d.copy(quietDays = it) }
                                ToggleRow("Different at the weekend", d.quietWeekendSeparate) { d = d.copy(quietWeekendSeparate = it) }
                                if (d.quietWeekendSeparate) {
                                    ChoiceRow("Weekend starts", d.quietWeekendStartHour, (0..23).toList(), hourText) { d = d.copy(quietWeekendStartHour = it) }
                                    ChoiceRow("Weekend ends", d.quietWeekendEndHour, (0..23).toList(), hourText) { d = d.copy(quietWeekendEndHour = it) }
                                }
                                ToggleRow("Turn screen off", d.blankDuringQuietHours) { d = d.copy(blankDuringQuietHours = it) }
                            }
                            Group("Off hours", footer = "The screen is completely off. The top button wakes it for a minute, and a lit room keeps it on.") {
                                val hourText = { h: Int -> "%02d:00".format(h) }
                                ToggleRow("Screen off at set hours", d.offHours) { d = d.copy(offHours = it) }
                                if (d.offHours) {
                                    ChoiceRow("From", d.offStartHour, (0..23).toList(), hourText) { d = d.copy(offStartHour = it) }
                                    ChoiceRow("Until", d.offEndHour, (0..23).toList(), hourText) { d = d.copy(offEndHour = it) }
                                }
                            }
                            Group(
                                "Room light",
                                footer = "Uses the light sensor above the screen. In the dark, a tap wakes the screen until the timer runs out again.",
                            ) {
                                ToggleRow("Dim with room light", d.ambientDim) { d = d.copy(ambientDim = it) }
                                ToggleRow("Lit room overrides night and off hours", d.litRoomOverridesNight) { d = d.copy(litRoomOverridesNight = it) }
                                ToggleRow("Screen off in the dark", d.darkScreenOff) { d = d.copy(darkScreenOff = it) }
                                if (d.darkScreenOff) IntRow("Off after", d.darkScreenOffMinutes, "min") { d = d.copy(darkScreenOffMinutes = it) }
                                if (d.ambientDim || d.darkScreenOff || d.litRoomOverridesNight) {
                                    InfoRow("Room now", roomLux?.let { if (it < 10f) "%.1f lux".format(it) else "${it.toInt()} lux" } ?: "No reading yet")
                                    IntRow("Dark below", d.darkLux, "lux") { d = d.copy(darkLux = it) }
                                    IntRow("Full brightness from", d.fullLux, "lux", 5) { d = d.copy(fullLux = it) }
                                }
                            }
                            Group("Camera cover", footer = "The night look and brightness, at any hour. Alarms keep their own brightness.") {
                                ToggleRow("Dim while the cover is closed", d.cameraCoverDims) { d = d.copy(cameraCoverDims = it) }
                            }
                            Group(
                                "When someone is here",
                                footer = "The camera looks for a person and turns the screen to full brightness, then back to your usual level when they leave. It is off at night, " +
                                    "while muted, with the screen off or the cover closed. Pictures are never saved or sent.",
                            ) {
                                ToggleRow("Full brightness", d.presenceBright) { d = d.copy(presenceBright = it) }
                                if (d.presenceBright) {
                                    IntRow("Nobody here after", d.presenceHoldMinutes, "min") { d = d.copy(presenceHoldMinutes = it) }
                                    InfoRow("Now", when (someoneHere) { true -> "Person detected"; false -> "Nobody seen"; null -> "Camera off" })
                                }
                            }
                            Group("When idle", footer = "0 turns a timer off.") {
                                IntRow("Dim after", d.inactivityDimMinutes, "min") { d = d.copy(inactivityDimMinutes = it) }
                                IntRow("Screen off after", d.screenTimeoutMinutes, "min") { d = d.copy(screenTimeoutMinutes = it) }
                            }
                            Group("Clock") {
                                ToggleRow("24-hour time", d.clock24h) { d = d.copy(clock24h = it) }
                                ToggleRow("Show seconds", d.clockShowSeconds) { d = d.copy(clockShowSeconds = it) }
                                ToggleRow("Leading zero", d.clockLeadingZero) { d = d.copy(clockLeadingZero = it) }
                                ChoiceRow("Style", d.clockStyle, ClockStyle.entries, { it.label }) { d = d.copy(clockStyle = it) }
                                if (d.clockStyle == ClockStyle.PLAIN) {
                                    ToggleRow("Bold", d.clockBold) { d = d.copy(clockBold = it) }
                                    ChoiceRow("Font", d.clockFont, ClockFont.entries, { it.name.lowercase().replaceFirstChar(Char::uppercase) }) { d = d.copy(clockFont = it) }
                                }
                                TextRow("Colour", clockColorHex, placeholder = "Theme (hex RRGGBB)") { clockColorHex = it }
                                ToggleRow("Show glucose", d.clockShowGlucose) { d = d.copy(clockShowGlucose = it) }
                            }
                            Group("Background", footer = "Choose the picture in the PC companion.") {
                                ChoiceRow("Background", d.clockBackdrop, ClockBackdrop.entries, ::backdropLabel) { d = d.copy(clockBackdrop = it) }
                                if (d.clockBackdrop != ClockBackdrop.NONE) BACKGROUND_PAGES.forEach { (page, name) ->
                                    ToggleRow("$name page", page in d.backgroundPages) { d = d.withBackground(page, it) }
                                }
                            }
                            Group("Seasonal touches", footer = "Behind the clock during the day: blossom, leaves, snow, and something for the days in between. Birthdays get confetti.") {
                                ChoiceRow("Show", d.seasonalTouches, SeasonalTouches.entries, { it.label }) { d = d.copy(seasonalTouches = it) }
                                if (d.seasonalTouches != SeasonalTouches.OFF) TextRow("Birthdays", d.birthdays, placeholder = "Alex 14 Mar, Sam 2 Nov") { d = d.copy(birthdays = it) }
                            }
                            Group("Interface") {
                                ToggleRow("Animations", d.animationsEnabled) { d = d.copy(animationsEnabled = it) }
                            }
                        }
                        SettingsPage.GLUCOSE -> {
                            Group(
                                null,
                                footer = when {
                                    d.glucoseEnabled && settings.glucoseEnabled -> null
                                    !d.glucoseEnabled -> "Off: no readings, and no glucose alarms at all."
                                    settings.lluEmailPresent -> "Save to turn it back on with the same login and alarm levels."
                                    else -> "Save to start setup: it asks for the LibreLinkUp login and your alarm levels."
                                },
                            ) {
                                ToggleRow("Glucose readings and alarms", d.glucoseEnabled) { on ->
                                    if (on || !settings.glucoseEnabled) d = d.copy(glucoseEnabled = on) else confirm = Confirm.DISABLE_GLUCOSE
                                }
                            }
                            if (d.glucoseEnabled && settings.glucoseEnabled) {
                            Group("Targets") {
                                ChoiceRow("Units", d.units, GlucoseUnit.entries, {
                                    if (it == GlucoseUnit.MMOL) "mmol/L" else "mg/dL"
                                }) { newUnits ->
                                    // Keep what the user has typed, converted to the new unit.
                                    fun convert(text: String, stored: Int): String =
                                        typedThreshold(text, stored, d.units)?.let { formatGlucose(it.toDouble(), newUnits) } ?: text
                                    urgentLow = convert(urgentLow, settings.urgentLowMgDl)
                                    low = convert(low, settings.lowMgDl)
                                    high = convert(high, settings.highMgDl)
                                    d = d.copy(units = newUnits)
                                }
                                NumberRow("Urgent low", urgentLow, unitLabel, KeyboardType.Decimal) { urgentLow = it }
                                NumberRow("Low", low, unitLabel, KeyboardType.Decimal) { low = it }
                                NumberRow("High", high, unitLabel, KeyboardType.Decimal) { high = it }
                            }
                            Group(
                                "LibreLinkUp",
                                footer = "Use a separate follower account, not the sensor wearer's own login.",
                            ) {
                                InfoRow("Account", if (settings.lluEmailPresent) "Saved" else "Not set")
                                TextRow("Email", lluEmail, placeholder = "follower@example.com", keyboard = KeyboardType.Email) { lluEmail = it }
                                TextRow("Password", lluPassword, placeholder = "••••••••", password = true) { lluPassword = it }
                                ActionRow("Save login", enabled = lluEmail.contains('@') && lluPassword.isNotBlank()) {
                                    onSaveLluCredentials(lluEmail.trim(), lluPassword)
                                    lluPassword = ""
                                }
                                if (onTestConnection != null) {
                                    ActionRow("Test connection", enabled = settings.lluEmailPresent, trailing = connResult) {
                                        connResult = "Testing…"
                                        onTestConnection { connResult = it }
                                    }
                                }
                                TextRow("Patient ID", d.lluPatientId, placeholder = "First connection") { d = d.copy(lluPatientId = it) }
                            }
                            Group("Advanced") {
                                IntRow("Stale after", d.staleMinutes, "min") { d = d.copy(staleMinutes = it) }
                                IntRow("Hysteresis", d.hysteresisMgDl, "mg/dL") { d = d.copy(hysteresisMgDl = it) }
                                IntRow("Check every", d.pollIntervalSeconds, "sec", 15) { d = d.copy(pollIntervalSeconds = it) }
                                IntRow("Keep history", d.historyRetentionDays, "days") { d = d.copy(historyRetentionDays = it) }
                            }
                            }
                            Group(null) {
                                if (onClearHistory != null) {
                                    ActionRow("Clear glucose history", destructive = true) { confirm = Confirm.CLEAR_HISTORY }
                                }
                                ActionRow("Delete stored credentials", destructive = true) { confirm = Confirm.DELETE_CREDENTIALS }
                            }
                        }
                        SettingsPage.ALARMS -> {
                            Group("Alarms", footer = when {
                                !settings.glucoseEnabled -> "Glucose is off, so no alarms sound. Turn it on under Glucose."
                                d.alarmEnabled && !d.alarmNoData -> "If readings stop, no alarm sounds: only the warning on the screen shows it."
                                else -> null
                            }) {
                                ToggleRow("Glucose alarms", d.alarmEnabled) { on ->
                                    if (on) d = d.copy(alarmEnabled = true) else confirm = Confirm.DISABLE_ALARMS
                                }
                                if (d.alarmEnabled) {
                                    ToggleRow("High alarm", d.alarmHigh) { d = d.copy(alarmHigh = it) }
                                    ToggleRow("No-data alarm", d.alarmNoData) { on ->
                                        if (on) d = d.copy(alarmNoData = true) else confirm = Confirm.DISABLE_NO_DATA
                                    }
                                }
                            }
                            Group(
                                "When alarms sound",
                                footer = when (d.alarmHoursMode) {
                                    AlarmHoursMode.ALL_DAY -> "Alarms can sound at any time."
                                    AlarmHoursMode.OUTSIDE_QUIET -> "During quiet hours (Display) low, high and no-data alarms stay quiet. Urgent low always sounds."
                                    AlarmHoursMode.SET_HOURS -> "Outside these hours low, high and no-data alarms stay quiet. Urgent low always sounds." +
                                        (if (d.alarmWeekendSeparate) " Weekend hours cover Friday and Saturday nights, or Saturday and Sunday for daytime hours." else "")
                                },
                            ) {
                                ChoiceRow("Alarms sound", d.alarmHoursMode, AlarmHoursMode.entries, { it.label }) { d = d.withAlarmHoursMode(it) }
                                if (d.alarmHoursMode == AlarmHoursMode.SET_HOURS) {
                                    val hourText = { h: Int -> "%02d:00".format(h) }
                                    ChoiceRow("From", d.alarmFromHour, (0..23).toList(), hourText) { d = d.copy(alarmFromHour = it) }
                                    ChoiceRow("Until", d.alarmToHour, (0..23).toList(), hourText) { d = d.copy(alarmToHour = it) }
                                    ToggleRow("Different at the weekend", d.alarmWeekendSeparate) { d = d.copy(alarmWeekendSeparate = it) }
                                    if (d.alarmWeekendSeparate) {
                                        ChoiceRow("Weekend from", d.alarmWeekendFromHour, (0..23).toList(), hourText) { d = d.copy(alarmWeekendFromHour = it) }
                                        ChoiceRow("Weekend until", d.alarmWeekendToHour, (0..23).toList(), hourText) { d = d.copy(alarmWeekendToHour = it) }
                                    }
                                }
                            }
                            Group(
                                "Mute button",
                                footer = "The button on top of the Show mutes alarms (except urgent low), dims the screen and puts a red frame round it. Press again, or tap the Muted label, to unmute. With glucose off, it turns the screen off and on.",
                            ) {
                                ChoiceRow("Mute lasts", d.muteHours, MUTE_HOUR_CHOICES, ::muteLengthLabel) { d = d.copy(muteHours = it) }
                                IntRow("Brightness while muted", d.mutedBrightnessPercent, "%", 5) { d = d.copy(mutedBrightnessPercent = it) }
                            }
                            Group(
                                "Only when my phone is in the room",
                                footer = "Low, high and no-data alarms pause when the phone is out of Bluetooth range " +
                                    "(about 10 m) for two checks in a row. Checking less often saves phone battery. Urgent low always sounds. Pair the phone in Android settings first.",
                            ) {
                                val paired = remember { pairedDevices(context) }
                                ChoiceRow(
                                    "Phone",
                                    d.alarmPhoneBluetooth,
                                    listOf("") + paired.keys.filter { it != d.alarmPhoneBluetooth } + listOfNotNull(d.alarmPhoneBluetooth.takeIf { it.isNotEmpty() }),
                                    { mac -> if (mac.isEmpty()) "Off (always alarm)" else paired[mac] ?: mac },
                                ) { d = d.copy(alarmPhoneBluetooth = it) }
                                if (d.alarmPhoneBluetooth.isNotEmpty()) IntRow("Check every", d.alarmPhoneCheckSeconds, "sec", 30) { d = d.copy(alarmPhoneCheckSeconds = it) }
                                if (phoneStatus != null && settings.alarmPhoneBluetooth.isNotBlank()) InfoRow("Status", phoneStatus)
                            }
                            Group("Sound and screen", footer = "The alarm loops until dismissed. With Start at full volume off, it begins at a fifth of the volume and builds up over a minute.") {
                                IntRow("Volume", d.alarmVolumePercent, "%", 5) { d = d.copy(alarmVolumePercent = it) }
                                if (onTestAlarm != null) HoldToHearRow { held ->
                                    if (held) AlarmController.test(AlarmType.LOW, d.alarmVolumePercent, showScreen = false, sound = d.alarmSounds[AlarmType.LOW] ?: BUILT_IN_SOUND) else AlarmController.stopTest()
                                }
                                ToggleRow("Start at full volume", d.alarmStartFull) { d = d.copy(alarmStartFull = it) }
                                IntRow("Screen brightness", d.alarmBrightnessPercent, "%", 5) { d = d.copy(alarmBrightnessPercent = it) }
                                IntRow("Snooze", d.alarmSnoozeMinutes, "min") { d = d.copy(alarmSnoozeMinutes = it) }
                            }
                            var soundFiles by remember { mutableStateOf(alarmSoundFiles(context)) }
                            val soundScope = rememberCoroutineScope()
                            val addSounds = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
                                soundScope.launch {
                                    val results = withContext(Dispatchers.IO) { uris.map { addAlarmSound(context, it) } }
                                    soundFiles = alarmSoundFiles(context)
                                    val problem = results.firstNotNullOfOrNull { it.exceptionOrNull() }
                                    val added = results.count { it.isSuccess }
                                    if (uris.isNotEmpty()) Toast.makeText(
                                        context,
                                        problem?.let { it.message ?: "Couldn't add that sound" } ?: if (added == 1) "1 sound added" else "$added sounds added",
                                        Toast.LENGTH_LONG,
                                    ).show()
                                }
                            }
                            Group("Alarm sounds", footer = "Test plays 10 seconds with the sound and volume chosen here, saved or not. " +
                                "If a sound can't play, the HomeDeck beep sounds instead.") {
                                listOf(AlarmType.URGENT_LOW to "Urgent low", AlarmType.LOW to "Low", AlarmType.HIGH to "High", AlarmType.STALE to "No data")
                                    .forEach { (type, name) ->
                                        val sound = d.alarmSounds[type] ?: BUILT_IN_SOUND
                                        ChoiceRow(name, sound, soundChoices(sound, soundFiles), { soundLabel(it, soundFiles) },
                                            trailing = onTestAlarm?.let { test -> { TestPill(name) { test(type, d.alarmVolumePercent, sound) } } },
                                        ) { d = d.withAlarmSound(type, it) }
                                    }
                                ActionRow("Add sounds…") {
                                    try {
                                        addSounds.launch(arrayOf("audio/*"))
                                    } catch (_: ActivityNotFoundException) {
                                        Toast.makeText(context, "No file picker on this device.", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        }
                        SettingsPage.PANELS -> {
                            Group("Pages", footer = "Quick Controls stays available if you hide every page.") {
                                ToggleRow("Clock", d.clockPage) { d = d.copy(clockPage = it) }
                                ToggleRow("PC", d.pcPage) { d = d.copy(pcPage = it) }
                                ToggleRow("Quick Controls", d.quickPage) { d = d.copy(quickPage = it) }
                                ToggleRow("Glucose", d.glucosePage) { d = d.copy(glucosePage = it) }
                                ToggleRow("Games", d.gamesPage) { d = d.copy(gamesPage = it) }
                                ToggleRow("Game Night Wheel", d.wheelPage) { d = d.copy(wheelPage = it) }
                                ToggleRow("Now playing", d.musicPage) { d = d.copy(musicPage = it) }
                                ToggleRow("NerdoChat", d.nerdoChatPage) { d = d.copy(nerdoChatPage = it) }
                                ToggleRow("Home", d.homePage) { d = d.copy(homePage = it) }
                            }
                            Group("Order", footer = "Left to right. The clock is in the middle until you move a page.") {
                                val shown = pagesShown(d, pcScreen)
                                shown.forEachIndexed { i, page ->
                                    RowShell {
                                        Text(page.label, modifier = Modifier.weight(1f).padding(end = 12.dp))
                                        if (i > 0) Stepper("↑", "Move ${page.label} left") { d = d.copy(pageOrder = swappedPages(d.pageOrder, shown, i - 1)) }
                                        Spacer(Modifier.width(8.dp))
                                        if (i < shown.lastIndex) Stepper("↓", "Move ${page.label} right") { d = d.copy(pageOrder = swappedPages(d.pageOrder, shown, i)) }
                                        else Spacer(Modifier.width(44.dp))
                                    }
                                }
                                if (d.pageOrder.isNotEmpty()) ActionRow("Put the clock back in the middle") { d = d.copy(pageOrder = "") }
                            }
                            Group("Clock appearance") {
                                ChoiceRow("Clock style", d.clockStyle, ClockStyle.entries, { it.label }) { d = d.copy(clockStyle = it) }
                            }
                            Group("Navigation", footer = "0 stays on the current screen.") {
                                ChoiceRow("Start on", d.defaultPanel, Panel.entries, ::panelLabel) { d = d.copy(defaultPanel = it) }
                                IntRow("Return to start after", d.autoReturnMinutes, "min") { d = d.copy(autoReturnMinutes = it) }
                                ToggleRow("Page dots", d.showPageIndicators) { d = d.copy(showPageIndicators = it) }
                            }
                        }
                        SettingsPage.CONNECTIONS -> {
                            if (remember { com.homedeck.admin.RemoteSupport.available(context) }) Group(
                                "Remote support",
                                footer = "Lets whoever set up this Echo Show reach it over Tailscale to help. Off stops Tailscale " +
                                    "completely and frees about 150 MB of memory; turning it on reconnects with the same login.",
                            ) {
                                ToggleRow("Remote support", d.remoteSupport) { d = d.copy(remoteSupport = it) }
                            }
                            Group("Home Assistant") {
                                TextRow("URL", d.haBaseUrl, placeholder = "https://ha.local:8123", keyboard = KeyboardType.Uri) { d = d.copy(haBaseUrl = it) }
                                // An edited address is saved first: the token is only good there.
                                ActionRow("Sign in", trailing = haStatus, enabled = d.haBaseUrl.isNotBlank()) {
                                    if (!dirty || save()) haSigningIn = d.haBaseUrl.trim()
                                }
                                TextRow("Token", haToken, placeholder = "Or paste a long-lived access token", password = true) { haToken = it }
                                ToggleRow("Weather on clock", d.haWeatherEntity.isNotBlank()) { d = d.withClockWeather(it) }
                                TextRow("Weather entity", d.haWeatherEntity, placeholder = "auto, or weather.home") { d = d.copy(haWeatherEntity = it) }
                                ActionRow("Save token", enabled = haToken.isNotBlank()) {
                                    onSaveHaToken(haToken.trim()); haToken = ""
                                }
                            }
                            if (d.haBaseUrl.trim().startsWith("http://", ignoreCase = true)) {
                                Text(
                                    "http:// sends the token unencrypted. Use https:// unless this network is trusted.",
                                    color = MaterialTheme.colorScheme.error,
                                    fontSize = CaptionSize,
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                )
                            }
                            Group("Calendar", footer = "Shows your next event on the clock. Easier to paste in HomeDeck Companion, under Clock. Google: Settings, your calendar, Secret address in iCal format. Outlook: Settings, Shared calendars, Publish, ICS.") {
                                TextRow("Private links", d.calendars, placeholder = "https://…/basic.ics", keyboard = KeyboardType.Uri) { d = d.copy(calendars = it) }
                            }
                            Group("Home page", footer = "Uptime Kuma needs a published status page, not a login.") {
                                ToggleRow("Home page, with Home Assistant and Uptime Kuma", d.homePage) { d = d.copy(homePage = it) }
                                if (d.homePage) {
                                    TextRow("Entities", d.homeEntities, placeholder = "light.desk, climate.home, script.goodnight") { d = d.copy(homeEntities = it) }
                                    TextRow("Groups", d.homeGroups, placeholder = "Office: light.desk; Bedroom: switch.lamp") { d = d.copy(homeGroups = it) }
                                    TextRow("Uptime Kuma", d.kumaUrl, placeholder = "http://host:3001/status/main", keyboard = KeyboardType.Uri) { d = d.copy(kumaUrl = it) }
                                }
                            }
                            if (d.musicPage) Group("Now playing", footer = "Lyrics come from lrclib.net, which sees the artist and title of what you play.") {
                                ToggleRow("Open when music starts", d.musicOpens) { d = d.copy(musicOpens = it) }
                                ToggleRow("Bars that move with the music", d.musicBars) { d = d.copy(musicBars = it) }
                                ToggleRow("Lyrics", d.musicLyrics) { d = d.copy(musicLyrics = it) }
                            }
                            if (d.nerdoChatPage) Group("NerdoChat", footer = "They go to the friends on your game wheel. Invite people in HomeDeck Companion, under Game wheel.") {
                                ToggleRow("Open when a message arrives", d.nerdoChatOpens) { d = d.copy(nerdoChatOpens = it) }
                                ToggleRow("Sounds", d.nerdoChatSounds) { d = d.copy(nerdoChatSounds = it) }
                                ChoiceRow("Your colour", d.nerdoChatColour, NerdoChatColour.entries, { it.label }) { d = d.copy(nerdoChatColour = it) }
                            }
                            Group("PC companion", footer = "Controls whatever is playing on the PC: Spotify, browsers, VLC and more.") {
                                ToggleRow("Media controls on clock", d.clockMediaControls) { d = d.copy(clockMediaControls = it) }
                                ToggleRow("Volume buttons control the PC", d.volumeKeysPc) { d = d.copy(volumeKeysPc = it) }
                                ToggleRow("Games page, left of the PC page", d.gamesPage) { d = d.copy(gamesPage = it) }
                                ToggleRow("Game wheel page, for picking a game with friends", d.wheelPage) { d = d.copy(wheelPage = it) }
                                ToggleRow("Mute button turns off screen and media audio", d.muteScreenControl) { d = d.copy(muteScreenControl = it) }
                                Box(Modifier.padding(16.dp)) { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { pcSettings() } }
                            }
                            Group("Phone app", footer = "Changes these settings and swipes between pages from a phone on the same network.") {
                                Box(Modifier.padding(16.dp)) { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { phoneSettings() } }
                            }
                        }
                        SettingsPage.TOOLS -> {
                            Group("Updates", footer = "By itself, it checks every 6 hours and updates when no alarm is on, glucose isn't close to one and the screen hasn't been touched for 10 minutes. HomeDeck restarts, which takes a few seconds.") {
                                InfoRow("HomeDeck", version)
                                ToggleRow("Update automatically", d.autoUpdate) { d = d.copy(autoUpdate = it) }
                                ActionRow(
                                    if (update.version != null) "Restart to update to ${update.version}" else "Check now",
                                    enabled = !update.busy, trailing = update.message, onClick = onUpdate,
                                )
                            }
                            Group("Configuration", footer = "Export or import settings as JSON. Logins are never exported.") {
                                Box(Modifier.padding(16.dp)) { configuration() }
                            }
                            Group("Diagnostics", footer = "Version, network, polling and alarm status. Reports never include glucose values.") {
                                ActionRow("Open diagnostics", onClick = onOpenDiagnostics)
                            }
                        }
                    }
                }
            }
        }
    }

        confirm?.let { c ->
            AlertDialog(
                onDismissRequest = { confirm = null },
                title = { Text(c.title) },
                text = { Text(c.body) },
                confirmButton = {
                    TextButton(onClick = {
                        when (c) {
                            Confirm.DISABLE_GLUCOSE -> d = d.copy(glucoseEnabled = false)
                            Confirm.DISABLE_ALARMS -> d = d.copy(alarmEnabled = false)
                            Confirm.DISABLE_NO_DATA -> d = d.copy(alarmNoData = false)
                            Confirm.DELETE_CREDENTIALS -> onClearCredentials()
                            Confirm.CLEAR_HISTORY -> onClearHistory?.invoke()
                        }
                        confirm = null
                    }) { Text("Confirm") }
                },
                dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
            )
        }
}

private enum class Confirm(val title: String, val body: String) {
    DISABLE_GLUCOSE(
        "Turn off glucose?",
        "This Echo Show stops reading glucose. No glucose alarms will sound, not even urgent low, until you turn it back on. " +
            "Your login and alarm levels are kept.",
    ),
    DISABLE_ALARMS(
        "Turn off glucose alarms?",
        "No low, high or stale-data alarms will sound until you turn them back on.",
    ),
    DISABLE_NO_DATA(
        "Turn off the no-data alarm?",
        "If readings stop, nothing will sound, and a low can't be noticed until they come back. The screen still shows a warning.",
    ),
    DELETE_CREDENTIALS(
        "Delete stored credentials?",
        "LibreLinkUp and Home Assistant logins are removed from this device.",
    ),
    CLEAR_HISTORY("Clear glucose history?", "Stored readings are deleted. Future polling continues."),
}

internal fun themeLabel(t: ThemeMode) = when (t) {
    ThemeMode.AUTO -> "Auto (quiet hours)"
    ThemeMode.DAY -> "Always day"
    ThemeMode.NIGHT -> "Always night"
}

internal fun backdropLabel(b: ClockBackdrop) = when (b) {
    ClockBackdrop.NONE -> "Off"
    ClockBackdrop.AURORA -> "Aurora"
    ClockBackdrop.STARS -> "Stars"
    ClockBackdrop.PICTURE -> "Your own picture"
}

internal fun panelLabel(p: Panel) = when (p) {
    Panel.CLOCK -> "Clock"
    Panel.GLUCOSE -> "Glucose"
}

// Grouped-list building blocks: a titled card whose rows are split by hairlines.

@Composable
private fun cardColor() = MaterialTheme.colorScheme.onSurface.copy(alpha = .06f)

@Composable
private fun Group(title: String?, footer: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        title?.let {
            Text(
                it.uppercase(),
                fontSize = CaptionSize,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.8.sp,
                color = onSurface.copy(alpha = .55f),
                modifier = Modifier.padding(start = 16.dp),
            )
        }
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(cardColor()),
        ) {
            // Every row draws a hairline on its top edge; shifting up 1px lets the clip hide the first.
            CompositionLocalProvider(LocalDivider provides onSurface.copy(alpha = .08f)) {
                Column(
                    Modifier.layout { m, c ->
                        val p = m.measure(c)
                        layout(p.width, (p.height - 1).coerceAtLeast(0)) { p.place(0, -1) }
                    },
                    content = content,
                )
            }
        }
        footer?.let {
            Text(
                it,
                fontSize = CaptionSize,
                lineHeight = 18.sp,
                color = onSurface.copy(alpha = .55f),
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
}

private val LocalDivider = compositionLocalOf<Color?> { null }

/** Row shell: 56dp min height, 16dp side padding, inset hairline on top. */
@Composable
private fun RowShell(
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    role: Role? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val divider = LocalDivider.current ?: Color.Transparent
    Row(
        modifier = Modifier.fillMaxWidth()
            .heightIn(min = TouchHeight)
            .drawBehind {
                drawLine(divider, Offset(16.dp.toPx(), 0f), Offset(size.width, 0f), 1f)
            }
            .then(if (onClick != null) Modifier.clickable(enabled = enabled, role = role, onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ProvideTextStyle(MaterialTheme.typography.bodyLarge.copy(fontSize = BodySize, lineHeight = 22.sp), ) { content() }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    RowShell(onClick = { onChange(!checked) }, role = Role.Switch) {
        Text(label, modifier = Modifier.weight(1f).padding(end = 12.dp))
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** Seven day toggles, Monday first, over a bit mask (bit 0 Monday). */
@Composable
private fun DaysRow(label: String, days: Int, onChange: (Int) -> Unit) {
    RowShell {
        Text(label, modifier = Modifier.weight(1f).padding(end = 12.dp))
        val locale = LocalConfiguration.current.locales[0]
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DayOfWeek.entries.forEach { day ->
                val on = quietDayOn(days, day)
                val name = day.getDisplayName(TextStyle.FULL, locale)
                Box(
                    Modifier.size(40.dp).clip(CircleShape)
                        .background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = .08f))
                        .toggleable(value = on, role = Role.Checkbox) { onChange(days xor (1 shl (day.value - 1))) }
                        .semantics { contentDescription = name },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(name.take(1), fontWeight = FontWeight.SemiBold,
                        color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface.copy(alpha = .6f))
                }
            }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    RowShell {
        Text(label, modifier = Modifier.weight(1f).padding(end = 12.dp))
        Text(
            value,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f),
        )
    }
}

@Composable
private fun ActionRow(
    label: String,
    enabled: Boolean = true,
    destructive: Boolean = false,
    trailing: String? = null,
    onClick: () -> Unit,
) {
    val color = when {
        destructive -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.primary
    }
    RowShell(onClick = onClick, enabled = enabled, role = Role.Button) {
        Text(label, color = if (enabled) color else color.copy(alpha = .38f), modifier = Modifier.weight(1f))
        trailing?.let {
            Text(it, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f))
        }
    }
}

@Composable
private fun <T> ChoiceRow(
    label: String,
    value: T,
    options: List<T>,
    text: (T) -> String,
    trailing: (@Composable () -> Unit)? = null,
    onSelect: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val muted = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f)
    RowShell(onClick = { open = true }, role = Role.DropdownList) {
        Text(label, modifier = Modifier.weight(1f).padding(end = 12.dp))
        Box {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text(value), color = muted)
                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = muted, modifier = Modifier.size(20.dp))
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 300.dp)) {
                options.forEach { o ->
                    DropdownMenuItem(
                        text = { Text(text(o), fontSize = BodySize) },
                        trailingIcon = if (o == value) ({ Icon(Icons.Filled.Check, contentDescription = null) }) else null,
                        onClick = { onSelect(o); open = false },
                    )
                }
            }
        }
        trailing?.invoke()
    }
}

/** Compact right-aligned field for short values, with an optional unit after it. */
@Composable
private fun NumberRow(
    label: String,
    value: String,
    suffix: String,
    keyboard: KeyboardType = KeyboardType.Number,
    stepBy: Int = 1,
    onChange: (String) -> Unit,
) {
    RowShell {
        Text(label, modifier = Modifier.weight(1f).padding(end = 12.dp))
        // Steppers so a value can be nudged without the keyboard; typing still works.
        Stepper("−", "Decrease $label") { onChange(step(value, -1, stepBy)) }
        InlineField(value, onChange, Modifier.width(84.dp).padding(horizontal = 6.dp), keyboard = keyboard, align = TextAlign.End)
        Stepper("+", "Increase $label") { onChange(step(value, 1, stepBy)) }
        // Fixed unit column so every field lines up down the page, with or without a unit.
        Text(
            suffix,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f),
            modifier = Modifier.padding(start = 10.dp).width(60.dp),
        )
    }
}

/** Plays an alarm test, beside the row's own choice. */
@Composable
private fun TestPill(name: String, onClick: () -> Unit) {
    Box(
        Modifier.padding(start = 12.dp).heightIn(min = 44.dp).clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = .1f))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Test $name alarm" }
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) { Text("Test") }
}

/** Plays while held (sound only, at most 10 seconds), so the volume can be judged before saving. */
@Composable
private fun HoldToHearRow(onHold: (Boolean) -> Unit) {
    var held by remember { mutableStateOf(false) }
    RowShell {
        Text("Hear this volume", modifier = Modifier.weight(1f).padding(end = 12.dp))
        Box(
            Modifier.clip(RoundedCornerShape(50))
                .background(if (held) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = .1f))
                .pointerInput(Unit) {
                    detectTapGestures(onPress = {
                        held = true
                        onHold(true)
                        tryAwaitRelease()
                        held = false
                        onHold(false)
                    })
                }
                .padding(horizontal = 18.dp, vertical = 10.dp),
        ) {
            Text(
                if (held) "Playing…" else "Hold to hear",
                color = if (held) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

/** Adds [dir] steps to a typed number: tenths when it has a decimal point, otherwise [by]. Never below 0. */
internal fun step(value: String, dir: Int, by: Int): String {
    val v = value.trim().toDoubleOrNull() ?: return value
    if ('.' in value) return "%.1f".format(java.util.Locale.ROOT, (v + dir * 0.1).coerceAtLeast(0.0))
    // Snaps to the step: 47 goes up to 50 and down to 45.
    val n = if (dir > 0) kotlin.math.floor(v / by) + 1 else kotlin.math.ceil(v / by) - 1
    return (n * by).toInt().coerceAtLeast(0).toString()
}

@Composable
private fun Stepper(symbol: String, description: String, onClick: () -> Unit) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    Box(
        Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(onSurface.copy(alpha = .07f))
            .clickable(role = Role.Button, onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(symbol, fontSize = 22.sp, color = onSurface) }
}

/** [NumberRow] for a whole number; an empty field is -1, which validation rejects. */
@Composable
private fun IntRow(label: String, value: Int, suffix: String, stepBy: Int = 1, onChange: (Int) -> Unit) =
    NumberRow(label, if (value < 0) "" else value.toString(), suffix, stepBy = stepBy) { onChange(it.toIntOrNull() ?: -1) }

/** Label on the left, free text on the right taking the remaining width. */
@Composable
private fun TextRow(
    label: String,
    value: String,
    placeholder: String,
    keyboard: KeyboardType = KeyboardType.Text,
    password: Boolean = false,
    onChange: (String) -> Unit,
) {
    RowShell {
        Text(label, modifier = Modifier.width(120.dp).padding(end = 12.dp))
        InlineField(value, onChange, Modifier.weight(1f), placeholder, keyboard, password)
    }
}

@Composable
private fun InlineField(
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier,
    placeholder: String = "",
    keyboard: KeyboardType = KeyboardType.Text,
    password: Boolean = false,
    align: TextAlign = TextAlign.Start,
) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    val style = MaterialTheme.typography.bodyLarge.copy(color = onSurface, textAlign = align, fontSize = BodySize)
    // The caller owns the text: the field's state follows [value], and typing is reported through [onChange].
    val state = rememberTextFieldState(value)
    val latest by rememberUpdatedState(value)
    val report by rememberUpdatedState(onChange)
    LaunchedEffect(value) { if (state.text.toString() != value) state.setTextAndPlaceCursorAtEnd(value) }
    LaunchedEffect(state) { snapshotFlow { state.text.toString() }.collect { if (it != latest) report(it) } }
    val cursor = SolidColor(MaterialTheme.colorScheme.primary)
    val decorator = TextFieldDecorator { inner ->
        Box(
            Modifier.clip(RoundedCornerShape(10.dp))
                .background(onSurface.copy(alpha = .07f))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            contentAlignment = if (align == TextAlign.End) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            if (state.text.isEmpty()) Text(placeholder, style = style.copy(color = onSurface.copy(alpha = .35f)))
            inner()
        }
    }
    if (password) {
        BasicSecureTextField(state, modifier, textStyle = style, cursorBrush = cursor, decorator = decorator)
    } else {
        BasicTextField(
            state,
            modifier,
            textStyle = style,
            keyboardOptions = KeyboardOptions(keyboardType = keyboard),
            lineLimits = TextFieldLineLimits.SingleLine,
            cursorBrush = cursor,
            decorator = decorator,
        )
    }
}

// Shared with OnboardingScreen.

@Composable
internal fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TouchHeight)
            .clickable { onChange(!checked) },
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.padding(end = 8.dp))
        // Tap target is the whole row, so the switch itself takes no separate handler.
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
internal fun BigButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = TouchHeight),
    ) { Text(text) }
}

@Composable
internal fun NumField(label: String, value: String, keyboard: KeyboardType, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        modifier = Modifier.fillMaxWidth(),
    )
}
