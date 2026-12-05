package com.homedeck.ui.deck

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homedeck.deck.DeckButton
import com.homedeck.ui.LocalPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

private sealed interface Slot {
    data class Button(val button: DeckButton) : Slot
    data object Add : Slot
}

private val SuccessColor = Color(0xFF2E7D32)
private val FailureColor = Color(0xFFC62828)
private val OfflineColor = Color(0xFFEF6C00)
private val TileCorner = 20.dp
/** Shown when a button has no icon chosen. */
private val DefaultTileIcon = Icons.Filled.PlayArrow

/**
 * Stream Deck-style grid with pages, edit mode and a confirm prompt for [DeckButton.confirm].
 * [states] maps entityId to on/off (absent = unknown); [unavailable] lists entityIds that are unavailable.
 * [onPress] runs the button's action; [onButtonsChange] receives the whole edited list.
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
    unavailable: Set<String> = emptySet(),
) {
    val scope = rememberCoroutineScope()
    val feedback = remember { mutableStateMapOf<String, PressFeedback>() }
    var page by remember { mutableIntStateOf(0) }
    var editMode by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<DeckButton?>(null) }
    var editingIsNew by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf<DeckButton?>(null) }

    val pageSize = columns * rows
    val pages = pageCount(buttons.size, pageSize)
    val currentPage = page.coerceIn(0, pages - 1)
    val slots: List<Slot> = buttons.map { Slot.Button(it) } + Slot.Add
    val pageSlots = slots.drop(currentPage * pageSize).take(pageSize)

    fun press(b: DeckButton) {
        if (feedback[b.id] == PressFeedback.WORKING) return
        feedback[b.id] = PressFeedback.WORKING
        scope.launch {
            feedback[b.id] = pressFeedbackOf(onPress(b))
            delay(1500)
            feedback.remove(b.id)
        }
    }

    fun tap(b: DeckButton) = when {
        editMode -> { editingIsNew = false; editing = b }
        b.confirm -> confirming = b
        else -> press(b)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (buttons.isEmpty()) {
                Text(
                    "No buttons yet — tap + or Edit to add one; Home Assistant URL/token are in Settings",
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                    textAlign = TextAlign.Center,
                    fontSize = 16.sp,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            for (row in 0 until rows) {
                Row(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    for (col in 0 until columns) {
                        val slot = pageSlots.getOrNull(row * columns + col)
                        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                            when (slot) {
                                is Slot.Button -> {
                                    val b = slot.button
                                    DeckTile(
                                        button = b,
                                        state = tileState(states[b.entityId], b.entityId in unavailable),
                                        feedback = feedback[b.id],
                                        editMode = editMode,
                                        onTap = { tap(b) },
                                        onLongPress = { editingIsNew = false; editing = b },
                                    )
                                }
                                Slot.Add -> AddTile(onClick = {
                                    editingIsNew = true
                                    editing = DeckButton(id = UUID.randomUUID().toString(), label = "", entityId = "", service = "")
                                })
                                null -> Unit
                            }
                        }
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().height(48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.weight(1f)) {
                if (pages > 1) PageDots(count = pages, current = currentPage, onSelect = { page = it })
            }
            TextButton(
                onClick = { editMode = !editMode },
                modifier = Modifier.height(48.dp),
            ) {
                Text(if (editMode) "Done" else "Edit", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }

    confirming?.let { b ->
        AlertDialog(
            onDismissRequest = { confirming = null },
            title = { Text("Run ${b.label.ifBlank { "this action" }}?") },
            text = { Text("This action may be sensitive or destructive.") },
            confirmButton = {
                TextButton(onClick = { confirming = null; press(b) }, modifier = Modifier.height(48.dp)) { Text("Run") }
            },
            dismissButton = {
                TextButton(onClick = { confirming = null }, modifier = Modifier.height(48.dp)) { Text("Cancel") }
            },
        )
    }

    editing?.let { original ->
        val index = buttons.indexOfFirst { it.id == original.id }
        ButtonEditDialog(
            initial = original,
            isNew = editingIsNew,
            onDismiss = { editing = null },
            onSave = { saved ->
                val updated = if (index >= 0) {
                    buttons.map { if (it.id == saved.id) saved else it }
                } else {
                    buttons + saved
                }
                onButtonsChange(updated)
                editing = null
            },
            onDelete = if (index < 0) null else {
                {
                    onButtonsChange(buttons.filterNot { it.id == original.id })
                    editing = null
                }
            },
            onMove = if (index < 0) null else { delta ->
                onButtonsChange(buttons.moved(index, delta))
                editing = null
            },
        )
    }
}

@Composable
private fun PageDots(count: Int, current: Int, onSelect: (Int) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(count) { i ->
            Box(
                modifier = Modifier.size(48.dp).clip(CircleShape).clickable { onSelect(i) },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(if (i == current) 14.dp else 10.dp)
                        .clip(CircleShape)
                        .background(
                            if (i == current) MaterialTheme.colorScheme.onBackground
                            else MaterialTheme.colorScheme.onBackground.copy(alpha = 0.35f),
                        ),
                )
            }
        }
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun DeckTile(
    button: DeckButton,
    state: TileState,
    feedback: PressFeedback?,
    editMode: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.94f else 1f, label = "tilePress")

    // A chosen colour replaces the state colour; the status text still shows on/off.
    val custom = colorArgb(button.color)?.let { Color(it) }
    // Default tints come from the active palette, so night mode stays red. Off and unknown are faint cards on black.
    val palette = LocalPalette.current
    val stateBg = custom ?: when (state) {
        TileState.On -> palette.ok.copy(alpha = 0.5f)
        TileState.Off -> palette.text.copy(alpha = 0.14f)
        TileState.Unknown, TileState.Unavailable -> palette.text.copy(alpha = 0.07f)
    }
    val flashBg = when (feedback) {
        PressFeedback.OK -> SuccessColor
        PressFeedback.FAILED -> FailureColor
        PressFeedback.OFFLINE -> OfflineColor
        else -> stateBg
    }
    val bg by animateColorAsState(flashBg, label = "tileFlash")
    val ink = when {
        feedback != null && feedback != PressFeedback.WORKING -> Color.White
        custom != null -> if (custom.luminance() > 0.5f) Color.Black else Color.White
        else -> MaterialTheme.colorScheme.onSurface
    }

    // "—" rather than "Unknown": with no state (no Home Assistant, or not polled yet) there is nothing to report.
    val status = when (feedback) {
        PressFeedback.WORKING -> "Running"
        PressFeedback.OK -> "Done"
        PressFeedback.FAILED -> "Failed"
        PressFeedback.OFFLINE -> "Offline"
        null -> when (state) {
            TileState.On -> "On"
            TileState.Off -> "Off"
            TileState.Unknown -> "—"
            TileState.Unavailable -> "Unavailable"
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(TileCorner))
            .background(bg)
            .then(if (editMode) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(TileCorner)) else Modifier)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onTap,
                onLongClick = onLongPress,
            )
            .padding(10.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (feedback == PressFeedback.WORKING) {
                CircularProgressIndicator(modifier = Modifier.size(56.dp), strokeWidth = 5.dp, color = ink)
            } else {
                Icon(
                    iconFor(button.icon) ?: DefaultTileIcon,
                    contentDescription = null,
                    modifier = Modifier.size(56.dp),
                    tint = ink,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                button.label.ifBlank { button.entityId },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (state == TileState.Unavailable && feedback == null) ink.copy(alpha = 0.5f) else ink,
                textAlign = TextAlign.Center,
                lineHeight = 24.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                status,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = ink,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(ink.copy(alpha = 0.16f))
                    .padding(horizontal = 14.dp, vertical = 3.dp),
            )
        }
        if (feedback == PressFeedback.OFFLINE) {
            Text(
                "OFFLINE",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = OfflineColor,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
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

/** Built-in icon for [name], or null for "" and unknown names. Names come from [iconNames]. */
internal fun iconFor(name: String): ImageVector? = when (name) {
    "home" -> Icons.Filled.Home
    "star" -> Icons.Filled.Star
    "lock" -> Icons.Filled.Lock
    "settings" -> Icons.Filled.Settings
    "play" -> Icons.Filled.PlayArrow
    "refresh" -> Icons.Filled.Refresh
    "build" -> Icons.Filled.Build
    "notification" -> Icons.Filled.Notifications
    "search" -> Icons.Filled.Search
    "favorite" -> Icons.Filled.Favorite
    "info" -> Icons.Filled.Info
    "warning" -> Icons.Filled.Warning
    "add" -> Icons.Filled.Add
    "check" -> Icons.Filled.Check
    else -> null
}
