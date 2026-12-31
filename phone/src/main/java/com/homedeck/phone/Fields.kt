package com.homedeck.phone

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.homedeck.link.RemoteField
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private val DAYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

/** A value as people read it. */
internal fun shownValue(f: RemoteField, value: String = f.value): String = when (f.type) {
    "bool" -> if (value == "true") "On" else "Off"
    "choice" -> f.options.firstOrNull { it.value == value }?.label ?: value
    "days" -> DAYS.filterIndexed { i, _ -> value.getOrNull(i) == '1' }.let { if (it.size == 7) "Every day" else it.joinToString(" ").ifEmpty { "None" } }
    "order" -> inOrder(value, f.options.map { it.value }).joinToString(", ") { v -> f.options.first { it.value == v }.label }
    else -> if (value.isBlank()) "Not set" else if (f.unit == "%") "$value%" else "$value ${f.unit}".trim()
}

/** Changes a setting, after asking when it is about glucose alarms. */
@Composable
internal fun rememberChange(all: List<RemoteField>, onEdit: (String, String) -> Unit): (RemoteField, String) -> Unit {
    var confirming by remember { mutableStateOf<Pair<RemoteField, String>?>(null) }
    confirming?.let { (f, value) ->
        AlertDialog(
            onDismissRequest = { confirming = null },
            title = { Text("Change glucose alarms?") },
            text = { Text("${f.label}\n\n${shownValue(f)}  →  ${shownValue(f, value)}\n\nThis can change when, or whether, the Echo Show warns about glucose.") },
            confirmButton = { TextButton(onClick = { confirming = null; onEdit(f.key, value) }) { Text("Change") } },
            dismissButton = { TextButton(onClick = { confirming = null }) { Text("Cancel") } },
        )
    }
    return { f, value -> if (value != f.value) { if (needsConfirming(f, all)) confirming = f to value else onEdit(f.key, value) } }
}

private const val SOUND = "alarmSound"

@Composable
internal fun SettingsGroups(groups: List<Pair<String, List<RemoteField>>>, change: (RemoteField, String) -> Unit, onTest: (String) -> Unit, onPicture: () -> Unit) {
    var editing by remember { mutableStateOf<RemoteField?>(null) }
    groups.forEach { (title, fields) ->
        GroupTitle(title)
        Card {
            fields.forEachIndexed { i, f ->
                if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                if (f.type == "bool") {
                    Row(
                        Modifier.fillMaxWidth().toggleable(f.value == "true", role = Role.Switch) { change(f, it.toString()) }.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
                    ) {
                        Text(f.label, Modifier.weight(1f))
                        Switch(f.value == "true", null)
                    }
                } else if (slides(f)) SliderSetting(f, { change(f, it) }) { editing = f }
                else Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clickable { editing = f }.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.Center) {
                        Text(f.label)
                        Text(shownValue(f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    if (f.key.startsWith(SOUND)) TextButton({ onTest(f.key.removePrefix(SOUND)) }) { Text("Test") }
                    if (f.key == "clockBackdrop") TextButton(onPicture) { Text("Use a photo") }
                }
            }
        }
    }
    editing?.let { f -> EditDialog(f, onCancel = { editing = null }) { editing = null; change(f, it) } }
}

/** Percentages are set by feel; other numbers are typed. */
internal fun slides(f: RemoteField) = f.type == "number" && f.unit == "%" && f.min != null && f.max != null && f.value.toIntOrNull() != null

/** Sent when let go. Tapping the text types it instead, for an exact number. */
@Composable
internal fun SliderSetting(f: RemoteField, onChange: (String) -> Unit, onType: (() -> Unit)? = null) {
    // Where the finger left it, until the Show answers with its new value. It may not: the change can be cancelled or fail.
    var dragged by remember(f.key, f.value) { mutableStateOf<Int?>(null) }
    var letGo by remember(f.key, f.value) { mutableStateOf(false) }
    LaunchedEffect(f.key, f.value, letGo) {
        if (letGo) {
            delay(4_000)
            dragged = null
            letGo = false
        }
    }
    val at = dragged ?: f.value.toInt()
    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(if (onType == null) Modifier else Modifier.clickable(onClickLabel = "Type a number", onClick = onType), Arrangement.spacedBy(16.dp)) {
            Text(f.label, Modifier.weight(1f))
            Text(shownValue(f, at.toString()), color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            at.toFloat(), { dragged = it.roundToInt(); letGo = false },
            Modifier.fillMaxWidth().semantics { contentDescription = f.label },
            valueRange = f.min!!.toFloat()..f.max!!.toFloat(),
            onValueChangeFinished = { dragged?.let { letGo = true; onChange(it.toString()) } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditDialog(f: RemoteField, onCancel: () -> Unit, onSave: (String) -> Unit) {
    var draft by remember(f.key) { mutableStateOf(f.value) }
    val min = f.min
    val max = f.max
    val wrong = f.type == "number" && draft.trim().toIntOrNull().let { it == null || (min != null && it < min) || (max != null && it > max) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(f.label, style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                when (f.type) {
                    "choice" -> f.options.forEach { o ->
                        // One tap: there is nothing else to fill in.
                        Row(Modifier.fillMaxWidth().selectable(o.value == f.value, role = Role.RadioButton) { onSave(o.value) }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(o.value == f.value, null, Modifier.padding(end = 16.dp))
                            Text(o.label)
                        }
                    }
                    "days" -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DAYS.forEachIndexed { i, day ->
                            val on = draft.getOrNull(i) == '1'
                            FilterChip(on, { draft = draft.padEnd(7, '0').replaceRange(i, i + 1, if (on) "0" else "1") }, { Text(day) })
                        }
                    }
                    "order" -> {
                        val shown = inOrder(draft, f.options.map { it.value })
                        shown.forEachIndexed { i, name ->
                            val label = f.options.first { it.value == name }.label
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(label, Modifier.weight(1f))
                                IconButton({ draft = swapped(draft, shown, i - 1) }, enabled = i > 0) { Icon(Icons.Filled.KeyboardArrowUp, "Move $label earlier") }
                                IconButton({ draft = swapped(draft, shown, i) }, enabled = i < shown.lastIndex) { Icon(Icons.Filled.KeyboardArrowDown, "Move $label later") }
                            }
                        }
                        TextButton(onClick = { draft = "" }) { Text("Put the clock in the middle") }
                    }
                    else -> OutlinedTextField(
                        draft, { draft = it }, Modifier.fillMaxWidth(), singleLine = true, isError = wrong,
                        suffix = { Text(f.unit) },
                        supportingText = if (min != null && max != null) ({ Text("$min to $max") }) else null,
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = if (f.type == "number") KeyboardType.Number else KeyboardType.Text),
                    )
                }
            }
        },
        confirmButton = { if (f.type != "choice") TextButton(onClick = { onSave(draft.trim()) }, enabled = !wrong) { Text("Save") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}
