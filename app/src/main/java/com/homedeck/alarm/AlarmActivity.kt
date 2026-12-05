package com.homedeck.alarm

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** Full-screen alarm overlay, launched by the AlarmController notification. */
class AlarmActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AlarmController.init(applicationContext)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply { screenBrightness = 1f }

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val status by AlarmController.status.collectAsState()
                AlarmScreen(
                    status = status,
                    onSnooze = { AlarmController.snooze(it) },
                    onDismiss = { AlarmController.acknowledge(it) },
                    onFinished = { finish() },
                )
            }
        }
    }

    companion object {
        const val EXTRA_TYPE = "alarm_type"
    }
}

@Composable
private fun AlarmScreen(
    status: AlarmController.Status,
    onSnooze: (AlarmType) -> Unit,
    onDismiss: (AlarmType) -> Unit,
    onFinished: () -> Unit,
) {
    val type = status.sounding
    // Nothing sounding any more (dismissed, snoozed or resolved): close the overlay.
    LaunchedEffect(type) { if (type == null) onFinished() }
    if (type == null) return

    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1_000)
        }
    }

    val background = when (type) {
        AlarmType.URGENT_LOW -> Color(0xFFB00020)
        AlarmType.LOW, AlarmType.HIGH -> Color(0xFF7A4B00)
        AlarmType.STALE -> Color(0xFF3D3D3D)
    }
    val reading = status.reading

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(background)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = AlarmController.titleFor(type),
            color = Color.White,
            fontSize = 40.sp,
            fontWeight = FontWeight.Black,
        )

        if (reading != null && type != AlarmType.STALE) {
            Text(
                text = "${reading.mgdl} mg/dL",
                color = Color.White,
                fontSize = 120.sp,
                fontWeight = FontWeight.Black,
            )
            Text(
                text = "%.1f mmol/L  |  %s".format(
                    GlucoseUnits.mgdlToMmol(reading.mgdl),
                    ageText(now - reading.timestampMillis),
                ),
                color = Color.White,
                fontSize = 26.sp,
            )
        } else {
            Text(
                text = if (reading == null) "No glucose reading received" else "Last reading ${ageText(now - reading.timestampMillis)}",
                color = Color.White,
                fontSize = 40.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        if (status.playbackFailed) {
            Text(
                text = "Alarm sound could not play. Check device sound settings.",
                color = Color.Yellow,
                fontSize = 22.sp,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            OutlinedButton(
                onClick = { onSnooze(type) },
                modifier = Modifier.weight(1f).height(96.dp),
            ) { Text("Snooze", fontSize = 28.sp) }
            Button(
                onClick = { onDismiss(type) },
                modifier = Modifier.weight(1f).height(96.dp),
            ) { Text("Dismiss", fontSize = 28.sp) }
        }
    }
}

private fun ageText(ageMillis: Long): String {
    val minutes = (ageMillis / 60_000).coerceAtLeast(0)
    return if (minutes == 0L) "just now" else "$minutes min ago"
}
