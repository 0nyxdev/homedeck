package com.homedeck.ui.deck

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homedeck.deck.DeckButton
import com.homedeck.deck.splitService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

private enum class Feedback { WORKING, OK, FAILED }

private sealed interface Slot {
    data class Button(val button: DeckButton) : Slot
    data object Add : Slot
}

/**
 * Stream Deck-style grid. [states] maps entityId to on/off (absent = unknown).
 * [onPress] performs the button's service call; [onButtonsChange] receives the edited list.
 * Each page shows columns*rows slots, the last of which may be the add tile.
 */
@Composable
fun DeckPanel(
    buttons: List<DeckButton> = emptyList(),
    states: Map<String, Boolean> = emptyMap(),
    onPress: suspend (DeckButton) -> Result<Unit> = { Result.success(Unit) },
    onButtonsChange: (List<DeckButton>) -> Unit = {},
    columns: Int = 4,
    rows: Int = 2,
) {
    val scope = rememberCoroutineScope()
    val feedback = remember { mutableStateMapOf<String, Feedback>() }
    var page by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<DeckButton?>(null) }
    var editingIsNew by remember { mutableStateOf(false) }

    val slots: List<Slot> = buttons.map { Slot.Button(it) } + Slot.Add
    val pageSize = columns * rows
    val pageCount = (slots.size + pageSize - 1) / pageSize
    val currentPage = page.coerceIn(0, pageCount - 1)
    val pageSlots = slots.drop(currentPage * pageSize).take(pageSize)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        for (row in 0 until rows) {
            Row(
                modifier = Modifier.fillMaxWidth().weight(1f),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                for (col in 0 until columns) {
                    val slot = pageSlots.getOrNull(row * columns + col)
                    Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                        when (slot) {
                            is Slot.Button -> DeckTile(
                                button = slot.button,
                                on = states[slot.button.entityId],
                                feedback = feedback[slot.button.id],
                                onTap = {
                                    val b = slot.button
                                    if (feedback[b.id] == Feedback.WORKING) return@DeckTile
                                    feedback[b.id] = Feedback.WORKING
                                    scope.launch {
                                        val ok = onPress(b).isSuccess
                                        feedback[b.id] = if (ok) Feedback.OK else Feedback.FAILED
                                        delay(1500)
                                        feedback.remove(b.id)
                                    }
                                },
                                onLongPress = {
                                    editingIsNew = false
                                    editing = slot.button
                                },
                            )
                            Slot.Add -> AddTile(onClick = {
                                editingIsNew = true
                                editing = DeckButton(
                                    id = UUID.randomUUID().toString(),
                                    label = "",
                                    entityId = "",
                                    service = "light.toggle",
                                )
                            })
                            null -> Unit
                        }
                    }
                }
            }
        }
        if (pageCount > 1) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { page = (currentPage - 1).coerceAtLeast(0) }, enabled = currentPage > 0) {
                    Text("<", fontSize = 22.sp)
                }
                Text(
                    "${currentPage + 1} / $pageCount",
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                TextButton(
                    onClick = { page = (currentPage + 1).coerceAtMost(pageCount - 1) },
                    enabled = currentPage < pageCount - 1,
                ) {
                    Text(">", fontSize = 22.sp)
                }
            }
        }
    }

    editing?.let { original ->
        ButtonEditDialog(
            initial = original,
            isNew = editingIsNew,
            onDismiss = { editing = null },
            onSave = { saved ->
                val updated = if (buttons.any { it.id == saved.id }) {
                    buttons.map { if (it.id == saved.id) saved else it }
                } else {
                    buttons + saved
                }
                onButtonsChange(updated)
                editing = null
            },
            onDelete = if (editingIsNew) null else {
                {
                    onButtonsChange(buttons.filterNot { it.id == original.id })
                    editing = null
                }
            },
        )
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun DeckTile(
    button: DeckButton,
    on: Boolean?,
    feedback: Feedback?,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
) {
    val bg = when (on) {
        true -> MaterialTheme.colorScheme.primaryContainer
        false -> MaterialTheme.colorScheme.surfaceVariant
        null -> MaterialTheme.colorScheme.surface
    }
    val status = when (feedback) {
        Feedback.WORKING -> "Working..."
        Feedback.OK -> "Done"
        Feedback.FAILED -> "Failed"
        null -> when (on) {
            true -> "On"
            false -> "Off"
            null -> "Unknown"
        }
    }
    val statusColor = if (feedback == Feedback.FAILED) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .combinedClickable(onClick = onTap, onLongClick = onLongPress)
            .padding(12.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            button.label.ifBlank { button.entityId },
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Text(status, style = MaterialTheme.typography.bodyMedium, color = statusColor)
    }
}

@Composable
private fun AddTile(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text("+", fontSize = 48.sp, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun ButtonEditDialog(
    initial: DeckButton,
    isNew: Boolean,
    onDismiss: () -> Unit,
    onSave: (DeckButton) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var label by remember { mutableStateOf(initial.label) }
    var entity by remember { mutableStateOf(initial.entityId) }
    var service by remember { mutableStateOf(initial.service) }
    val serviceOk = runCatching { splitService(service) }.isSuccess
    val valid = label.isNotBlank() && entity.isNotBlank() && serviceOk

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "New button" else "Edit button") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = label, onValueChange = { label = it },
                    label = { Text("Label") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = entity, onValueChange = { entity = it },
                    label = { Text("Entity ID (e.g. light.desk_lamp)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = service, onValueChange = { service = it },
                    label = { Text("Service (domain.service)") }, singleLine = true,
                    isError = !serviceOk, modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = { onSave(initial.copy(label = label.trim(), entityId = entity.trim(), service = service.trim())) },
            ) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = onDelete) { Text("Delete") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}
