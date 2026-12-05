package com.homedeck.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

private val TouchHeight = 56.dp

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
    modifier: Modifier = Modifier,
    onTestAlarm: (() -> Unit)? = null,
    /** Reports a connection-test result message. The caller performs the fetch. */
    onTestConnection: ((report: (String) -> Unit) -> Unit)? = null,
    onClearHistory: (() -> Unit)? = null,
) {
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
    var poll by remember(settings) { mutableStateOf(settings.pollIntervalSeconds.toString()) }
    var history by remember(settings) { mutableStateOf(settings.historyRetentionDays.toString()) }
    var haUrl by remember(settings) { mutableStateOf(settings.haBaseUrl) }
    var lluPatient by remember(settings) { mutableStateOf(settings.lluPatientId) }
    var error by remember { mutableStateOf<String?>(null) }
    var connResult by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Confirm?>(null) }

    var lluEmail by remember { mutableStateOf("") }
    var lluPassword by remember { mutableStateOf("") }
    var haToken by remember { mutableStateOf("") }

    val unitLabel = if (units == GlucoseUnit.MMOL) "mmol/L" else "mg/dL"

    Column(modifier = modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(onClick = onBack, modifier = Modifier.heightIn(min = TouchHeight)) { Text("Back") }
            Text("Settings", style = MaterialTheme.typography.headlineSmall)
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Section("Glucose")
            SwitchRow("Use mmol/L (off = mg/dL)", units == GlucoseUnit.MMOL) { mmol ->
                val newUnits = if (mmol) GlucoseUnit.MMOL else GlucoseUnit.MG_DL
                // Keep what the user has typed, converted to the new unit.
                fun convert(text: String): String =
                    displayToMgdl(text, units)?.let { mgdlToDisplay(it, newUnits) } ?: text
                urgentLow = convert(urgentLow); low = convert(low); high = convert(high)
                units = newUnits
            }
            NumField("Urgent low ($unitLabel)", urgentLow, KeyboardType.Decimal) { urgentLow = it }
            NumField("Low ($unitLabel)", low, KeyboardType.Decimal) { low = it }
            NumField("High ($unitLabel)", high, KeyboardType.Decimal) { high = it }
            NumField("Stale data after (minutes)", stale, KeyboardType.Number) { stale = it }
            NumField("Hysteresis (mg/dL, 0-30)", hysteresis, KeyboardType.Number) { hysteresis = it }
            NumField("Polling interval (seconds, 30-300)", poll, KeyboardType.Number) { poll = it }
            NumField("History kept (days, 1-365)", history, KeyboardType.Number) { history = it }
            if (onClearHistory != null) {
                OutlinedButton(
                    onClick = { confirm = Confirm.CLEAR_HISTORY },
                    modifier = Modifier.fillMaxWidth().heightIn(min = TouchHeight),
                ) { Text("Clear glucose history") }
            }
            NumField("LibreLinkUp patient ID (blank = first connection)", lluPatient, KeyboardType.Text) { lluPatient = it }
            Text(
                "LibreLinkUp follower account" + if (settings.lluEmailPresent) " (saved)" else "",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 6.dp),
            )
            Text(
                "Use a separate follower login. Do not use your own Libre app account.",
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedTextField(
                value = lluEmail, onValueChange = { lluEmail = it }, singleLine = true,
                label = { Text("Email") }, modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = lluPassword, onValueChange = { lluPassword = it }, singleLine = true,
                label = { Text("Password") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            BigButton(
                "Save LibreLinkUp login",
                enabled = lluEmail.contains('@') && lluPassword.isNotBlank(),
            ) {
                onSaveLluCredentials(lluEmail.trim(), lluPassword)
                lluPassword = ""
            }
            if (onTestConnection != null) {
                BigButton("Test connection", enabled = settings.lluEmailPresent) {
                    connResult = "Testing..."
                    onTestConnection { connResult = it }
                }
                connResult?.let { Text(it) }
            }
            OutlinedButton(
                onClick = { confirm = Confirm.DELETE_CREDENTIALS },
                modifier = Modifier.fillMaxWidth().heightIn(min = TouchHeight),
            ) { Text("Delete all stored credentials") }

            Section("Alarms")
            SwitchRow("Glucose alarms enabled", alarmOn) { on ->
                if (on) alarmOn = true else confirm = Confirm.DISABLE_ALARMS
            }
            SwitchRow("Notify when data is lost", dataLossNotify) { dataLossNotify = it }
            NumField("Snooze (minutes, 1-120)", snooze, KeyboardType.Number) { snooze = it }
            NumField("Repeat (minutes, 0 = loop only)", repeat, KeyboardType.Number) { repeat = it }
            NumField("Alarm volume (%)", alarmVolume, KeyboardType.Number) { alarmVolume = it }
            NumField("Alarm screen brightness (%)", alarmBright, KeyboardType.Number) { alarmBright = it }
            if (onTestAlarm != null) {
                OutlinedButton(onClick = onTestAlarm, modifier = Modifier.fillMaxWidth().heightIn(min = TouchHeight)) {
                    Text("Test alarm")
                }
            }

            Section("Display & clock")
            SwitchRow("24-hour clock", clock24) { clock24 = it }
            SwitchRow("Show seconds", clockSeconds) { clockSeconds = it }
            SwitchRow("Leading zero on hours", clockLeadingZero) { clockLeadingZero = it }
            SwitchRow("Bold clock", clockBold) { clockBold = it }
            CycleRow("Clock font", clockFont.name.lowercase()) {
                clockFont = ClockFont.entries[(clockFont.ordinal + 1) % ClockFont.entries.size]
            }
            NumField("Clock colour (hex RRGGBB, blank = theme)", clockColorHex, KeyboardType.Text) { clockColorHex = it }
            SwitchRow("Show glucose on clock", clockGlucose) { clockGlucose = it }
            SwitchRow("Page indicators", pageIndicators) { pageIndicators = it }
            SwitchRow("Animations", animations) { animations = it }
            CycleRow("Theme", themeMode.name.lowercase()) {
                themeMode = ThemeMode.entries[(themeMode.ordinal + 1) % ThemeMode.entries.size]
            }
            NumField("Day brightness (%)", dayBright, KeyboardType.Number) { dayBright = it }
            NumField("Screen timeout (minutes, 0 = never)", screenTimeout, KeyboardType.Number) { screenTimeout = it }

            Section("Night")
            CycleRow("Night style", if (nightStyle == NightStyle.RED) "red" else "dimmed colour") {
                nightStyle = NightStyle.entries[(nightStyle.ordinal + 1) % NightStyle.entries.size]
            }
            NumField("Night brightness (%)", nightBright, KeyboardType.Number) { nightBright = it }
            NumField("Dim starts (hour 0-23)", nightStart, KeyboardType.Number) { nightStart = it }
            NumField("Dim ends (hour 0-23)", nightEnd, KeyboardType.Number) { nightEnd = it }
            NumField("Dim after inactivity (minutes, 0 = off)", inactivityDim, KeyboardType.Number) { inactivityDim = it }

            Section("Web dashboard")
            Text(
                "View glucose, edit settings and press deck buttons from a browser on your home network. " +
                    "Plain HTTP on your LAN only — never forward this port to the internet.",
                style = MaterialTheme.typography.bodySmall,
            )
            SwitchRow("Enable web dashboard", webEnabled) { on ->
                webEnabled = on
                if (on && webToken.isEmpty()) webToken = com.homedeck.web.newAccessCode()
            }
            if (webEnabled) {
                NumField("Port (1024-65535)", webPort, KeyboardType.Number) { webPort = it }
                val ip = com.homedeck.web.localIpv4(androidx.compose.ui.platform.LocalContext.current)
                Text(
                    "Open  http://${ip ?: "<this device's IP>"}:$webPort  and enter the access code:",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(webToken, style = MaterialTheme.typography.headlineMedium, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                OutlinedButton(onClick = { webToken = com.homedeck.web.newAccessCode() }, modifier = Modifier.heightIn(min = TouchHeight)) {
                    Text("New code (signs out browsers)")
                }
                Text("Save to apply.", style = MaterialTheme.typography.bodySmall)
            }

            Section("Home Assistant")
            OutlinedTextField(
                value = haUrl, onValueChange = { haUrl = it }, singleLine = true,
                label = { Text("Base URL (e.g. https://ha.local:8123)") },
                modifier = Modifier.fillMaxWidth(),
            )
            if (haUrl.trim().startsWith("http://", ignoreCase = true)) {
                Text(
                    "Plain http:// sends the token unencrypted. Use https:// unless this is a trusted local network.",
                    color = MaterialTheme.colorScheme.error,
                )
            }
            OutlinedTextField(
                value = haToken, onValueChange = { haToken = it }, singleLine = true,
                label = { Text("Long-lived access token") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            BigButton("Save HA token", enabled = haToken.isNotBlank()) {
                onSaveHaToken(haToken.trim()); haToken = ""
            }

            Section("Deck")
            CycleRow("Default panel", defaultPanel.name.lowercase()) {
                defaultPanel = Panel.entries[(defaultPanel.ordinal + 1) % Panel.entries.size]
            }
            CycleRow("Panel order", panelOrder.joinToString(" > ") { it.name.lowercase() }) {
                val orders = PANEL_ORDERS
                panelOrder = orders[(orders.indexOf(panelOrder) + 1).mod(orders.size)]
            }
            Panel.entries.forEach { panel ->
                SwitchRow("Enable ${panel.name.lowercase()} panel", panel in enabledPanels) { on ->
                    enabledPanels = if (on) enabledPanels + panel else enabledPanels - panel
                }
            }
            SwitchRow("Start on last panel", startLast) { startLast = it }
            NumField("Return to default panel after (minutes, 0 = off)", autoReturn, KeyboardType.Number) { autoReturn = it }

            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            BigButton("Save settings", modifier = Modifier.fillMaxWidth()) {
                val u = units
                val draft = settings.copy(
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
                    clock24h = clock24,
                    clockShowSeconds = clockSeconds,
                    clockLeadingZero = clockLeadingZero,
                    clockBold = clockBold,
                    clockFont = clockFont,
                    clockColorRgb = clockColorHex.trim().takeIf { it.isNotEmpty() }
                        ?.let { it.removePrefix("#").toIntOrNull(16) ?: -1 },
                    clockShowGlucose = clockGlucose,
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
                    alarmSnoozeMinutes = snooze.toIntOrNull() ?: -1,
                    alarmRepeatMinutes = repeat.toIntOrNull() ?: -1,
                    alarmVolumePercent = alarmVolume.toIntOrNull() ?: -1,
                )
                error = draft.validationError()
                if (error == null) onSave(draft)
            }

            Section("Configuration")
            configuration()

            Section("Diagnostics")
            Text(
                "App version, network, poll and alarm status. The copied report never includes glucose values.",
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedButton(onClick = onOpenDiagnostics, modifier = Modifier.fillMaxWidth().heightIn(min = TouchHeight)) {
                Text("Open diagnostics")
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
