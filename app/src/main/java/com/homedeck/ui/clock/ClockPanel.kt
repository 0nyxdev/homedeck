package com.homedeck.ui.clock

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homedeck.glucose.GlucoseBand
import com.homedeck.glucose.GlucoseState
import com.homedeck.glucose.MonitoringIssue
import com.homedeck.glucose.bandOf
import com.homedeck.glucose.formatGlucose
import com.homedeck.settings.ClockStyle
import com.homedeck.settings.Settings
import com.homedeck.ui.LocalPalette
import com.homedeck.ui.rememberNowMillis
import com.homedeck.ui.trendArrow
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Bedside clock. Long-press opens settings; tapping the corner glucose opens the glucose page.
 * The whole block shifts a few dp each minute so the same pixels are not lit forever (burn-in).
 * One timer: ticks on the minute, or every second only when seconds are shown.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ClockPanel(
    settings: Settings,
    glucose: GlucoseState,
    onGlucoseTap: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
    monitoringIssue: MonitoringIssue? = null,
    onTap: () -> Unit = {},
    mediaControls: (@Composable () -> Unit)? = null,
    /** "12° Cloudy" from Home Assistant, shown after the date. */
    weather: String? = null,
    /** What is coming up, in a line of its own. */
    agenda: String? = null,
    onAgendaTap: (() -> Unit)? = null,
    /** On the time itself, without the date. */
    timeModifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val nowMs by rememberNowMillis(if (settings.clockShowSeconds) 1_000L else 60_000L)
    val now = localDateTime(nowMs)

    val (shiftX, shiftY) = burnInShift(now.hour * 60 + now.minute)
    val time = formatClockTime(now.toLocalTime(), settings.clock24h, settings.clockShowSeconds, settings.clockLeadingZero)
    val date = now.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.UK))
    val timeColor = settings.clockColorRgb?.let { Color(it or 0xFF000000.toInt()) } ?: p.text

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .combinedClickable(onClick = onTap, onLongClick = onLongPress),
    ) {
        val mediaHeight = 64.dp
        val mediaGap = 24.dp
        val footerSpace = 48.dp
        val clockSize = if (mediaControls == null) 170f else {
            val heightForClock = (maxHeight - mediaHeight - mediaGap - footerSpace).coerceAtLeast(48.dp)
            minOf(170f, heightForClock.value * .67f, maxWidth.value / 5f)
        }
        // Less what AM or PM takes, and the burn-in shift.
        val room = maxWidth - if (settings.clock24h) 32.dp else 100.dp
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(bottom = if (mediaControls == null) 0.dp else footerSpace),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(mediaGap),
        ) {
            Column(
                modifier = Modifier.offset(x = shiftX.dp, y = shiftY.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(timeModifier, verticalAlignment = Alignment.Top) {
                    if (settings.clockStyle != ClockStyle.PLAIN) ClockFace(
                        settings.clockStyle, now.toLocalTime(), time, settings.clockShowSeconds,
                        (clockSize * if (mediaControls == null && settings.clockStyle in TALL) 1.6f else 1.17f).dp, room,
                        p, settings.clockColorRgb?.let { timeColor }, settings.animationsEnabled,
                    ) else Text(
                        text = time,
                        color = timeColor,
                        fontFamily = clockFontFamily(settings.clockFont),
                        fontWeight = if (settings.clockBold) FontWeight.Bold else FontWeight.Light,
                        fontSize = clockSize.sp,
                    )
                    if (!settings.clock24h && settings.clockStyle !in WITHOUT_AM_PM) {
                        Text(
                            text = if (now.hour < 12) "AM" else "PM",
                            color = p.muted,
                            fontSize = minOf(36f, clockSize * .22f).sp,
                            modifier = Modifier.padding(top = 24.dp, start = 8.dp),
                        )
                    }
                }
                Text(text = if (weather != null) "$date · $weather" else date, color = p.muted, fontSize = minOf(30f, clockSize * .2f).sp)
                if (agenda != null) Text(
                    agenda, Modifier.padding(horizontal = 24.dp).clickable(enabled = onAgendaTap != null) { onAgendaTap?.invoke() }, color = p.text,
                    fontSize = minOf(24f, clockSize * .16f).sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (mediaControls != null) {
                Box(
                    Modifier.padding(horizontal = 16.dp).heightIn(min = mediaHeight),
                    contentAlignment = Alignment.Center,
                ) {
                    mediaControls()
                }
            }
        }
        if (monitoringIssue != null) {
            Row(
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).clickable(onClick = onGlucoseTap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Warning, contentDescription = null, tint = p.warn, modifier = Modifier.size(26.dp))
                Text(text = " " + monitoringIssue.title, color = p.warn, fontSize = 20.sp)
            }
        } else if (settings.glucoseEnabled && settings.clockShowGlucose) {
            GlucoseIndicator(settings, glucose, nowMs, onGlucoseTap, modifier = Modifier.align(Alignment.BottomEnd))
        }
    }
}

@Composable
private fun GlucoseIndicator(
    settings: Settings,
    glucose: GlucoseState,
    nowMs: Long,
    onTap: () -> Unit,
    modifier: Modifier,
) {
    val p = LocalPalette.current
    val latest = glucose.latest
    val stale = latest == null || glucose.isStale(nowMs, settings.staleMinutes.toLong())
    val valueColor = when (latest?.takeUnless { stale }?.let { bandOf(it.mgdl, settings.lowMgDl, settings.highMgDl) }) {
        GlucoseBand.Low -> p.chartLow
        GlucoseBand.High -> p.chartHigh
        GlucoseBand.InRange -> p.chartInRange
        null -> p.muted
    }
    Row(
        modifier = modifier
            .padding(16.dp)
            .clickable(onClick = onTap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (latest == null || stale) {
            // No number at all rather than an old one that could be mistaken for current.
            Icon(Icons.Filled.Warning, contentDescription = null, tint = p.warn, modifier = Modifier.size(30.dp))
            Text(
                text = if (latest == null) " No data" else " No new data",
                color = p.warn,
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
            )
        } else {
            Text(
                text = formatGlucose(latest.mgdl, settings.units),
                color = valueColor,
                fontWeight = FontWeight.Bold,
                fontSize = 30.sp,
            )
            Text(
                text = " " + trendArrow(latest.trend),
                color = valueColor,
                fontWeight = FontWeight.Bold,
                fontSize = 30.sp,
            )
        }
        if (glucose.demo) {
            Text(
                text = " DEMO",
                color = p.muted,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
            )
        }
    }
}
