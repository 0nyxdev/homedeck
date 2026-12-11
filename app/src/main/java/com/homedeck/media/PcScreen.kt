package com.homedeck.media

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homedeck.ui.LocalPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Decodes artwork downsampled to about 512 px, so a large cover never costs much memory. */
private fun decodeArt(bytes: ByteArray): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 512) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        ?.asImageBitmap()
}

internal class PcMediaState(private val client: PcClient) {
    private val requests = Mutex()
    var playback by mutableStateOf<PcPlayback?>(null)
        private set
    var message by mutableStateOf("Connecting to PC…")
        private set
    var commandFailed by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var art by mutableStateOf<ImageBitmap?>(null)
        private set
    private var artId = ""
    var buttons by mutableStateOf<List<PcButton>>(emptyList())
        private set
    /** Id of the button running now, so it shows feedback and is not pressed twice. */
    var pressing by mutableStateOf<String?>(null)
        private set
    var buttonError by mutableStateOf<String?>(null)
        private set
    /** Button pictures by hash, so each is fetched once and a changed picture is fetched again. */
    val pictures = mutableStateMapOf<String, ImageBitmap>()

    suspend fun refreshButtons() {
        buttons = try {
            client.buttons()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return
        }
        for (b in buttons) {
            val hash = b.image ?: continue
            if (hash in pictures) continue
            runCatching { client.buttonImage(b.id)?.let(::decodeArt) }.getOrNull()?.let { pictures[hash] = it }
        }
    }

    suspend fun press(button: PcButton) {
        if (pressing != null) return
        pressing = button.id
        buttonError = null
        try {
            client.press(button.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            buttonError = "${button.label} did not run on the PC. ${e.message.orEmpty()}".trim()
        } finally {
            pressing = null
        }
    }

    suspend fun refresh() = requests.withLock { refreshPlayback() }

    private suspend fun refreshPlayback() {
        try {
            playback = client.playback()
            message = if (playback?.available == true) "" else "Nothing is playing on your PC."
            val id = playback?.artId.orEmpty()
            if (id != artId) {
                artId = id
                art = if (id.isEmpty()) null else runCatching { client.art()?.let(::decodeArt) }.getOrNull()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            playback = null
            message = "PC unavailable. Check that the companion is running and the pairing code is current."
        }
    }

    suspend fun send(action: PcMediaAction) {
        if (busy) return
        busy = true
        commandFailed = false
        try {
            requests.withLock {
                client.send(action)
                refreshPlayback()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            commandFailed = true
        } finally {
            busy = false
        }
    }
}

@Composable
internal fun rememberPcMedia(code: String?, visible: Boolean): PcMediaState? {
    val state = remember(code) { code?.let(PcPairing::parse)?.let { PcMediaState(PcClient(it)) } }
    val lifecycle = (LocalContext.current as LifecycleOwner).lifecycle
    LaunchedEffect(state, visible, lifecycle) {
        if (state == null || !visible) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                if (!state.busy) state.refresh()
                delay(1_000)
            }
        }
    }
    return state
}

@Composable
internal fun PcSettings(code: String?, onSave: suspend (String?) -> Unit) {
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun save(value: String?) {
        saving = true
        scope.launch {
            try {
                onSave(value)
                draft = ""
                error = null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = "Could not save the PC pairing."
            } finally {
                saving = false
            }
        }
    }
    Text(
        if (code == null) "Run the HomeDeck companion on your Windows PC and paste its pairing code."
        else "Paired. Media controls appear on the clock.",
        fontSize = 13.sp,
        color = androidx.compose.material3.MaterialTheme.colorScheme.onSurface.copy(alpha = .6f),
    )
    OutlinedTextField(
        value = draft,
        onValueChange = { if (it.length <= 512) draft = it },
        placeholder = { Text("PC pairing code", fontSize = 16.sp) },
        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 16.sp),
        visualTransformation = PasswordVisualTransformation(),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(enabled = draft.isNotBlank() && !saving, onClick = {
            if (PcPairing.parse(draft) == null) error = "Paste the complete HTTPS pairing code from the PC."
            else save(draft.trim())
        }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Pair PC", fontSize = 16.sp) }
        if (code != null) {
            OutlinedButton(enabled = !saving, onClick = { save(null) },
                modifier = Modifier.heightIn(min = 48.dp)) { Text("Remove PC", fontSize = 16.sp) }
        }
    }
    error?.let { Text(it, color = LocalPalette.current.chartLow, fontSize = 13.sp) }
}

private val ClockMediaShape = GenericShape { size, _ ->
    val w = size.width
    val h = size.height
    val corner = minOf(w, h) * .32f
    val handle = corner * .26f
    moveTo(corner, 0f)
    lineTo(w - corner, 0f)
    cubicTo(w - handle, 0f, w, handle, w, corner)
    lineTo(w, h - corner)
    cubicTo(w, h - handle, w - handle, h, w - corner, h)
    lineTo(corner, h)
    cubicTo(handle, h, 0f, h - handle, 0f, h - corner)
    lineTo(0f, corner)
    cubicTo(0f, handle, handle, 0f, corner, 0f)
    close()
}

@Composable
internal fun ClockPcMedia(state: PcMediaState, onOpen: () -> Unit) {
    val p = LocalPalette.current
    val playback = state.playback?.takeIf { it.available }
    if (playback == null) {
        TextButton(onClick = onOpen) { Text("PC media", color = p.muted) }
        return
    }

    val scope = rememberCoroutineScope()
    Row(
        modifier = Modifier.width(344.dp)
            .background(p.text.copy(alpha = 0.055f), ClockMediaShape)
            .border(1.dp, p.text.copy(alpha = .12f), ClockMediaShape)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f)
                .clip(ClockMediaShape)
                .clickable(role = Role.Button, onClickLabel = "Open media", onClick = onOpen)
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
          state.art?.let {
            Image(it, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)))
          }
          Column(Modifier.padding(horizontal = 8.dp)) {
            Text(playback.title.ifBlank { "${playback.source.ifBlank { "PC" }} media" }, color = p.text,
                fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            val subtitle = if (state.commandFailed) "Command failed" else playback.artist
            if (subtitle.isNotBlank()) {
                Text(subtitle, color = if (state.commandFailed) p.chartHigh else p.muted,
                    fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
          }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ClockTransportButton("Previous", PcMediaAction.Previous, playback.canPrevious && !state.busy) {
                scope.launch { state.send(PcMediaAction.Previous) }
            }
            ClockTransportButton(if (playback.playing) "Pause" else "Play", PcMediaAction.Toggle,
                playback.canToggle && !state.busy, pausedGlyph = playback.playing) {
                scope.launch { state.send(PcMediaAction.Toggle) }
            }
            ClockTransportButton("Next", PcMediaAction.Next, playback.canNext && !state.busy) {
                scope.launch { state.send(PcMediaAction.Next) }
            }
        }
    }
}

@Composable
private fun ClockTransportButton(
    label: String,
    action: PcMediaAction,
    enabled: Boolean,
    pausedGlyph: Boolean = false,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val primary = action == PcMediaAction.Toggle
    Box(
        modifier = Modifier.size(48.dp)
            .clip(ClockMediaShape)
            .background(if (primary && enabled) p.text.copy(alpha = .14f) else Color.Transparent)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(24.dp)) {
            val color = p.text.copy(alpha = if (enabled) 1f else .32f)
            val width = size.width
            val height = size.height
            if (pausedGlyph) {
                for (left in listOf(.22f, .57f)) {
                    drawRect(color, Offset(width * left, height * .15f), Size(width * .2f, height * .7f))
                }
            } else {
                val reverse = action == PcMediaAction.Previous
                val base = if (reverse) .78f else .22f
                val tip = if (reverse) .25f else .75f
                drawPath(Path().apply {
                    moveTo(width * base, height * .14f)
                    lineTo(width * tip, height * .5f)
                    lineTo(width * base, height * .86f)
                    close()
                }, color)
                if (!primary) {
                    drawRect(color, Offset(width * (if (reverse) .12f else .76f), height * .16f),
                        Size(width * .12f, height * .68f))
                }
            }
        }
    }
}

/** The page left of the clock: PC media and buttons once paired, otherwise how to pair. */
@Composable
internal fun PcPage(state: PcMediaState?, code: String?, onSave: suspend (String?) -> Unit) {
    if (state != null) return PcScreen(state)
    val p = LocalPalette.current
    Column(
        Modifier.fillMaxSize().background(p.background).padding(horizontal = 32.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Connect a PC", color = p.text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "Control your PC's music and run its buttons from here. Open HomeDeck Companion on the PC, " +
                "enter this Echo Show's address and select Pair.",
            color = p.muted, fontSize = 16.sp,
        )
        val ip = com.homedeck.web.localIpv4(LocalContext.current)
        Text(ip ?: "Not on a network", color = p.text, fontSize = 40.sp, fontWeight = FontWeight.SemiBold)
        Text("Or paste the companion's pairing code:", color = p.muted, fontSize = 14.sp)
        PcSettings(code, onSave)
    }
}

@Composable
private fun PcScreen(state: PcMediaState, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val playback = state.playback?.takeIf { it.available }
    LaunchedEffect(state) { state.refreshButtons() }
    val compact = state.buttons.isNotEmpty()
    Column(
        modifier.fillMaxSize().background(p.background).padding(horizontal = 32.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(playback?.source?.takeIf { it.isNotBlank() }?.let { "$it on PC" } ?: "PC media",
                Modifier.weight(1f), color = p.text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            if (playback != null) {
                Text(if (playback.playing) "Playing" else "Paused",
                    color = if (playback.playing) p.chartInRange else p.muted, fontSize = 16.sp)
            }
        }
        val panel = RoundedCornerShape(24.dp)
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            Modifier.weight(1f).fillMaxHeight()
                .background(p.text.copy(alpha = 0.05f), panel)
                .border(1.dp, p.text.copy(alpha = 0.12f), panel)
                .padding(horizontal = if (compact) 22.dp else 32.dp, vertical = 22.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
          Row(horizontalArrangement = Arrangement.spacedBy(if (compact) 18.dp else 28.dp),
              verticalAlignment = Alignment.CenterVertically) {
            if (playback != null && !compact) state.art?.let {
                Image(it, contentDescription = "Album art", contentScale = ContentScale.Crop,
                    modifier = Modifier.size(220.dp).clip(RoundedCornerShape(18.dp)))
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (playback == null) {
                    Text(state.message, color = p.text, fontSize = 21.sp)
                } else {
                    // Beside the buttons there's less height, so the art sits next to the title, not above it.
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        if (compact) state.art?.let {
                            Image(it, contentDescription = "Album art", contentScale = ContentScale.Crop,
                                modifier = Modifier.size(72.dp).clip(RoundedCornerShape(12.dp)))
                        }
                        Column {
                            Text(playback.title.ifBlank { "Now playing" }, color = p.text,
                                fontSize = if (compact) 22.sp else 42.sp, lineHeight = if (compact) 26.sp else 46.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (playback.artist.isNotBlank()) {
                                Text(playback.artist, color = p.muted, fontSize = if (compact) 16.sp else 22.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    TransportRow(state, playback)
                    if (state.commandFailed) {
                        Text("The player did not accept the command.", color = p.chartHigh, fontSize = 16.sp)
                    }
                }
                VolumeRow(state)
            }
          }
        }
        if (compact) PcButtonGrid(state, Modifier.weight(1f).fillMaxHeight())
        }
    }
}

@Composable
private fun PcButtonGrid(state: PcMediaState, modifier: Modifier) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LazyVerticalGrid(GridCells.Fixed(2), Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.buttons, key = { it.id }) { button ->
                val tint = runCatching { Color(android.graphics.Color.parseColor(button.color)) }
                    .getOrDefault(p.text.copy(alpha = .12f))
                val shape = RoundedCornerShape(18.dp)
                Column(
                    Modifier.heightIn(min = 60.dp).clip(shape)
                        .background(tint.copy(alpha = if (state.pressing == button.id) .55f else .28f))
                        .border(1.dp, tint.copy(alpha = .6f), shape)
                        .clickable(enabled = state.pressing == null, role = Role.Button,
                            onClick = { scope.launch { state.press(button) } })
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        button.image?.let { state.pictures[it] }?.let {
                            Image(it, contentDescription = null, contentScale = ContentScale.Fit,
                                modifier = Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)))
                        }
                        Column {
                            Text(button.label, color = p.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (button.caption.isNotBlank()) {
                                Text(button.caption, color = p.muted, fontSize = 12.sp, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
        state.buttonError?.let { Text(it, color = p.chartHigh, fontSize = 15.sp) }
    }
}

/** PC volume, built in so it works whatever is playing, or with nothing playing. */
@Composable
private fun VolumeRow(state: PcMediaState) {
    val scope = rememberCoroutineScope()
    val p = LocalPalette.current
    val border = BorderStroke(1.dp, p.text.copy(alpha = 0.24f))
    val colors = ButtonDefaults.outlinedButtonColors(contentColor = p.text)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Volume", color = p.muted, fontSize = 15.sp, modifier = Modifier.weight(1f))
        for ((label, action) in listOf("−" to PcMediaAction.VolumeDown, "Mute" to PcMediaAction.Mute, "+" to PcMediaAction.VolumeUp)) {
            OutlinedButton(onClick = { scope.launch { state.send(action) } }, enabled = !state.busy, border = border, colors = colors,
                contentPadding = PaddingValues(horizontal = 14.dp), modifier = Modifier.heightIn(min = 48.dp)) {
                Text(label, fontSize = if (label == "Mute") 15.sp else 22.sp)
            }
        }
    }
}

@Composable
private fun TransportRow(state: PcMediaState, playback: PcPlayback) {
    val scope = rememberCoroutineScope()
    val p = LocalPalette.current
    val padding = PaddingValues(horizontal = 8.dp)
    val border = BorderStroke(1.dp, p.text.copy(alpha = 0.24f))
    val secondary = ButtonDefaults.outlinedButtonColors(contentColor = p.text)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // Equal widths, so all three fit beside the button grid as well as on their own.
        val button = Modifier.weight(1f).heightIn(min = 60.dp)
        OutlinedButton(contentPadding = padding, enabled = playback.canPrevious && !state.busy,
            onClick = { scope.launch { state.send(PcMediaAction.Previous) } },
            border = border, colors = secondary, modifier = button) { Text("Previous") }
        Button(enabled = playback.canToggle && !state.busy,
            onClick = { scope.launch { state.send(PcMediaAction.Toggle) } },
            colors = ButtonDefaults.buttonColors(containerColor = p.chartInRange, contentColor = p.background),
            contentPadding = padding, modifier = button) {
            Text(if (playback.playing) "Pause" else "Play", fontWeight = FontWeight.Bold)
        }
        OutlinedButton(contentPadding = padding, enabled = playback.canNext && !state.busy,
            onClick = { scope.launch { state.send(PcMediaAction.Next) } },
            border = border, colors = secondary, modifier = button) { Text("Next") }
    }
}
