package com.homedeck.ui.quick

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homedeck.settings.ThemeMode
import com.homedeck.ui.LocalPalette
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

private val Corner = RoundedCornerShape(24.dp)

/** Material Symbols outlines the core icon set lacks. */
private fun glyph(name: String, path: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
    .addPath(PathParser().parsePathString(path).toNodes(), fill = SolidColor(Color.Black)).build()

private val Moon = glyph("Moon", "M12,3c-4.97,0 -9,4.03 -9,9s4.03,9 9,9s9,-4.03 9,-9c0,-0.46 -0.04,-0.92 -0.1,-1.36c-0.98,1.37 -2.58,2.26 -4.4,2.26c-2.98,0 -5.4,-2.42 -5.4,-5.4c0,-1.81 0.89,-3.42 2.26,-4.4C12.92,3.04 12.46,3 12,3z")
private val Power = glyph("Power", "M13,3h-2v10h2L13,3zM17.83,5.17l-1.42,1.42C17.99,7.86 19,9.81 19,12c0,3.87 -3.13,7 -7,7s-7,-3.13 -7,-7c0,-2.19 1.01,-4.14 2.58,-5.42L6.17,5.17C4.23,6.82 3,9.26 3,12c0,4.97 4.03,9 9,9s9,-4.03 9,-9c0,-2.74 -1.23,-5.18 -3.17,-6.83z")

/**
 * Quick actions page. Alarm pausing is time-limited on purpose: urgent low always sounds and a
 * forgotten pause ends by itself.
 */
@Composable
fun QuickPanel(
    /** False hides everything about alarms: there are none. */
    glucoseOn: Boolean,
    alarmsOn: Boolean,
    pausedUntil: Long,
    nowMillis: Long,
    phoneAway: Boolean,
    muteButton: Boolean,
    /** When a timed mute ends, e.g. "07:00". */
    mutedUntil: String?,
    /** "22:00–07:00" when alarm hours are limited, else null. */
    alarmHours: String?,
    /** When alarms can next sound while outside the alarm hours, e.g. "22:00"; null inside them. */
    quietUntil: String?,
    nightMode: ThemeMode,
    /** What the screen is at now, whoever or whatever set it. */
    brightness: Int,
    /** Changes when the bar is let go, so it returns to [brightness] even if that stayed the same. */
    brightnessSet: Int,
    personHere: Boolean,
    /** Why the brightness is what it is, when it isn't simply the chosen level. */
    brightnessReason: String?,
    onPause: (minutes: Int) -> Unit,
    onResume: () -> Unit,
    onAlarmsOn: (Boolean) -> Unit,
    onNight: (ThemeMode) -> Unit,
    onScreenOff: () -> Unit,
    onSettings: () -> Unit,
    onBrightnessPreview: (Int) -> Unit,
    onBrightness: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val paused = alarmsOn && pausedUntil > nowMillis
    // Alarms off is a state to notice: the card turns to the warning colour.
    val off = !alarmsOn
    Column(modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 30.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Alarm card: state on the left, pause/resume on the right.
        if (glucoseOn) Row(
            Modifier.fillMaxWidth().weight(1.25f).clip(Corner)
                .background(if (off) p.warn.copy(alpha = 0.16f) else p.text.copy(alpha = 0.07f))
                .then(if (off) Modifier.border(1.dp, p.warn.copy(alpha = 0.6f), Corner) else Modifier)
                .padding(horizontal = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val dot = when {
                        !alarmsOn -> p.warn
                        paused || phoneAway || muteButton || quietUntil != null -> p.warn
                        else -> p.ok
                    }
                    Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
                    Spacer(Modifier.width(10.dp))
                    Text("GLUCOSE ALARMS", fontSize = 13.sp, color = if (off) p.warn else p.muted, letterSpacing = 1.sp)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    when {
                        !alarmsOn -> "Off"
                        paused -> "Paused until ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(pausedUntil))}"
                        muteButton -> if (mutedUntil != null) "Muted until $mutedUntil" else "Muted"
                        quietUntil != null -> "Quiet until $quietUntil"
                        phoneAway -> "Paused · phone away"
                        else -> "On"
                    },
                    fontSize = 30.sp, fontWeight = FontWeight.SemiBold, color = if (off) p.warn else p.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    if (alarmHours != null) "Sounds $alarmHours · urgent low always" else "Urgent low always sounds",
                    fontSize = 13.sp, color = p.muted,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (paused) {
                    Chip("Resume", filled = true, onClick = onResume)
                } else if (off) {
                    Chip("Resume", filled = true, fill = p.warn) { onAlarmsOn(true) }
                } else {
                    listOf(30 to "30 min", 60 to "1 h", 120 to "2 h").forEach { (m, label) ->
                        Chip(label, enabled = alarmsOn) { onPause(m) }
                    }
                }
            }
        }

        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (glucoseOn) Tile("Alarms", if (alarmsOn) "On" else "Off", active = alarmsOn, icon = Icons.Filled.Notifications) { onAlarmsOn(!alarmsOn) }
            val (nightLabel, nextMode) = when (nightMode) {
                ThemeMode.AUTO -> "Auto" to ThemeMode.NIGHT
                ThemeMode.NIGHT -> "On" to ThemeMode.DAY
                ThemeMode.DAY -> "Off" to ThemeMode.AUTO
            }
            Tile("Night mode", nightLabel, active = nightMode == ThemeMode.NIGHT, icon = Moon) { onNight(nextMode) }
            Tile("Screen off", "Tap to wake", active = false, icon = Power, onClick = onScreenOff)
            Tile("Settings", "Hold clock too", active = false, icon = Icons.Filled.Settings, onClick = onSettings)
        }

        // Brightness: previews live while dragging, saves on release.
        val level = remember(brightness, brightnessSet) { SliderState(brightness.toFloat(), steps = 0, 1f..100f) }
        Row(
            Modifier.fillMaxWidth().height(64.dp).clip(Corner).background(p.text.copy(alpha = 0.07f)).padding(horizontal = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (personHere) {
                Icon(Icons.Filled.Person, contentDescription = null, tint = p.ok, modifier = Modifier.size(28.dp))
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.width(if (brightnessReason == null) 120.dp else 148.dp)) {
                Text("Brightness", fontSize = 16.sp, color = p.text)
                if (brightnessReason != null) Text(brightnessReason, fontSize = 12.sp, color = p.muted, maxLines = 1)
            }
            Slider(
                state = level,
                onValueChange = { level.value = it; onBrightnessPreview(it.roundToInt()) },
                onValueChangeFinished = { onBrightness(level.value.roundToInt()) },
                colors = SliderDefaults.colors(thumbColor = p.text, activeTrackColor = p.text, inactiveTrackColor = p.text.copy(alpha = 0.2f)),
                modifier = Modifier.weight(1f),
            )
            Text("${level.value.roundToInt()}%", fontSize = 16.sp, color = p.muted, modifier = Modifier.width(72.dp).padding(start = 16.dp), maxLines = 1)
        }
    }
}

@Composable
private fun Chip(label: String, filled: Boolean = false, enabled: Boolean = true, fill: Color? = null, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(
        Modifier.height(56.dp).width(if (filled) 140.dp else 92.dp).clip(RoundedCornerShape(28.dp))
            .background(if (filled) fill ?: p.text else p.text.copy(alpha = if (enabled) 0.12f else 0.05f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
            color = when { filled -> if (fill != null) Color.Black else p.background; enabled -> p.text; else -> p.muted.copy(alpha = 0.5f) },
        )
    }
}

@Composable
private fun RowScope.Tile(label: String, status: String, active: Boolean, icon: ImageVector? = null, onClick: () -> Unit) {
    val p = LocalPalette.current
    Column(
        Modifier.weight(1f).fillMaxHeight().clip(Corner)
            .background(if (active) p.text else p.text.copy(alpha = 0.07f))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        // Icon top-left, label and state at the bottom, so a long label keeps the full width.
        if (icon != null) Icon(icon, contentDescription = null, tint = if (active) p.background else p.text, modifier = Modifier.size(24.dp))
        Spacer(Modifier.weight(1f))
        Text(label, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = if (active) p.background else p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(status, fontSize = 14.sp, color = if (active) p.background.copy(alpha = 0.65f) else p.muted, maxLines = 1)
    }
}
