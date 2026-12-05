package com.homedeck.ui.deck

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.homedeck.deck.DeckButton
import com.homedeck.deck.HttpMethod

/**
 * Full button editor: label, icon, action type and its fields, confirm flag, reorder and delete.
 * [onMove] is null for a new button. Save stays disabled until the label and action are valid.
 */
@Composable
fun ButtonEditDialog(
    initial: DeckButton,
    isNew: Boolean,
    onDismiss: () -> Unit,
    onSave: (DeckButton) -> Unit,
    onDelete: (() -> Unit)?,
    onMove: ((Int) -> Unit)? = null,
) {
    var label by remember { mutableStateOf(initial.label) }
    var icon by remember { mutableStateOf(initial.icon) }
    var confirm by remember { mutableStateOf(initial.confirm) }
    var color by remember { mutableStateOf(initial.color) }
    var draft by remember { mutableStateOf(ActionDraft.from(initial.resolvedAction)) }
    val action = draft.toAction()
    val valid = label.isNotBlank() && action != null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "New button" else "Edit button") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = label, onValueChange = { label = it },
                    label = { Text("Label") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                Text("Icon", style = MaterialTheme.typography.labelLarge)
                IconPicker(selected = icon, onSelect = { icon = it })
                Text("Colour", style = MaterialTheme.typography.labelLarge)
                ColorPicker(selected = color, onSelect = { color = it })
                ActionTypePicker(kind = draft.kind, onSelect = { draft = draft.copy(kind = it) })
                ActionFields(draft = draft, onChange = { draft = it })
                Row(
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = confirm, onCheckedChange = { confirm = it })
                    Text("Ask before running")
                }
                if (onMove != null || onDelete != null) {
                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Row {
                            if (onMove != null) {
                                TextButton(onClick = { onMove(-1) }, modifier = Modifier.height(48.dp)) { Text("Earlier") }
                                TextButton(onClick = { onMove(1) }, modifier = Modifier.height(48.dp)) { Text("Later") }
                            }
                        }
                        if (onDelete != null) {
                            TextButton(onClick = onDelete, modifier = Modifier.height(48.dp)) {
                                Text("Delete", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                modifier = Modifier.height(48.dp),
                onClick = {
                    val a = action ?: return@TextButton
                    onSave(buttonWithAction(initial.copy(label = label.trim(), icon = icon, confirm = confirm, color = color), a))
                },
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) { Text("Cancel") }
        },
    )
}

@Composable
private fun IconPicker(selected: String, onSelect: (String) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .iconTileStyle(selected.isEmpty())
                .clickable { onSelect("") },
            contentAlignment = Alignment.Center,
        ) { Text("None", style = MaterialTheme.typography.labelMedium) }
        for (name in iconNames) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .iconTileStyle(name == selected)
                    .clickable { onSelect(name) },
                contentAlignment = Alignment.Center,
            ) {
                iconFor(name)?.let { Icon(it, contentDescription = name) }
            }
        }
    }
}

/** Selected icon tile gets a primary border, others a plain outline. */
@Composable
private fun Modifier.iconTileStyle(selected: Boolean): Modifier = this
    .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
    .border(2.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))

private val swatchColors = listOf("#E53935", "#FB8C00", "#FDD835", "#43A047", "#00ACC1", "#1E88E5", "#8E24AA", "#6D4C41")

/** Tile colour swatches. "None" is the theme colour and stores "". */
@Composable
private fun ColorPicker(selected: String, onSelect: (String) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .border(2.dp, if (selected.isEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape)
                .clickable { onSelect("") },
            contentAlignment = Alignment.Center,
        ) { Text("None", style = MaterialTheme.typography.labelSmall) }
        for (hex in swatchColors) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(colorArgb(hex)?.let { Color(it) } ?: Color.Transparent)
                    .border(3.dp, if (hex == selected) MaterialTheme.colorScheme.primary else Color.Transparent, CircleShape)
                    .clickable { onSelect(hex) },
            )
        }
    }
}

@Composable
private fun ActionTypePicker(kind: ActionKind, onSelect: (ActionKind) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
            Text("Action: ${kind.label}")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            ActionKind.entries.forEach { k ->
                DropdownMenuItem(
                    text = { Text(k.label) },
                    onClick = { open = false; onSelect(k) },
                    modifier = Modifier.height(48.dp),
                )
            }
        }
    }
}

@Composable
private fun DraftField(
    value: String,
    label: String,
    onValue: (String) -> Unit,
    number: Boolean = false,
    lines: Int = 1,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValue,
        label = { Text(label) },
        singleLine = lines == 1,
        minLines = lines,
        keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun ActionFields(draft: ActionDraft, onChange: (ActionDraft) -> Unit) {
    when (draft.kind) {
        ActionKind.HA_SERVICE -> {
            DraftField(draft.entityId, "Entity ID (e.g. light.desk_lamp)", { onChange(draft.copy(entityId = it)) })
            DraftField(draft.service, "Service (domain.service)", { onChange(draft.copy(service = it)) })
            DraftField(draft.data, "Data JSON (optional)", { onChange(draft.copy(data = it)) }, lines = 2)
        }
        ActionKind.HA_TOGGLE -> DraftField(draft.entityId, "Entity ID (e.g. light.desk_lamp)", { onChange(draft.copy(entityId = it)) })
        ActionKind.HTTP -> {
            DraftField(draft.url, "URL (http or https)", { onChange(draft.copy(url = it)) })
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HttpMethod.entries.forEach { m ->
                    FilterChip(
                        selected = draft.method == m,
                        onClick = { onChange(draft.copy(method = m)) },
                        label = { Text(m.name) },
                        modifier = Modifier.height(48.dp),
                    )
                }
            }
            DraftField(draft.headers, "Headers, one 'Name: value' per line", { onChange(draft.copy(headers = it)) }, lines = 2)
            DraftField(draft.body, "Body (optional)", { onChange(draft.copy(body = it)) }, lines = 2)
            DraftField(draft.timeout, "Timeout seconds (1-60)", { onChange(draft.copy(timeout = it)) }, number = true)
            DraftField(draft.expectStatus, "Expected status (blank = any 2xx)", { onChange(draft.copy(expectStatus = it)) }, number = true)
        }
        ActionKind.WEBHOOK -> {
            DraftField(draft.url, "URL (http or https)", { onChange(draft.copy(url = it)) })
            DraftField(draft.body, "Body (optional)", { onChange(draft.copy(body = it)) }, lines = 2)
        }
        ActionKind.WAKE_ON_LAN -> {
            DraftField(draft.name, "Name (optional)", { onChange(draft.copy(name = it)) })
            DraftField(draft.mac, "MAC address (AA:BB:CC:DD:EE:FF)", { onChange(draft.copy(mac = it)) })
            DraftField(draft.broadcast, "Broadcast address", { onChange(draft.copy(broadcast = it)) })
            DraftField(draft.port, "Port (1-65535)", { onChange(draft.copy(port = it)) }, number = true)
        }
        ActionKind.LAUNCH_APP -> DraftField(draft.packageName, "Package name (com.example.app)", { onChange(draft.copy(packageName = it)) })
        ActionKind.OPEN_URL -> DraftField(draft.url, "URL (http or https)", { onChange(draft.copy(url = it)) })
        ActionKind.BRIGHTNESS, ActionKind.MEDIA_VOLUME ->
            DraftField(draft.percent, "Percent (0-100)", { onChange(draft.copy(percent = it)) }, number = true)
        ActionKind.NIGHT_MODE -> Row(
            modifier = Modifier.fillMaxWidth().height(48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("Night mode on")
            Switch(checked = draft.enabled, onCheckedChange = { onChange(draft.copy(enabled = it)) })
        }
        ActionKind.OPEN_PANEL -> DraftField(draft.panel, "Panel name", { onChange(draft.copy(panel = it)) })
        ActionKind.OPEN_PAGE -> DraftField(draft.page, "Page number (0 = first)", { onChange(draft.copy(page = it)) }, number = true)
    }
}
