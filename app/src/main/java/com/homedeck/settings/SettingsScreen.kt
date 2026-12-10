package com.homedeck.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings as AndroidSettings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp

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
fun SettingsScreen(
    settings: Settings,
    onSave: (Settings) -> Unit,
    onSaveLluCredentials: (email: String, password: String) -> Unit,
    onSaveHaToken: (token: String) -> Unit,
    onClearCredentials: () -> Unit,
    onBack: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    /** Export/import controls, shown under Configuration. */
    configuration: @Composable () -> Unit = {},
    /** PC Spotify pairing controls, shown under Connections. */
    pcSpotify: @Composable () -> Unit = {},
    modifier: Modifier = Modifier,
    onTestAlarm: (() -> Unit)? = null,
    /** Reports a connection-test result message. The caller performs the fetch. */
    onTestConnection: ((report: (String) -> Unit) -> Unit)? = null,
    onClearHistory: (() -> Unit)? = null,
    /** "Seen 2 min ago" / "Away" for the saved phone address, or null. */
    phoneStatus: String? = null,
) {
    val context = LocalContext.current
    var units by remember(settings) { mutableStateOf(settings.units) }
    var urgentLow by remember(settings) { mutableStateOf(mgdlToDisplay(settings.urgentLowMgDl, settings.units)) }
    var low by remember(settings) { mutableStateOf(mgdlToDisplay(settings.lowMgDl, settings.units)) }
    var high by remember(settings) { mutableStateOf(mgdlToDisplay(settings.highMgDl, settings.units)) }
    var clock24 by remember(settings) { mutableStateOf(settings.clock24h) }
    var clockSeconds by remember(settings) { mutableStateOf(settings.clockShowSeconds) }
    var clockLeadingZero by remember(settings) { mutableStateOf(settings.clockLeadingZero) }
    var clockBold by remember(settings) { mutableStateOf(settings.clockBold) }
    var clockFont by remember(settings) { mutableStateOf(settings.clockFont) }
    var clockColorHex by remember(settings) { mutableStateOf(settings.clockColorRgb?.let { "%06X".format(it) } ?: "") }
    var clockGlucose by remember(settings) { mutableStateOf(settings.clockShowGlucose) }
    var clockMedia by remember(settings) { mutableStateOf(settings.clockMediaControls) }
    var pageIndicators by remember(settings) { mutableStateOf(settings.showPageIndicators) }
    var animations by remember(settings) { mutableStateOf(settings.animationsEnabled) }
    var themeMode by remember(settings) { mutableStateOf(settings.themeMode) }
    var nightStyle by remember(settings) { mutableStateOf(settings.nightStyle) }
    var webEnabled by remember(settings) { mutableStateOf(settings.webEnabled) }
    var webPort by remember(settings) { mutableStateOf(settings.webPort.toString()) }
    var webToken by remember(settings) { mutableStateOf(settings.webToken) }
    var defaultPanel by remember(settings) { mutableStateOf(settings.defaultPanel) }
    var enabledPanels by remember(settings) { mutableStateOf(settings.enabledPanels) }
    var panelOrder by remember(settings) { mutableStateOf(settings.panelOrder) }
    var startLast by remember(settings) { mutableStateOf(settings.startOnLastPanel) }
    var autoReturn by remember(settings) { mutableStateOf(settings.autoReturnMinutes.toString()) }
    var alarmOn by remember(settings) { mutableStateOf(settings.alarmEnabled) }
    var dataLossNotify by remember(settings) { mutableStateOf(settings.dataLossNotifications) }
    var stale by remember(settings) { mutableStateOf(settings.staleMinutes.toString()) }
    var hysteresis by remember(settings) { mutableStateOf(settings.hysteresisMgDl.toString()) }
    var snooze by remember(settings) { mutableStateOf(settings.alarmSnoozeMinutes.toString()) }
    var repeat by remember(settings) { mutableStateOf(settings.alarmRepeatMinutes.toString()) }
    var alarmVolume by remember(settings) { mutableStateOf(settings.alarmVolumePercent.toString()) }
    var nightStart by remember(settings) { mutableStateOf(settings.nightDimStartHour.toString()) }
    var nightEnd by remember(settings) { mutableStateOf(settings.nightDimEndHour.toString()) }
    var nightBright by remember(settings) { mutableStateOf(settings.nightBrightness.toString()) }
    var dayBright by remember(settings) { mutableStateOf(settings.dayBrightnessPercent.toString()) }
    var alarmBright by remember(settings) { mutableStateOf(settings.alarmBrightnessPercent.toString()) }
    var inactivityDim by remember(settings) { mutableStateOf(settings.inactivityDimMinutes.toString()) }
    var screenTimeout by remember(settings) { mutableStateOf(settings.screenTimeoutMinutes.toString()) }
    var quietHoursBlank by remember(settings) { mutableStateOf(settings.blankDuringQuietHours) }
    var poll by remember(settings) { mutableStateOf(settings.pollIntervalSeconds.toString()) }
    var history by remember(settings) { mutableStateOf(settings.historyRetentionDays.toString()) }
    var haUrl by remember(settings) { mutableStateOf(settings.haBaseUrl) }
    var phoneBluetooth by remember(settings) { mutableStateOf(settings.alarmPhoneBluetooth) }
    var phoneCheck by remember(settings) { mutableStateOf(settings.alarmPhoneCheckMinutes.toString()) }
    var lluPatient by remember(settings) { mutableStateOf(settings.lluPatientId) }
    var error by remember { mutableStateOf<String?>(null) }
    var connResult by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Confirm?>(null) }

    var lluEmail by remember { mutableStateOf("") }
    var lluPassword by remember { mutableStateOf("") }
    var haToken by remember { mutableStateOf("") }

    val unitLabel = if (units == GlucoseUnit.MMOL) "mmol/L" else "mg/dL"

    var page by rememberSaveable { mutableStateOf(SettingsPage.DISPLAY) }

    fun draft(): Settings {
        val u = units
        return settings.copy(
            units = u,
            urgentLowMgDl = displayToMgdl(urgentLow, u) ?: -1,
            lowMgDl = displayToMgdl(low, u) ?: -1,
            highMgDl = displayToMgdl(high, u) ?: -1,
            staleMinutes = stale.toIntOrNull() ?: -1,
            hysteresisMgDl = hysteresis.toIntOrNull() ?: -1,
            pollIntervalSeconds = poll.toIntOrNull() ?: -1,
            historyRetentionDays = history.toIntOrNull() ?: -1,
            lluPatientId = lluPatient.trim(),
            haBaseUrl = haUrl.trim(),
            alarmPhoneBluetooth = phoneBluetooth.trim(),
            alarmPhoneCheckMinutes = phoneCheck.toIntOrNull() ?: -1,
            clock24h = clock24,
            clockShowSeconds = clockSeconds,
            clockLeadingZero = clockLeadingZero,
            clockBold = clockBold,
            clockFont = clockFont,
            clockColorRgb = clockColorHex.trim().takeIf { it.isNotEmpty() }
                ?.let { it.removePrefix("#").toIntOrNull(16) ?: -1 },
            clockShowGlucose = clockGlucose,
            clockMediaControls = clockMedia,
            showPageIndicators = pageIndicators,
            animationsEnabled = animations,
            themeMode = themeMode,
            nightStyle = nightStyle,
            webEnabled = webEnabled,
            webPort = webPort.toIntOrNull() ?: -1,
            webToken = webToken,
            defaultPanel = defaultPanel,
            enabledPanels = enabledPanels,
            panelOrder = panelOrder,
            startOnLastPanel = startLast,
            autoReturnMinutes = autoReturn.toIntOrNull() ?: -1,
            alarmEnabled = alarmOn,
            dataLossNotifications = dataLossNotify,
            nightDimStartHour = nightStart.toIntOrNull() ?: -1,
            nightDimEndHour = nightEnd.toIntOrNull() ?: -1,
            nightBrightness = nightBright.toIntOrNull() ?: -1,
            dayBrightnessPercent = dayBright.toIntOrNull() ?: -1,
            alarmBrightnessPercent = alarmBright.toIntOrNull() ?: -1,
            inactivityDimMinutes = inactivityDim.toIntOrNull() ?: -1,
            screenTimeoutMinutes = screenTimeout.toIntOrNull() ?: -1,
            blankDuringQuietHours = quietHoursBlank,
            alarmSnoozeMinutes = snooze.toIntOrNull() ?: -1,
            alarmRepeatMinutes = repeat.toIntOrNull() ?: -1,
            alarmVolumePercent = alarmVolume.toIntOrNull() ?: -1,
        )
    }
    // Compare against the untouched form, not [settings]: unit rounding (mmol/L) would otherwise read as a change.
    val initial = remember(settings) { draft() }
    val dirty = draft() != initial
    val muted = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f)

    Column(modifier = modifier.fillMaxSize().padding(start = 12.dp, end = 24.dp, top = 8.dp)) {
        // Header: back, title, overflow, save. Save is only live when something changed.
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) {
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
                onClick = {
                    val d = draft()
                    error = d.validationError()
                    if (error == null) onSave(d)
                },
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
                SettingsPage.entries.forEach { item ->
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
                                ChoiceRow("Theme", themeMode, ThemeMode.entries, { themeLabel(it) }) { themeMode = it }
                                ChoiceRow("Night look", nightStyle, NightStyle.entries, {
                                    if (it == NightStyle.RED) "Red" else "Dimmed colour"
                                }) { nightStyle = it }
                                NumberRow("Day brightness", dayBright, "%") { dayBright = it }
                                NumberRow("Night brightness", nightBright, "%") { nightBright = it }
                            }
                            Group(
                                "Quiet hours",
                                footer = if (quietHoursBlank) "The screen goes black during quiet hours. Tap once to wake it."
                                else "The screen dims to night brightness during quiet hours.",
                            ) {
                                val hours = (0..23).map { it.toString() }
                                val hourText = { h: String -> h.toIntOrNull()?.let { "%02d:00".format(it) } ?: h }
                                ChoiceRow("Starts", nightStart, hours, hourText) { nightStart = it }
                                ChoiceRow("Ends", nightEnd, hours, hourText) { nightEnd = it }
                                ToggleRow("Turn screen off", quietHoursBlank) { quietHoursBlank = it }
                            }
                            Group("When idle", footer = "0 turns a timer off.") {
                                NumberRow("Dim after", inactivityDim, "min") { inactivityDim = it }
                                NumberRow("Screen off after", screenTimeout, "min") { screenTimeout = it }
                            }
                            Group("Clock") {
                                ToggleRow("24-hour time", clock24) { clock24 = it }
                                ToggleRow("Show seconds", clockSeconds) { clockSeconds = it }
                                ToggleRow("Leading zero", clockLeadingZero) { clockLeadingZero = it }
                                ToggleRow("Bold", clockBold) { clockBold = it }
                                ChoiceRow("Font", clockFont, ClockFont.entries, { it.name.lowercase().replaceFirstChar(Char::uppercase) }) { clockFont = it }
                                TextRow("Colour", clockColorHex, placeholder = "Theme (hex RRGGBB)") { clockColorHex = it }
                                ToggleRow("Show glucose", clockGlucose) { clockGlucose = it }
                            }
                            Group("Interface") {
                                ToggleRow("Page dots", pageIndicators) { pageIndicators = it }
                                ToggleRow("Animations", animations) { animations = it }
                            }
                        }
                        SettingsPage.GLUCOSE -> {
                            Group("Targets") {
                                ChoiceRow("Units", units, GlucoseUnit.entries, {
                                    if (it == GlucoseUnit.MMOL) "mmol/L" else "mg/dL"
                                }) { newUnits ->
                                    // Keep what the user has typed, converted to the new unit.
                                    fun convert(text: String): String =
                                        displayToMgdl(text, units)?.let { mgdlToDisplay(it, newUnits) } ?: text
                                    urgentLow = convert(urgentLow); low = convert(low); high = convert(high)
                                    units = newUnits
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
                                TextRow("Patient ID", lluPatient, placeholder = "First connection") { lluPatient = it }
                            }
                            Group("Advanced") {
                                NumberRow("Stale after", stale, "min") { stale = it }
                                NumberRow("Hysteresis", hysteresis, "mg/dL") { hysteresis = it }
                                NumberRow("Check every", poll, "sec") { poll = it }
                                NumberRow("Keep history", history, "days") { history = it }
                            }
                            Group(null) {
                                if (onClearHistory != null) {
                                    ActionRow("Clear glucose history", destructive = true) { confirm = Confirm.CLEAR_HISTORY }
                                }
                                ActionRow("Delete stored credentials", destructive = true) { confirm = Confirm.DELETE_CREDENTIALS }
                            }
                        }
                        SettingsPage.ALARMS -> {
                            Group("Alarms") {
                                ToggleRow("Glucose alarms", alarmOn) { on ->
                                    if (on) alarmOn = true else confirm = Confirm.DISABLE_ALARMS
                                }
                                ToggleRow("Notify when data stops", dataLossNotify) { dataLossNotify = it }
                            }
                            Group(
                                "Only when my phone is in the room",
                                footer = "Low, high and no-data alarms pause after the phone has been out of Bluetooth range " +
                                    "(about 10 m) for 20 minutes. Checking less often saves phone battery. Urgent low always sounds. Pair the phone in Android settings first.",
                            ) {
                                val paired = remember { com.homedeck.alarm.pairedDevices(context) }
                                ChoiceRow(
                                    "Phone",
                                    phoneBluetooth,
                                    listOf("") + paired.keys.filter { it != phoneBluetooth } + listOfNotNull(phoneBluetooth.takeIf { it.isNotEmpty() }),
                                    { mac -> if (mac.isEmpty()) "Off (always alarm)" else paired[mac] ?: mac },
                                ) { phoneBluetooth = it }
                                if (phoneBluetooth.isNotEmpty()) NumberRow("Check every", phoneCheck, "min") { phoneCheck = it }
                                if (phoneStatus != null && settings.alarmPhoneBluetooth.isNotBlank()) InfoRow("Status", phoneStatus)
                            }
                            Group("Sound and screen", footer = "Repeat 0 keeps the alarm looping until dismissed.") {
                                NumberRow("Volume", alarmVolume, "%") { alarmVolume = it }
                                NumberRow("Screen brightness", alarmBright, "%") { alarmBright = it }
                                NumberRow("Snooze", snooze, "min") { snooze = it }
                                NumberRow("Repeat every", repeat, "min") { repeat = it }
                            }
                            if (onTestAlarm != null) {
                                Group(null) { ActionRow("Test alarm", onClick = onTestAlarm) }
                            }
                        }
                        SettingsPage.PANELS -> {
                            Group("Screens") {
                                Panel.entries.filter { it != Panel.DECK }.forEach { panel ->
                                    ToggleRow(panelLabel(panel), panel in enabledPanels) { on ->
                                        enabledPanels = if (on) enabledPanels + panel else enabledPanels - panel
                                    }
                                }
                            }
                            Group("Navigation", footer = "0 stays on the current screen.") {
                                ChoiceRow("Start on", defaultPanel, Panel.entries.filter { it != Panel.DECK }, ::panelLabel) { defaultPanel = it }
                                ChoiceRow("Order", panelOrder, PANEL_ORDERS, { o -> o.joinToString(" · ", transform = ::panelLabel) }) { panelOrder = it }
                                ToggleRow("Reopen last screen", startLast) { startLast = it }
                                NumberRow("Return to start after", autoReturn, "min") { autoReturn = it }
                            }
                        }
                        SettingsPage.CONNECTIONS -> {
                            Group(
                                "Web dashboard",
                                footer = "Use from a browser on your home network. Plain HTTP, so never forward this port to the internet.",
                            ) {
                                ToggleRow("Enable web dashboard", webEnabled) { on ->
                                    webEnabled = on
                                    if (on && webToken.isEmpty()) webToken = com.homedeck.web.newAccessCode()
                                }
                                if (webEnabled) {
                                    NumberRow("Port", webPort, "") { webPort = it }
                                    val ip = com.homedeck.web.localIpv4(LocalContext.current)
                                    InfoRow("Address", "http://${ip ?: "device-ip"}:$webPort")
                                    InfoRow("Access code", webToken, mono = true)
                                    ActionRow("New code", trailing = "signs out browsers") { webToken = com.homedeck.web.newAccessCode() }
                                }
                            }
                            Group("Home Assistant") {
                                TextRow("URL", haUrl, placeholder = "https://ha.local:8123", keyboard = KeyboardType.Uri) { haUrl = it }
                                TextRow("Token", haToken, placeholder = "Long-lived access token", password = true) { haToken = it }
                                ActionRow("Save token", enabled = haToken.isNotBlank()) {
                                    onSaveHaToken(haToken.trim()); haToken = ""
                                }
                            }
                            if (haUrl.trim().startsWith("http://", ignoreCase = true)) {
                                Text(
                                    "http:// sends the token unencrypted. Use https:// unless this network is trusted.",
                                    color = MaterialTheme.colorScheme.error,
                                    fontSize = CaptionSize,
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                )
                            }
                            Group("PC companion", footer = "Controls whatever is playing on the PC: Spotify, browsers, VLC and more.") {
                                ToggleRow("Media controls on clock", clockMedia) { clockMedia = it }
                                Box(Modifier.padding(16.dp)) { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { pcSpotify() } }
                            }
                        }
                        SettingsPage.TOOLS -> {
                            Group("Configuration", footer = "Export or import settings and deck buttons as JSON. Logins are never exported.") {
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
                            Confirm.DISABLE_ALARMS -> alarmOn = false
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
    DISABLE_ALARMS(
        "Turn off glucose alarms?",
        "No low, high or stale-data alarms will sound until you turn them back on.",
    ),
    DELETE_CREDENTIALS(
        "Delete stored credentials?",
        "LibreLinkUp and Home Assistant logins are removed from this device.",
    ),
    CLEAR_HISTORY("Clear glucose history?", "Stored readings are deleted. Future polling continues."),
}

/** Panel orders offered by the order control, cycled in turn. */
private val PANEL_ORDERS: List<List<Panel>> = listOf(
    listOf(Panel.CLOCK, Panel.GLUCOSE, Panel.DECK),
    listOf(Panel.CLOCK, Panel.DECK, Panel.GLUCOSE),
    listOf(Panel.GLUCOSE, Panel.CLOCK, Panel.DECK),
    listOf(Panel.GLUCOSE, Panel.DECK, Panel.CLOCK),
    listOf(Panel.DECK, Panel.CLOCK, Panel.GLUCOSE),
    listOf(Panel.DECK, Panel.GLUCOSE, Panel.CLOCK),
)

private fun themeLabel(t: ThemeMode) = when (t) {
    ThemeMode.AUTO -> "Auto (quiet hours)"
    ThemeMode.DAY -> "Always day"
    ThemeMode.NIGHT -> "Always night"
}

private fun panelLabel(p: Panel) = when (p) {
    Panel.CLOCK -> "Clock"
    Panel.GLUCOSE -> "Glucose"
    Panel.DECK -> "Deck"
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

@Composable
private fun InfoRow(label: String, value: String, mono: Boolean = false) {
    RowShell {
        Text(label, modifier = Modifier.weight(1f).padding(end = 12.dp))
        Text(
            value,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (mono) 1f else .6f),
            fontFamily = if (mono) FontFamily.Monospace else null,
            letterSpacing = if (mono) 2.sp else 0.sp,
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
private fun <T> ChoiceRow(label: String, value: T, options: List<T>, text: (T) -> String, onSelect: (T) -> Unit) {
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
    }
}

/** Compact right-aligned field for short values, with an optional unit after it. */
@Composable
private fun NumberRow(
    label: String,
    value: String,
    suffix: String,
    keyboard: KeyboardType = KeyboardType.Number,
    onChange: (String) -> Unit,
) {
    RowShell {
        Text(label, modifier = Modifier.weight(1f).padding(end = 12.dp))
        InlineField(value, onChange, Modifier.width(84.dp), keyboard = keyboard, align = TextAlign.End)
        // Fixed unit column so every field lines up down the page, with or without a unit.
        Text(
            suffix,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f),
            modifier = Modifier.padding(start = 10.dp).width(60.dp),
        )
    }
}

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
    BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        textStyle = style,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else keyboard),
        modifier = modifier,
        decorationBox = { inner ->
            Box(
                Modifier.clip(RoundedCornerShape(10.dp))
                    .background(onSurface.copy(alpha = .07f))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                contentAlignment = if (align == TextAlign.End) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                if (value.isEmpty()) Text(placeholder, style = style.copy(color = onSurface.copy(alpha = .35f)))
                inner()
            }
        },
    )
}

// Shared with OnboardingScreen.

@Composable
internal fun Section(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 10.dp),
    )
}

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
internal fun CycleRow(label: String, value: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = TouchHeight),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.padding(end = 8.dp))
        OutlinedButton(onClick = onClick, modifier = Modifier.heightIn(min = TouchHeight)) { Text(value) }
    }
}

@Composable
internal fun BigButton(
    text: String,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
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
