package com.homedeck.alarm

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.text.style.TextAlign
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
        window.attributes = window.attributes.apply {
            screenBrightness = AlarmController.status.value.display.brightness
        }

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

/** Colour is the at-a-glance cue per type; the screen itself stays black to limit glare in a dark room. */
internal fun colorFor(type: AlarmType): Color = when (type) {
    AlarmType.URGENT_LOW -> Color(0xFFFF1744)
    AlarmType.LOW -> Color(0xFFFF9100)
    AlarmType.HIGH -> Color(0xFFFFEA00)
    AlarmType.STALE -> Color(0xFFB0BEC5)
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

    val accent = colorFor(type)
    val display = status.display
    val reading = status.reading
    val showReading = type != AlarmType.STALE

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = AlarmController.titleFor(type),
            color = Color.Black,
            fontSize = 44.sp,
            fontWeight = FontWeight.Black,
            maxLines = 2,
            modifier = Modifier
                .fillMaxWidth()
                .background(accent)
                .padding(vertical = 12.dp),
            textAlign = TextAlign.Center,
        )

        if (reading != null && showReading) {
            val mmol = display.mmol
            val big = if (mmol) "%.1f".format(GlucoseUnits.mgdlToMmol(reading.mgdl)) else reading.mgdl.toString()
            Text(
                text = big,
                color = accent,
                fontSize = if (mmol) 120.sp else 160.sp,
                fontWeight = FontWeight.Black,
                maxLines = 1,
            )
            Text(
                text = if (mmol) "mmol/L" else "mg/dL",
                color = Color.White,
                fontSize = 36.sp,
                fontWeight = FontWeight.Bold,
            )
            display.trend?.let {
                Text(text = it, color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold)
            }
            Text(
                text = ageText(now - reading.timestampMillis),
                color = Color.White,
                fontSize = 30.sp,
            )
        } else {
            Text(
                text = if (reading == null) "No glucose reading received" else "Last reading ${ageText(now - reading.timestampMillis)}",
                color = Color.White,
                fontSize = 36.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
        }

        if (status.playbackFailed) {
            Text(
                text = "Alarm sound could not play. Check device sound settings.",
                color = Color.Yellow,
                fontSize = 22.sp,
                textAlign = TextAlign.Center,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            OutlinedButton(
                onClick = { onSnooze(type) },
                modifier = Modifier.weight(1f).height(120.dp),
                border = BorderStroke(3.dp, Color.White),
            ) { Text("Snooze", fontSize = 36.sp, fontWeight = FontWeight.Bold, color = Color.White) }
            Button(
                onClick = { onDismiss(type) },
                modifier = Modifier.weight(1f).height(120.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
            ) { Text("Dismiss", fontSize = 36.sp, fontWeight = FontWeight.Black) }
        }
    }
}

private fun ageText(ageMillis: Long): String {
    val minutes = (ageMillis / 60_000).coerceAtLeast(0)
    return if (minutes == 0L) "just now" else "$minutes min ago"
}
