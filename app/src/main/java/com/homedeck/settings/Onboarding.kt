package com.homedeck.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.homedeck.glucose.GlucoseUnit
import com.homedeck.glucose.formatGlucose

private enum class OnboardingStep { CHOICE, FOLLOWER, LOGIN, THRESHOLDS, ALARM, FINISH }

/**
 * First-run wizard. Offers glucose, which can be skipped (Settings turns it on later), then walks through the LibreLinkUp follower account, saves its login,
 * requires explicit confirmation of alarm thresholds, offers an alarm test, then calls
 * [onDone] with settings where [Settings.onboardingComplete] is true. The caller persists them.
 *
 * Optional callbacks show their control only when provided.
 */
@Composable
fun OnboardingScreen(
    settings: Settings,
    onDone: (Settings) -> Unit,
    modifier: Modifier = Modifier,
    onSaveLluCredentials: (email: String, password: String) -> Unit = { _, _ -> },
    /** Reports a connection-test result message. The caller performs the fetch. */
    onTestConnection: ((report: (String) -> Unit) -> Unit)? = null,
    onTestAlarm: (() -> Unit)? = null,
) {
    var confirmSkip by remember { mutableStateOf(false) }
    var stepIndex by rememberSaveable { mutableIntStateOf(0) }
    val step = OnboardingStep.entries[stepIndex.coerceIn(0, OnboardingStep.entries.size - 1)]

    var units by remember { mutableStateOf(settings.units) }
    var urgentLow by remember { mutableStateOf(formatGlucose(settings.urgentLowMgDl.toDouble(), settings.units)) }
    var low by remember { mutableStateOf(formatGlucose(settings.lowMgDl.toDouble(), settings.units)) }
    var high by remember { mutableStateOf(formatGlucose(settings.highMgDl.toDouble(), settings.units)) }
    var thresholdsConfirmed by remember { mutableStateOf(false) }

    var email by remember { mutableStateOf("") }
    val password = rememberTextFieldState()
    var loginSaved by remember { mutableStateOf(settings.lluEmailPresent) }
    var connResult by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    val unitLabel = if (units == GlucoseUnit.MMOL) "mmol/L" else "mg/dL"

    // Without a network the login can't be checked and nothing works; get that done first. The answers
    // above survive, so a dropped connection mid-setup comes back to the same step.
    val online by rememberOnline()
    if (!online) {
        WifiFirst(modifier)
        return
    }

    // Threshold check on the parsed values, so the Next button and Finish agree.
    val draftLow = displayToMgdl(urgentLow, units) ?: -1
    val draftMid = displayToMgdl(low, units) ?: -1
    val draftHigh = displayToMgdl(high, units) ?: -1
    val thresholdError = thresholdsError(draftLow, draftMid, draftHigh)

    if (confirmSkip) {
        AlertDialog(
            onDismissRequest = { confirmSkip = false },
            title = { Text("Skip glucose?") },
            text = {
                Text("This Echo Show won't show readings or sound any glucose alarms. " +
                    "You can turn it on later in Settings › Glucose, here or in HomeDeck Companion.")
            },
            confirmButton = {
                TextButton(onClick = { onDone(settings.copy(onboardingComplete = true, glucoseEnabled = false)) }) { Text("Skip glucose") }
            },
            dismissButton = { TextButton(onClick = { confirmSkip = false }) { Text("Go back") } },
        )
    }

    Column(
        modifier = modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Step content scrolls; the Back/Next bar below stays pinned so it is never below the fold.
        Column(
            // Each step starts at its top: the warnings are there.
            modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(key(step) { rememberScrollState() }),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "Setup ${stepIndex + 1} of ${OnboardingStep.entries.size}",
                style = MaterialTheme.typography.labelLarge,
            )

            when (step) {
                OnboardingStep.CHOICE -> {
                    Text("Set up glucose?", style = MaterialTheme.typography.headlineSmall)
                    Text("HomeDeck can show readings from a FreeStyle Libre sensor and sound glucose alarms, using the LibreLinkUp app's sharing.")
                    Text("Don't need it? Skip it and use the clock, PC controls and the rest. You can turn it on later in Settings.")
                }

                OnboardingStep.FOLLOWER -> {
                    Text("Glucose follower account", style = MaterialTheme.typography.headlineSmall)
                    // First, so it is on screen without scrolling.
                    Text(
                        "HomeDeck is unofficial and is not a medical device. It does not replace the Libre " +
                            "app or any alarm from a medical device.",
                        color = MaterialTheme.colorScheme.error,
                    )
                    Text(
                        "HomeDeck reads glucose through a LibreLinkUp follower account. It is a separate login " +
                            "that someone else invites, so it never touches the sensor or the phone app.",
                    )
                    Text("To invite the follower: the person wearing the sensor opens the FreeStyle LibreLink app, " +
                        "goes to the sharing or connected-people screen, and invites this email address.")
                    Text("Accept the invite in the LibreLinkUp app, and accept its terms there if asked. " +
                        "HomeDeck cannot accept terms for you.")
                }

                OnboardingStep.LOGIN -> {
                    Text("Follower login", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        if (loginSaved) "A login is already saved. Enter a new one to replace it."
                        else "Enter the follower's email and password. You can change them later in Settings.",
                    )
                    OutlinedTextField(
                        value = email, onValueChange = { email = it }, singleLine = true,
                        label = { Text("Email") }, modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedSecureTextField(
                        state = password,
                        label = { Text("Password") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    BigButton("Save login", enabled = email.contains('@') && password.text.isNotBlank()) {
                        onSaveLluCredentials(email.trim(), password.text.toString())
                        password.clearText()
                        loginSaved = true
                        connResult = null
                    }
                    if (onTestConnection != null) {
                        BigButton("Test connection", enabled = loginSaved) {
                            connResult = "Testing..."
                            onTestConnection { connResult = it }
                        }
                        connResult?.let { Text(it) }
                        if (!loginWorks(connResult)) Text("Save the login and test it to go on.", color = MaterialTheme.colorScheme.error)
                    }
                }

                OnboardingStep.THRESHOLDS -> {
                    Text("Alarm thresholds", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "These values are placeholders, not advice. Set them with your care team before you rely on alarms.",
                        color = MaterialTheme.colorScheme.error,
                    )
                    SwitchRow("Use mmol/L (off = mg/dL)", units == GlucoseUnit.MMOL) { mmol ->
                        val newUnits = if (mmol) GlucoseUnit.MMOL else GlucoseUnit.MG_DL
                        fun convert(text: String): String =
                            displayToMgdl(text, units)?.let { formatGlucose(it.toDouble(), newUnits) } ?: text
                        urgentLow = convert(urgentLow); low = convert(low); high = convert(high)
                        units = newUnits
                        thresholdsConfirmed = false
                    }
                    NumField("Urgent low ($unitLabel)", urgentLow, KeyboardType.Decimal) {
                        urgentLow = it; thresholdsConfirmed = false
                    }
                    NumField("Low ($unitLabel)", low, KeyboardType.Decimal) { low = it; thresholdsConfirmed = false }
                    NumField("High ($unitLabel)", high, KeyboardType.Decimal) { high = it; thresholdsConfirmed = false }
                    thresholdError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    SwitchRow("I have confirmed these thresholds with my care team", thresholdsConfirmed) {
                        thresholdsConfirmed = it
                    }
                }

                OnboardingStep.ALARM -> {
                    Text("Test the alarm", style = MaterialTheme.typography.headlineSmall)
                    Text("Play the alarm. You should hear it and see it on screen. Alarms use their own volume " +
                        "(Settings › Alarms › Volume), not the device volume buttons.")
                    if (onTestAlarm != null) {
                        BigButton("Play test alarm", modifier = Modifier.fillMaxWidth(), onClick = onTestAlarm)
                    } else {
                        Text("Alarm test is not available in this build.")
                    }
                }

                OnboardingStep.FINISH -> {
                    Text("Confirm setup", style = MaterialTheme.typography.headlineSmall)
                    Text("Glucose units: $unitLabel. Low ${low.ifBlank { "-" }}, high ${high.ifBlank { "-" }}, " +
                        "urgent low ${urgentLow.ifBlank { "-" }}.")
                    Text(if (loginSaved) "Follower login: saved." else "Follower login: not saved. Add it in Settings.")
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            }

        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = { stepIndex-- },
                enabled = stepIndex > 0,
                modifier = Modifier.heightIn(min = 56.dp),
            ) { Text("Back") }

            if (step == OnboardingStep.CHOICE) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = { confirmSkip = true }, modifier = Modifier.heightIn(min = 56.dp)) { Text("Skip") }
                    BigButton("Set up glucose") { stepIndex++ }
                }
            } else if (step != OnboardingStep.FINISH) {
                val canNext = when (step) {
                    OnboardingStep.THRESHOLDS -> thresholdsConfirmed && thresholdError == null
                    OnboardingStep.LOGIN -> onTestConnection == null || loginWorks(connResult)
                    else -> true
                }
                BigButton("Next", enabled = canNext) {
                    error = null
                    stepIndex++
                }
            } else {
                BigButton("Finish") {
                    val done = settings.copy(
                        onboardingComplete = true,
                        units = units,
                        urgentLowMgDl = draftLow,
                        lowMgDl = draftMid,
                        highMgDl = draftHigh,
                    )
                    error = done.validationError()
                    if (error == null) onDone(done)
                }
            }
        }
    }
}

/** The test in [HomeDeckApp.testConnections] passed: LibreLinkUp logged in (or demo mode, which has no login). */
internal fun loginWorks(report: String?) =
    report != null && (report.startsWith("LibreLinkUp: connected") || report.startsWith("LibreLinkUp: demo mode"))

/** True while a real (non-VPN) network with internet is up. Tailscale's VPN alone doesn't count. */
@Composable
private fun rememberOnline(): State<Boolean> {
    val context = LocalContext.current
    return produceState(initialValue = true) {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val up = mutableSetOf<Network>()
        @Suppress("DEPRECATION")
        value = cm.allNetworks.any { n ->
            cm.getNetworkCapabilities(n)?.let {
                it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            } == true
        }
        // The default request excludes VPNs.
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = synchronized(up) { up += network; value = true }
            override fun onLost(network: Network) = synchronized(up) { up -= network; value = up.isNotEmpty() }
        }
        cm.registerNetworkCallback(NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), callback)
        awaitDispose { cm.unregisterNetworkCallback(callback) }
    }
}

@Composable
private fun WifiFirst(modifier: Modifier) {
    val context = LocalContext.current
    Column(
        modifier = modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Before setup", style = MaterialTheme.typography.labelLarge)
        Text("Connect to Wi-Fi first", style = MaterialTheme.typography.headlineSmall)
        Text(
            "This Echo Show isn't on a network. HomeDeck needs the internet for setup. " +
                "Join your Wi-Fi, then come back with the back arrow: setup carries on by itself.",
        )
        BigButton("Open Wi-Fi settings", modifier = Modifier.fillMaxWidth()) {
            context.startActivity(Intent(android.provider.Settings.ACTION_WIFI_SETTINGS))
        }
    }
}
