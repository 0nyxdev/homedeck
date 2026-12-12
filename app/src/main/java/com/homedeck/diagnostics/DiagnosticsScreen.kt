package com.homedeck.diagnostics

import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.homedeck.alarm.AlarmController
import com.homedeck.glucose.GlucoseState
import com.homedeck.glucose.PollHealth
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** Device facts read from Android APIs. Pre-formatted so [diagnosticRows] stays pure. */
data class DeviceFacts(
    val appVersion: String = "unknown",
    val device: String = "unknown",
    val android: String = "unknown",
    val abi: String = "unknown",
    val screen: String = "unknown",
    val network: String = "unknown",
    val battery: String = "unknown",
    val memory: String = "unknown",
    val appHeap: String = "unknown",
)

/** Label/value rows for the screen and the copied report. Never includes glucose values. */
internal fun diagnosticRows(
    facts: DeviceFacts,
    glucose: GlucoseState,
    poll: PollHealth,
    alarm: AlarmController.Status,
    processStartMillis: Long,
    nowMillis: Long,
): List<Pair<String, String>> {
    val lastPoll = when {
        glucose.authRequired -> "authentication required"
        glucose.notConfigured -> "not configured"
        glucose.error != null -> "failed: ${glucose.error}"
        glucose.lastSuccessMillis != null -> "ok"
        else -> "no attempt yet"
    }
    return listOf(
        "App version" to facts.appVersion,
        "Device" to facts.device,
        "Android" to facts.android,
        "ABI" to facts.abi,
        "Screen" to facts.screen,
        "App uptime" to durationText(nowMillis - processStartMillis) + (if (glucose.demo) " (demo mode)" else ""),
        "Network" to facts.network,
        "Battery" to facts.battery,
        "Memory" to facts.memory,
        "App heap" to facts.appHeap,
        "Last successful request" to (glucose.lastSuccessMillis?.let { durationText(nowMillis - it) + " ago" } ?: "never"),
        "Last poll result" to lastPoll,
        "Last new measurement received" to (glucose.lastNewReadingMillis?.let { durationText(nowMillis - it) + " ago" } ?: "unknown"),
        "Monitoring warning" to (alarm.display.monitoringIssue?.title ?: "none"),
        "Consecutive failures" to poll.consecutiveFailures.toString(),
        "Next poll" to (poll.nextAttemptAtMillis?.let { "in " + durationText(it - nowMillis) } ?: "not scheduled"),
        "Start refused by OS" to poll.startRefused.toString(),
        "Reading age" to (glucose.ageMinutes(nowMillis)?.let { "$it min" } ?: "no reading"),
        "Alarms active" to alarm.state.active.joinToString().ifEmpty { "none" },
        "Alarm sounding" to (alarm.sounding?.name ?: "silent"),
        "Alarms acknowledged" to alarm.state.acknowledged.joinToString().ifEmpty { "none" },
        "Alarm playback failed" to alarm.playbackFailed.toString(),
        "Alarm audio muted" to alarm.audioMuted.toString(),
    )
}

/** Plain-text report for pasting into a support message. Redacted as a whole before it is returned. */
internal fun diagnosticsReport(rows: List<Pair<String, String>>, logLines: List<String>): String =
    DiagLog.redact(
        buildString {
            rows.forEach { (k, v) -> append(k).append(": ").append(v).append('\n') }
            append("--- log (last ").append(logLines.size).append(") ---\n")
            logLines.forEach { append(it).append('\n') }
        },
    )

internal fun durationText(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return when {
        s < 120 -> "${s}s"
        s < 7200 -> "${s / 60}m"
        s < 172800 -> "${s / 3600}h"
        else -> "${s / 86400}d"
    }
}

/** Shows diagnostics. Callers pass the state they already collect; device facts are read here. */
@Composable
fun DiagnosticsScreen(
    glucose: GlucoseState,
    poll: PollHealth,
    alarm: AlarmController.Status,
    processStartMillis: Long,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val window = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current.density
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(5_000)
            now = System.currentTimeMillis()
        }
    }
    val rows = remember(now, glucose, poll, alarm) {
        val facts = readDeviceFacts(context, (window.width / density).roundToInt(), (window.height / density).roundToInt(), density)
        diagnosticRows(facts, glucose, poll, alarm, processStartMillis, now)
    }
    Column(modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onBack, modifier = Modifier.heightIn(min = 56.dp)) { Text("Back") }
            Text("Diagnostics", style = MaterialTheme.typography.headlineSmall)
        }
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(top = 8.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            rows.forEach { (label, value) ->
                Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
                    Text(label, Modifier.padding(end = 8.dp), style = MaterialTheme.typography.bodyMedium)
                    Text(value, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Button(
                onClick = {
                    val report = diagnosticsReport(rows, DiagLog.lines() + MonitoringAudit(context).lines())
                    context.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("HomeDeck diagnostics", report))
                },
                modifier = Modifier.heightIn(min = 56.dp),
            ) { Text("Copy report") }
        }
    }
}

private fun readDeviceFacts(context: Context, widthDp: Int, heightDp: Int, density: Float): DeviceFacts {
    val rt = Runtime.getRuntime()
    return DeviceFacts(
        appVersion = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
            .getOrNull() ?: "unknown",
        device = "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})",
        android = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
        abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown",
        screen = "${widthDp}x${heightDp} dp, density $density",
        network = networkText(context),
        battery = batteryText(context),
        memory = memoryText(context),
        appHeap = "${(rt.totalMemory() - rt.freeMemory()) shr 20} MB used, ${rt.maxMemory() shr 20} MB max",
    )
}

private fun networkText(context: Context): String = runCatching {
    val cm = context.getSystemService(ConnectivityManager::class.java)
    val net = cm.activeNetwork ?: return@runCatching "offline"
    val caps = cm.getNetworkCapabilities(net) ?: return@runCatching "unknown"
    val transport = when {
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
        else -> "other"
    }
    if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) "$transport, internet ok"
    else "$transport, no internet"
}.getOrDefault("unknown")

private fun batteryText(context: Context): String = runCatching {
    val i = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        ?: return@runCatching "unknown"
    val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
    val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
    val pct = if (level >= 0 && scale > 0) "${level * 100 / scale}%" else "unknown"
    "$pct, ${if (charging) "charging" else "on battery"}"
}.getOrDefault("unknown")

private fun memoryText(context: Context): String = runCatching {
    val am = context.getSystemService(ActivityManager::class.java)
    val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
    "${mi.availMem shr 20} MB free of ${mi.totalMem shr 20} MB" + if (mi.lowMemory) " (low)" else ""
}.getOrDefault("unknown")
