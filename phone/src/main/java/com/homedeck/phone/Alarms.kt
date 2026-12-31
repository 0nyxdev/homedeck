package com.homedeck.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.homedeck.link.PhoneAsk
import com.homedeck.link.PhoneReply
import com.homedeck.link.RemoteField
import com.homedeck.link.ShowAlarm

/** The alarm sounding on the Show, with its own two buttons. Only something to see: the phone makes no sound for it. */
@Composable
internal fun AlarmNow(alarm: ShowAlarm, echo: String, onAsk: (PhoneAsk) -> Unit) =
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xFF5C1512)).semantics { liveRegion = LiveRegionMode.Polite }.padding(16.dp),
        Arrangement.spacedBy(8.dp),
    ) {
        Text(alarm.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = Color.White)
        Text("${alarm.detail}\nSounding on $echo", color = Color.White.copy(alpha = .85f))
        val white = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)
        if (alarm.test) {
            Button({ onAsk(PhoneAsk(dismiss = alarm.type)) }, Modifier.fillMaxWidth().heightIn(min = 56.dp), colors = white) { Text("Stop test") }
        } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton({ onAsk(PhoneAsk(snooze = alarm.type)) }, Modifier.weight(1f).heightIn(min = 64.dp), colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)) {
                Choice("Snooze", "for ${alarm.snoozeMinutes} min")
            }
            Button({ onAsk(PhoneAsk(dismiss = alarm.type)) }, Modifier.weight(1.3f).heightIn(min = 64.dp), colors = white) { Choice("Dismiss", alarm.dismissed) }
        }
    }

@Composable
private fun Choice(label: String, detail: String) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    Text(label, fontWeight = FontWeight.SemiBold)
    Text(detail, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
}

/** Alarms on or off, paused, or muted. Not there while glucose is off. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AlarmControls(reply: PhoneReply, onEdit: (RemoteField, String) -> Unit, onAsk: (PhoneAsk) -> Unit) {
    val alarms = reply.fields.firstOrNull { it.key == "alarmEnabled" }?.takeIf { glucoseOn(reply.fields) } ?: return
    val on = alarms.value == "true"
    val paused = reply.pausedUntil.isNotEmpty()
    Card {
        Line(alarms.label, if (on) reply.status.alarms else "Off. Urgent low still sounds.", on) { onEdit(alarms, it.toString()) }
        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(4.dp)) {
            Text(if (paused) "Paused until ${reply.pausedUntil}" else "Pause alarms (urgent low still sounds)")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (paused) FilledTonalButton({ onAsk(PhoneAsk(pauseMinutes = 0)) }, Modifier.heightIn(min = 48.dp)) { Text("Resume") }
                else listOf(30 to "30 min", 60 to "1 h", 120 to "2 h").forEach { (minutes, label) ->
                    FilledTonalButton({ onAsk(PhoneAsk(pauseMinutes = minutes)) }, Modifier.heightIn(min = 48.dp), enabled = on) { Text(label) }
                }
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
        Line("Mute", reply.status.mute.ifEmpty { "Same as the button on top. Urgent low still sounds." }, reply.status.muted) { onAsk(PhoneAsk(mute = it)) }
    }
}

@Composable
private fun Line(label: String, detail: String, on: Boolean, onChange: (Boolean) -> Unit) =
    Row(
        Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(on, null)
    }
