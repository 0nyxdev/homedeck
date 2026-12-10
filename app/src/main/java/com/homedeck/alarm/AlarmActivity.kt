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
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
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
    val muted = Color(0xFF9A9A9A)
    val amber = Color(0xFFFFB020)

    // Slow breathing glow behind the reading: unmistakably an alarm, without a full-screen flash in a dark room.
    val pulse by rememberInfiniteTransition(label = "alarm").animateFloat(
        initialValue = .10f, targetValue = .26f,
        animationSpec = infiniteRepeatable(tween(1400), RepeatMode.Reverse),
        label = "glow",
    )

    Row(
        modifier = Modifier.fillMaxSize()
            .background(Color.Black)
            .drawBehind {
                drawRect(
                    Brush.radialGradient(
                        listOf(accent.copy(alpha = pulse), Color.Transparent),
                        center = Offset(size.width * .30f, size.height * .52f),
                        radius = size.height * 1.05f,
                    ),
                )
            }
            .padding(start = 40.dp, end = 24.dp, top = 28.dp, bottom = 24.dp),
    ) {
        Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
            // Status line: what is wrong, in words, before any number.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).clip(CircleShape).background(accent.copy(alpha = .55f + pulse * 1.7f)))
                Spacer(Modifier.width(12.dp))
                Text(
                    AlarmController.titleFor(type, if (test) null else display.monitoringIssue),
                    color = accent,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                if (test) {
                    Spacer(Modifier.width(14.dp))
                    Text(
                        "TEST",
                        color = Color.Black,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.5.sp,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(amber)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            Spacer(Modifier.weight(1f))

            if (reading != null && showReading) {
                val mmol = display.mmol
                val big = if (mmol) "%.1f".format(GlucoseUnits.mgdlToMmol(reading.mgdl)) else reading.mgdl.toString()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        big,
                        color = accent,
                        fontSize = 150.sp,
                        lineHeight = 150.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-4).sp,
                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                    )
                    Spacer(Modifier.width(20.dp))
                    if (display.trendDirection != null) {
                        com.homedeck.ui.glucose.TrendBadge(display.trendDirection, accent, visible = true, badgeSize = 76.dp)
                    }
                }
                Spacer(Modifier.height(4.dp))
                // Separate texts (not one string) so the trend word stays findable for accessibility and tests.
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val parts = listOfNotNull(if (mmol) "mmol/L" else "mg/dL", display.trend, ageText(now - reading.timestampMillis))
                    parts.forEachIndexed { i, part ->
                        if (i > 0) Text("·", color = muted, fontSize = 24.sp)
                        Text(part, color = muted, fontSize = 24.sp)
                    }
                }
            } else {
                // Big short headline, explanation underneath: never wraps at 960x480.
                val (headline, caption) = when {
                    test -> "Test alarm" to "This is how an alarm looks and sounds."
                    reading == null -> "No data" to "No glucose reading has arrived yet."
                    else -> minutesText(now - reading.timestampMillis) to "since the last glucose reading"
                }
                Text(
                    headline,
                    color = Color.White,
                    fontSize = 96.sp,
                    lineHeight = 100.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-2).sp,
                    maxLines = 1,
                )
                Spacer(Modifier.height(4.dp))
                Text(caption, color = muted, fontSize = 24.sp)
                if (!test) {
                    display.monitoringIssue?.let {
                        Spacer(Modifier.height(6.dp))
                        Text(it.detail, color = muted, fontSize = 20.sp, lineHeight = 26.sp)
                    }
                }
            }

            Spacer(Modifier.weight(1f))

            if (status.playbackFailed || status.audioMuted) {
                Text(
                    if (status.audioMuted) "Alarm audio is muted. Check volume and Do Not Disturb."
                    else "Alarm sound could not play. Check device sound settings.",
                    color = amber,
                    fontSize = 18.sp,
                )
            }
        }

        // Actions: each says what it will do. Dismiss is the filled primary and the larger target.
        val snoozeFor = if (type == AlarmType.URGENT_LOW) minOf(display.snoozeMinutes, AlarmSettings.URGENT_LOW_SNOOZE_CAP_MINUTES)
        else display.snoozeMinutes
        Column(
            modifier = Modifier.width(250.dp).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AlarmButton(
                label = "Snooze",
                detail = "for $snoozeFor min",
                container = Color.White.copy(alpha = .09f),
                content = Color.White,
                border = Color.White.copy(alpha = .16f),
                modifier = Modifier.weight(1f),
            ) { onSnooze(type) }
            AlarmButton(
                label = "Dismiss",
                detail = when (type) {
                    AlarmType.URGENT_LOW -> "returns in ${AlarmSettings.URGENT_LOW_SNOOZE_CAP_MINUTES} min if still low"
                    AlarmType.STALE -> "checks again in ${display.snoozeMinutes} min"
                    else -> "until back in range"
                },
                container = Color.White,
                content = Color.Black,
                border = null,
                modifier = Modifier.weight(1.3f),
            ) { onDismiss(type) }
        }
    }
}

@Composable
private fun AlarmButton(
    label: String,
    detail: String,
    container: Color,
    content: Color,
    border: Color?,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(30.dp),
        border = border?.let { BorderStroke(1.dp, it) },
        colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = content),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp, vertical = 12.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, fontSize = 32.sp, fontWeight = FontWeight.SemiBold)
            Text(detail, fontSize = 16.sp, color = content.copy(alpha = .6f), textAlign = TextAlign.Center, lineHeight = 20.sp)
        }
    }
}

private fun minutesText(ageMillis: Long): String {
    val minutes = (ageMillis / 60_000).coerceAtLeast(0)
    return if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"
}

private fun ageText(ageMillis: Long): String {
    val minutes = (ageMillis / 60_000).coerceAtLeast(0)
    return if (minutes == 0L) "just now" else "$minutes min ago"
}
