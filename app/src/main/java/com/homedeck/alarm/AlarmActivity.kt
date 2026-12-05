package com.homedeck.alarm

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay

/** Full-screen alarm overlay, launched by the AlarmController notification or a test alarm. */
class AlarmActivity : ComponentActivity() {

    private var testMode by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AlarmController.init(applicationContext)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply {
            screenBrightness = AlarmController.status.value.display.brightness
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        testMode = intent.getBooleanExtra(EXTRA_TEST, false)

        setContent {
            MaterialTheme(colorScheme = darkColorScheme(), typography = com.homedeck.ui.InterTypography) {
                val status by AlarmController.status.collectAsState()
                val test = testMode
                AlarmScreen(
                    status = status,
                    test = test,
                    // A test only ever stops itself; real alarm state is never changed by the test screen.
                    onSnooze = { if (test) AlarmController.stopTest() else AlarmController.snooze(it) },
                    onDismiss = { if (test) AlarmController.stopTest() else AlarmController.acknowledge(it) },
                    onFinished = { finish() },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        testMode = intent.getBooleanExtra(EXTRA_TEST, false)
    }

    override fun onResume() {
        super.onResume()
        AlarmController.setActivityVisible(true)
    }

    override fun onPause() {
        AlarmController.setActivityVisible(false)
        super.onPause()
    }

    companion object {
        const val EXTRA_TYPE = "alarm_type"
        const val EXTRA_TEST = "alarm_test"
    }
}

/** Colour is the at-a-glance cue per type; the screen itself stays black to limit glare in a dark room. */
internal fun colorFor(type: AlarmType): Color = when (type) {
    AlarmType.URGENT_LOW, AlarmType.LOW, AlarmType.HIGH -> Color(0xFFFF3B30) // any glucose alarm is red
    AlarmType.STALE -> Color(0xFFB0BEC5)
}

@Composable
private fun AlarmScreen(
    status: AlarmController.Status,
    test: Boolean,
    onSnooze: (AlarmType) -> Unit,
    onDismiss: (AlarmType) -> Unit,
    onFinished: () -> Unit,
) {
    val type = status.sounding
    // Nothing sounding any more (dismissed, snoozed, resolved or test ended): close the overlay.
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

    // Landscape 960x480: the reading sits beside the buttons so everything fits without scrolling.
    Column(
        modifier = Modifier.fillMaxSize().background(Color.Black),
    ) {
        Text(
            text = if (test) "TEST - ${AlarmController.titleFor(type)}"
                else AlarmController.titleFor(type, display.monitoringIssue),
            color = if (test || type == AlarmType.STALE) Color.Black else Color.White,
            fontSize = 30.sp,
            fontWeight = FontWeight.Black,
            maxLines = 1,
            modifier = Modifier
                .fillMaxWidth()
                .background(if (test) Color(0xFFFFEB3B) else accent)
                .padding(vertical = 6.dp),
            textAlign = TextAlign.Center,
        )

        Row(
            modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                if (reading != null && showReading) {
                    val mmol = display.mmol
                    val big = if (mmol) "%.1f".format(GlucoseUnits.mgdlToMmol(reading.mgdl)) else reading.mgdl.toString()
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = big,
                            color = accent,
                            fontSize = if (mmol) 96.sp else 120.sp,
                            fontWeight = FontWeight.Black,
                            maxLines = 1,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (mmol) "mmol/L" else "mg/dL",
                            color = Color.White,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(bottom = 20.dp),
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (display.trendDirection != null) {
                            com.homedeck.ui.glucose.TrendBadge(display.trendDirection, accent, visible = true, badgeSize = 64.dp)
                            Spacer(Modifier.width(14.dp))
                        }
                        display.trend?.let {
                            Text(text = it, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(16.dp))
                        }
                        Text(
                            text = ageText(now - reading.timestampMillis),
                            color = Color(0xFFBDBDBD),
                            fontSize = 22.sp,
                        )
                    }
                } else {
                    Text(
                        text = if (reading == null) "No glucose reading received"
                        else "Last reading ${ageText(now - reading.timestampMillis)}",
                        color = Color.White,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                    )
                }

                if (!test && type == AlarmType.STALE) {
                    display.monitoringIssue?.let {
                        Text(it.detail, color = Color.White, fontSize = 22.sp, textAlign = TextAlign.Center)
                    }
                }

                if (status.playbackFailed || status.audioMuted) {
                    Text(
                        text = if (status.audioMuted) "Alarm audio is muted. Check volume and Do Not Disturb."
                        else "Alarm sound could not play. Check device sound settings.",
                        color = Color.Yellow,
                        fontSize = 18.sp,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            Column(
                modifier = Modifier.width(200.dp).fillMaxHeight().padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = { onSnooze(type) },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(3.dp, Color.White),
                ) { Text("Snooze", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White) }
                Button(
                    onClick = { onDismiss(type) },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                ) { Text("Dismiss", fontSize = 28.sp, fontWeight = FontWeight.Black) }
            }
        }
    }
}

private fun ageText(ageMillis: Long): String {
    val minutes = (ageMillis / 60_000).coerceAtLeast(0)
    return if (minutes == 0L) "just now" else "$minutes min ago"
}
