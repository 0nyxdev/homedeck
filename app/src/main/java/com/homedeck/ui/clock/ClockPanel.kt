package com.homedeck.ui.clock

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homedeck.glucose.GlucoseState
import com.homedeck.settings.Settings
import com.homedeck.ui.LocalPalette
import com.homedeck.ui.formatGlucose
import com.homedeck.ui.rememberNowMillis
import com.homedeck.ui.trendArrow
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay

/**
 * Bedside clock. Long-press opens settings; tapping the corner glucose opens the glucose page.
 * The whole block shifts a few dp each minute so the same pixels are not lit forever (burn-in).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ClockPanel(
    settings: Settings,
    glucose: GlucoseState,
    onGlucoseTap: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    // Tick once per minute, aligned to the minute boundary, not every second.
    LaunchedEffect(Unit) {
        while (true) {
            now = LocalDateTime.now()
            delay(60_000L - System.currentTimeMillis() % 60_000L)
        }
    }
    val nowMs by rememberNowMillis()

    val minuteOfDay = now.hour * 60 + now.minute
    val shiftX = ((minuteOfDay % 7) - 3) * 3
    val shiftY = ((minuteOfDay % 5) - 2) * 3
    val time = if (settings.clock24h) {
        now.format(DateTimeFormatter.ofPattern("HH:mm"))
    } else {
        now.format(DateTimeFormatter.ofPattern("h:mm"))
    }
    val date = now.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.UK))

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(p.background)
            .combinedClickable(onClick = {}, onLongClick = onLongPress),
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .offset(x = shiftX.dp, y = shiftY.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    text = time,
                    color = p.text,
                    fontWeight = FontWeight.Light,
                    fontSize = 170.sp,
                )
                if (!settings.clock24h) {
                    Text(
                        text = if (now.hour < 12) "AM" else "PM",
                        color = p.muted,
                        fontSize = 36.sp,
                        modifier = Modifier.padding(top = 24.dp, start = 8.dp),
                    )
                }
            }
            Text(text = date, color = p.muted, fontSize = 30.sp)
        }

        val latest = glucose.latest
        val stale = latest == null || glucose.isStale(nowMs, settings.staleMinutes.toLong())
        val valueColor = when {
            latest == null || stale -> p.muted
            latest.mgdl < settings.lowMgDl -> p.alarm
            latest.mgdl > settings.highMgDl -> p.warn
            else -> p.ok
        }
        Row(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
                .clickable(onClick = onGlucoseTap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = when {
                    latest == null -> "--"
                    stale -> "${formatGlucose(latest.mgdl, settings.units)} STALE"
                    else -> formatGlucose(latest.mgdl, settings.units)
                },
                color = valueColor,
                fontWeight = FontWeight.Bold,
                fontSize = 30.sp,
            )
            if (latest != null && !stale) {
                Text(
                    text = " " + trendArrow(latest.trend),
                    color = valueColor,
                    fontWeight = FontWeight.Bold,
                    fontSize = 30.sp,
                )
            }
        }
    }
}
