package com.homedeck.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

private const val MG_DL_PER_MMOL = 18.0182

private fun Int.toDisplay(units: GlucoseUnit): String =
    if (units == GlucoseUnit.MG_DL) toString()
    else String.format("%.1f", this / MG_DL_PER_MMOL)

private fun String.fromDisplay(units: GlucoseUnit): Double? =
    toDoubleOrNull()?.let { if (units == GlucoseUnit.MG_DL) it else it * MG_DL_PER_MMOL }

/**
 * Settings form. Non-secret values go through [onSave] (validated before calling).
 * Credentials are entered masked and cleared after saving; they are never prefilled.
 */
@Composable
fun SettingsScreen(
    settings: Settings,
    onSave: (Settings) -> Unit,
    onSaveLluCredentials: (email: String, password: String) -> Unit,
    onSaveHaToken: (token: String) -> Unit,
    onClearCredentials: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var units by remember(settings) { mutableStateOf(settings.units) }
    // Threshold text is re-derived from the stored mg/dL whenever the display unit changes.
    var haUrl by remember(settings) { mutableStateOf(settings.haBaseUrl) }
    var clock24 by remember(settings) { mutableStateOf(settings.clock24h) }
    var alarmOn by remember(settings) { mutableStateOf(settings.alarmEnabled) }
    var nightStart by remember(settings) { mutableStateOf(settings.nightDimStartHour.toString()) }
    var nightEnd by remember(settings) { mutableStateOf(settings.nightDimEndHour.toString()) }
    var nightBright by remember(settings) { mutableStateOf(settings.nightBrightness.toString()) }
    var stale by remember(settings) { mutableStateOf(settings.staleMinutes.toString()) }
    var urgentLow by remember(settings, units) { mutableStateOf(settings.urgentLowMgDl.toDisplay(units)) }
    var low by remember(settings, units) { mutableStateOf(settings.lowMgDl.toDisplay(units)) }
    var high by remember(settings, units) { mutableStateOf(settings.highMgDl.toDisplay(units)) }
    var error by remember { mutableStateOf<String?>(null) }

    var lluEmail by remember { mutableStateOf("") }
    var lluPassword by remember { mutableStateOf("") }
    var haToken by remember { mutableStateOf("") }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineSmall)

        SwitchRow("Use mmol/L (off = mg/dL)", units == GlucoseUnit.MMOL) {
            units = if (it) GlucoseUnit.MMOL else GlucoseUnit.MG_DL
        }
        SwitchRow("24-hour clock", clock24) { clock24 = it }
        SwitchRow("Glucose alarms enabled", alarmOn) { alarmOn = it }

        Text("Alarm thresholds (${if (units == GlucoseUnit.MMOL) "mmol/L" else "mg/dL"})")
        NumField("Urgent low", urgentLow, KeyboardType.Decimal) { urgentLow = it }
        NumField("Low", low, KeyboardType.Decimal) { low = it }
        NumField("High", high, KeyboardType.Decimal) { high = it }
        NumField("Stale data after (minutes)", stale, KeyboardType.Number) { stale = it }

        Text("Night dimming")
        NumField("Dim starts (hour 0-23)", nightStart, KeyboardType.Number) { nightStart = it }
        NumField("Dim ends (hour 0-23)", nightEnd, KeyboardType.Number) { nightEnd = it }
        NumField("Night brightness (%)", nightBright, KeyboardType.Number) { nightBright = it }

        Text("Home Assistant")
        OutlinedTextField(
            value = haUrl, onValueChange = { haUrl = it }, singleLine = true,
            label = { Text("Base URL (e.g. https://ha.local:8123)") },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = haToken, onValueChange = { haToken = it }, singleLine = true,
            label = { Text("Long-lived access token") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = { onSaveHaToken(haToken.trim()); haToken = "" },
            enabled = haToken.isNotBlank(),
        ) { Text("Save HA token") }

        Text("LibreLinkUp follower account" + if (settings.lluEmailPresent) " (saved)" else "")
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
        Button(
            onClick = {
                onSaveLluCredentials(lluEmail.trim(), lluPassword)
                lluPassword = ""
            },
            enabled = lluEmail.isNotBlank() && lluPassword.isNotBlank(),
        ) { Text("Save LibreLinkUp login") }

        OutlinedButton(onClick = onClearCredentials) { Text("Delete all stored credentials") }

        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        Button(
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val u = units
                val ul = urgentLow.fromDisplay(u)?.roundToInt()
                val lo = low.fromDisplay(u)?.roundToInt()
                val hi = high.fromDisplay(u)?.roundToInt()
                val ns = nightStart.toIntOrNull()
                val ne = nightEnd.toIntOrNull()
                val nb = nightBright.toIntOrNull()
                val st = stale.toIntOrNull()
                error = when {
                    haUrl.isNotBlank() && !haUrl.trim().startsWith("http") -> "HA URL must start with http:// or https://"
                    ul == null || lo == null || hi == null -> "Thresholds must be numbers"
                    !(ul < lo && lo < hi) -> "Need urgent low < low < high"
                    ns == null || ne == null || ns !in 0..23 || ne !in 0..23 -> "Night hours must be 0-23"
                    nb == null || nb !in 0..100 -> "Night brightness must be 0-100"
                    st == null || st <= 0 -> "Stale minutes must be positive"
                    else -> null
                }
                if (error == null) {
                    onSave(
                        settings.copy(
                            units = u,
                            haBaseUrl = haUrl.trim(),
                            clock24h = clock24,
                            alarmEnabled = alarmOn,
                            nightDimStartHour = ns!!,
                            nightDimEndHour = ne!!,
                            nightBrightness = nb!!,
                            urgentLowMgDl = ul!!,
                            lowMgDl = lo!!,
                            highMgDl = hi!!,
                            staleMinutes = st!!,
                        )
                    )
                }
            },
        ) { Text("Save") }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, modifier = Modifier.padding(top = 12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun NumField(label: String, value: String, keyboard: KeyboardType, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        modifier = Modifier.fillMaxWidth(),
    )
}
