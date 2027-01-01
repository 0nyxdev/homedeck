package com.homedeck.media

import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLengthReject
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.toColorInt
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.homedeck.ui.LocalPalette
import com.homedeck.ui.Skeleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** Decodes artwork downsampled to about 512 px, so a large cover never costs much memory. */
private suspend fun decodeArt(bytes: ByteArray): ImageBitmap? = withContext(Dispatchers.Default) {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 512) sample *= 2
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        ?.asImageBitmap()
}

private const val ART_TRIES = 3

/** Null when [fetch] fails. Unlike runCatching, cancellation still cancels. */
private suspend fun <T> orNull(fetch: suspend () -> T): T? = try {
    fetch()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

private const val CONNECTING = "Connecting to PC…"

internal class PcMediaState(val client: PcClient) {
    private val requests = Mutex()
    var playback by mutableStateOf<PcPlayback?>(null)
        private set
    var message by mutableStateOf(CONNECTING)
        private set
    /** Not heard from yet, rather than out of reach. */
    val loading get() = message == CONNECTING
    /** Nothing answers at the PC's address: it's asleep, off, or not running the companion. */
    var unreachable by mutableStateOf(false)
        private set
    var commandFailed by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var art by mutableStateOf<ImageBitmap?>(null)
        private set
    /** Where the track was, and when that was so. */
    private var heard by mutableStateOf(0L to 0L)

    /** How far into the track it is at [now], of elapsedRealtime; null when the player doesn't say. */
    fun positionMs(now: Long): Long? {
        val length = playback?.takeIf { it.positionMs != null }?.durationMs ?: return null
        return (heard.first + if (playback?.playing == true) now - heard.second else 0).coerceIn(0, length)
    }

    private fun hear(new: PcPlayback) {
        val now = SystemClock.elapsedRealtime()
        val at = new.positionMs ?: return
        // Players are a little off each time they say; following that would make the lyrics and the line jitter.
        val expected = if (new.artId == playback?.artId && new.playing == playback?.playing) positionMs(now) else null
        if (expected == null || abs(expected - at) > 700) heard = at to now
    }

    /** The track [art] belongs to. */
    private var artId = ""
    private var artAsked = ""
    private var artTries = 0
    var buttons by mutableStateOf<List<PcButton>>(emptyList())
        private set
    /** Id of the button running now, so it shows feedback and is not pressed twice. */
    var pressing by mutableStateOf<String?>(null)
        private set
    var buttonError by mutableStateOf<String?>(null)
        private set
    /** Id of the button that just ran, shown as done for a moment. */
    var done by mutableStateOf<String?>(null)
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
            orNull { client.buttonImage(b.id)?.let { decodeArt(it) } }?.let { pictures[hash] = it }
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
            return
        } finally {
            pressing = null
        }
        done = button.id
        if (button.active != null) refreshButtons() // a toggle: show its new state now
        delay(1_200)
        if (done == button.id) done = null
    }

    suspend fun refresh() = requests.withLock { refreshPlayback() }

    private suspend fun refreshPlayback() {
        try {
            client.playback().let { hear(it); playback = it }
            unreachable = false
            message = if (playback?.available == true) "" else "Nothing is playing on your PC."
            val id = playback?.artId.orEmpty()
            if (id != artId) {
                // A fetch that failed, or was cut short by leaving the page, is tried again; a picture that never comes is given up on.
                if (id != artAsked) artTries = 0
                artAsked = id
                artTries++
                var answered = id.isEmpty()
                art = if (answered) null else orNull { client.art().also { answered = true }?.let { decodeArt(it) } }
                if (answered || artTries >= ART_TRIES) artId = id
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            playback = null
            unreachable = isUnreachable(e)
            // The app finds the PC again by itself if DHCP moved it, so this only asks for something if it stays away.
            message = "Reconnecting to your PC… Check that it's on and HomeDeck Companion is running."
        }
    }

    suspend fun send(action: PcMediaAction) {
        if (busy) return
        busy = true
        commandFailed = false
        // Flip play/pause at once; the refresh after the command confirms or corrects it.
        if (action == PcMediaAction.Toggle) {
            val now = SystemClock.elapsedRealtime()
            positionMs(now)?.let { heard = it to now }
            playback = playback?.let { it.copy(playing = !it.playing) }
        }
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
internal fun rememberPcMedia(code: String?, pollEveryMs: () -> Long?): PcMediaState? {
    val state = remember(code) { code?.let(PcPairing::parse)?.let { PcMediaState(PcClient(it)) } }
    val lifecycle = (LocalContext.current as LifecycleOwner).lifecycle
    // [pollEveryMs] (null: not shown) is read in a snapshot flow, not in composition, so a page change does not recompose the caller.
    LaunchedEffect(state, lifecycle) {
        if (state == null) return@LaunchedEffect
        snapshotFlow(pollEveryMs).collectLatest { every ->
            if (every != null) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                // Buttons on arrival and every few seconds, so ones added in the companion show up.
                var tick = 0
                while (true) {
                    if (tick++ % 5 == 0) state.refreshButtons()
                    if (!state.busy) state.refresh()
                    delay(every)
                }
            }
        }
    }
    return state
}

@Composable
internal fun PcSettings(code: String?, onSave: suspend (String?) -> Unit) {
    val scope = rememberCoroutineScope()
    val draft = rememberTextFieldState()
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun save(value: String?) {
        saving = true
        scope.launch {
            try {
                onSave(value)
                draft.clearText()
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
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f),
    )
    OutlinedSecureTextField(
        state = draft,
        inputTransformation = InputTransformation.maxLengthReject(512),
        placeholder = { Text("PC pairing code", fontSize = 16.sp) },
        textStyle = TextStyle(fontSize = 16.sp),
        modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val typed = draft.text.toString()
        Button(enabled = typed.isNotBlank() && !saving, onClick = {
            if (PcPairing.parse(typed) == null) error = "Paste the complete HTTPS pairing code from the PC."
            else save(typed.trim())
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

    Row(
        modifier = Modifier.width(440.dp)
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
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Transport(state, playback) }
    }
}

/** Previous, play/pause and next for [playback]. Not greyed while a press is sent: that flickered; [PcMediaState.send] drops repeats. */
@Composable
internal fun Transport(state: PcMediaState, playback: PcPlayback, size: Dp = 48.dp) {
    val scope = rememberCoroutineScope()
    ClockTransportButton("Previous", PcMediaAction.Previous, playback.canPrevious, size) {
        scope.launch { state.send(PcMediaAction.Previous) }
    }
    ClockTransportButton(if (playback.playing) "Pause" else "Play", PcMediaAction.Toggle,
        playback.canToggle, size, pausedGlyph = playback.playing) {
        scope.launch { state.send(PcMediaAction.Toggle) }
    }
    ClockTransportButton("Next", PcMediaAction.Next, playback.canNext, size) {
        scope.launch { state.send(PcMediaAction.Next) }
    }
}

@Composable
private fun ClockTransportButton(
    label: String,
    action: PcMediaAction,
    enabled: Boolean,
    size: Dp,
    pausedGlyph: Boolean = false,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val primary = action == PcMediaAction.Toggle
    Box(
        modifier = Modifier.size(size)
            .clip(ClockMediaShape)
            .background(if (primary && enabled) p.text.copy(alpha = .14f) else Color.Transparent)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(size / 2)) {
            val color = p.text.copy(alpha = if (enabled) 1f else .32f)
            val width = this.size.width
            val height = this.size.height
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

/** The page left of the clock: PC buttons and volume once paired, otherwise finds the PC and pairs. */
@Composable
internal fun PcPage(state: PcMediaState?, code: String?, onSave: suspend (String?) -> Unit, macs: List<String> = emptyList(), onPage: () -> Boolean = { true }) {
    if (state != null) return PcScreen(state, macs, onPage)
    val p = LocalPalette.current
    val context = LocalContext.current
    val ip = remember { localIpv4(context) }
    // The pager keeps every page composed, so the search only runs while this page is on screen.
    val visible by remember { derivedStateOf(onPage) }
    var search by remember { mutableIntStateOf(0) }
    var found by remember { mutableStateOf(listOf<FoundPc>()) }
    var searching by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf<FoundPc?>(null) }
    var autoAsked by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var byCode by remember { mutableStateOf(false) }
    LaunchedEffect(visible, search, code) {
        if (!visible || code != null) return@LaunchedEffect
        found = emptyList()
        searching = true
        try {
            PcDiscovery.find(ip).collect { pc ->
                // One PC with two network cards answers twice; its certificate tells.
                if (found.none { it.fingerprint == pc.fingerprint }) found = found + pc
                // The first PC found is asked straight away; most homes have one.
                if (!autoAsked && asking == null && !byCode) {
                    autoAsked = true
                    asking = pc
                }
            }
        } finally {
            searching = false
        }
    }
    LaunchedEffect(asking) {
        val pc = asking ?: return@LaunchedEffect
        error = null
        try {
            onSave(PcDiscovery.pair(pc, "Echo Show"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "Pairing failed."
            asking = null
        }
    }
    Column(
        Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Connect a PC", Modifier.weight(1f), color = p.text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            if (byCode) TextButton(onClick = { byCode = false }) { Text("Find the PC instead", fontSize = 15.sp) }
        }
        if (byCode) {
            ManualPair(ip, onFound = { byCode = false; asking = it })
            PcSettings(code, onSave)
            return@Column
        }
        val pc = asking
        when {
            pc != null -> {
                Text("Select Allow on ${pc.name}", color = p.text, fontSize = 34.sp, fontWeight = FontWeight.SemiBold)
                Text("HomeDeck Companion is asking on the PC now.", color = p.muted, fontSize = 16.sp)
                OutlinedButton(onClick = { asking = null }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Cancel", fontSize = 16.sp) }
            }
            found.isEmpty() && searching -> {
                Text("Looking for your PC…", color = p.text, fontSize = 34.sp, fontWeight = FontWeight.SemiBold)
                Text("Make sure HomeDeck Companion is running on it.", color = p.muted, fontSize = 16.sp)
            }
            else -> {
                Text(if (found.isEmpty()) "No PC found" else "Choose your PC", color = p.text, fontSize = 34.sp, fontWeight = FontWeight.SemiBold)
                if (found.isEmpty()) Text("Make sure HomeDeck Companion is running on the PC and it's on this network. If it already has an Echo Show, select Pair an Echo Show in its tray menu.", color = p.muted, fontSize = 16.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    found.take(3).forEach { f ->
                        Button(onClick = { asking = f }, modifier = Modifier.heightIn(min = 48.dp)) { Text(f.name, fontSize = 16.sp) }
                    }
                    if (!searching) OutlinedButton(onClick = { search++ }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Search again", fontSize = 16.sp) }
                }
            }
        }
        error?.let { Text(it, color = p.chartLow, fontSize = 15.sp) }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = { byCode = true }) { Text("Pair another way", fontSize = 15.sp) }
    }
}

/** Typing the PC's address, for when it's on a range the search doesn't cover. The PC still has to Allow. */
@Composable
private fun ManualPair(ip: String?, onFound: (FoundPc) -> Unit) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Text("On the PC, select Other ways to pair in HomeDeck Companion and type this Echo Show's address${ip?.let { ", $it" } ?: ""}. If the PC's firewall lets this Echo Show in, you can type the PC's address here instead.", color = p.muted, fontSize = 15.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = address,
            onValueChange = { if (it.length <= 64) address = it },
            placeholder = { Text("e.g. 192.168.1.20", fontSize = 16.sp) },
            textStyle = TextStyle(fontSize = 16.sp),
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        Button(enabled = address.isNotBlank() && !checking, onClick = {
            checking = true
            error = null
            scope.launch {
                try {
                    PcDiscovery.lookup(address)?.let(onFound) ?: run { error = "HomeDeck Companion isn't answering at ${address.trim()}." }
                } finally {
                    checking = false
                }
            }
        }, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (checking) "Checking…" else "Connect", fontSize = 16.sp) }
    }
    error?.let { Text(it, color = p.chartLow, fontSize = 15.sp) }
}

@Composable
private fun PcScreen(state: PcMediaState, macs: List<String>, onPage: () -> Boolean, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Column(
        // Bottom padding clears the page dots.
        modifier.fillMaxSize().padding(start = 32.dp, end = 32.dp, top = 20.dp, bottom = 34.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("PC", Modifier.weight(1f), color = p.text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            VolumeControl(state)
        }
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            // The companion's Buttons tab can turn the music card off; the buttons then take the width.
            val card = state.playback?.hideCard != true
            if (state.loading) Skeleton(Modifier.width(300.dp).fillMaxHeight(), onPage, RoundedCornerShape(24.dp))
            else if (card) NowPlaying(state, macs, Modifier.width(300.dp).fillMaxHeight())
            if (state.loading && state.buttons.isEmpty()) Column(Modifier.weight(1f), Arrangement.spacedBy(10.dp)) {
                repeat(3) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { repeat(2) { Skeleton(Modifier.weight(1f).height(84.dp), onPage) } }
                }
            } else if (state.buttons.isEmpty()) {
                Text("Add buttons in HomeDeck Companion on the PC. They appear here.", color = p.muted, fontSize = 17.sp,
                    modifier = Modifier.weight(1f).padding(top = 8.dp))
            } else {
                PcButtonGrid(state, if (card) 2 else 3, Modifier.weight(1f).fillMaxHeight())
            }
        }
        if (state.commandFailed) Text("The PC did not respond to that.", color = p.chartHigh, fontSize = 15.sp)
    }
}

private const val WAKING = "Waking your PC…"
private const val WAKE_MS = 60_000L

/** What the PC is playing, large, with its controls; or why nothing shows. */
@Composable
private fun NowPlaying(state: PcMediaState, macs: List<String>, modifier: Modifier) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var waking by remember { mutableStateOf<String?>(null) }
    val asleep = state.unreachable && macs.isNotEmpty()
    LaunchedEffect(state.unreachable) { if (!state.unreachable) waking = null }
    val playback = state.playback?.takeIf { it.available }
    Column(
        modifier.clip(RoundedCornerShape(24.dp)).background(p.text.copy(alpha = .06f)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(104.dp).clip(RoundedCornerShape(16.dp)).background(p.text.copy(alpha = .08f)),
            contentAlignment = Alignment.Center) {
            val art = state.art
            if (playback != null && art != null) {
                Image(art, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Text("♪", color = p.muted, fontSize = 48.sp)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(playback?.title?.ifBlank { "${playback.source.ifBlank { "PC" }} media" } ?: "Nothing playing",
                color = p.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(playback?.artist ?: waking.takeIf { asleep } ?: state.message, color = p.muted, fontSize = 15.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        if (playback != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) { Transport(state, playback) }
        else if (asleep) Button(enabled = waking != WAKING, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), onClick = {
            waking = WAKING
            scope.launch {
                if (wakePc(context, macs)) {
                    delay(WAKE_MS)
                    waking = "No answer yet. Sign in if the PC was shut down, and check Wake on LAN is on in its BIOS."
                } else waking = "Couldn't send that. Check this Echo Show's Wi-Fi."
            }
        }) { Text("Wake PC", fontSize = 16.sp) }
    }
}

/** Indices of tiles by row, in order; a half-width tile takes one of [units], others two. Matches `layout` in the companion's preview. */
internal fun packRows(half: List<Boolean>, units: Int): List<List<Int>> {
    val rows = mutableListOf<MutableList<Int>>()
    var used = units
    half.forEachIndexed { i, h ->
        val width = if (h) 1 else 2
        if (used + width > units) {
            rows += mutableListOf<Int>()
            used = 0
        }
        rows.last() += i
        used += width
    }
    return rows
}

@Composable
private fun PcButtonGrid(state: PcMediaState, columns: Int, modifier: Modifier) {
    val p = LocalPalette.current
    val gap = 10.dp
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BoxWithConstraints(Modifier.weight(1f)) {
            val narrow = (maxWidth - gap * (columns * 2 - 1)) / (columns * 2)
            val buttons = state.buttons
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(gap)) {
                items(packRows(buttons.map { it.half }, columns * 2)) { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                        for (i in row) {
                            val button = buttons[i]
                            key(button.id) {
                                PcButtonTile(state, button, Modifier.width(if (button.half) narrow else narrow * 2 + gap).heightIn(min = 84.dp))
                            }
                        }
                    }
                }
            }
        }
        state.buttonError?.let { Text(it, color = p.chartHigh, fontSize = 15.sp) }
    }
}

@Composable
private fun PcButtonTile(state: PcMediaState, button: PcButton, modifier: Modifier) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    // A muted microphone is red whatever colour the button was given.
    val tint = if (button.active == true) p.alarm else runCatching { Color(button.color.toColorInt()) }
        .getOrDefault(p.text.copy(alpha = .12f))
    val shape = RoundedCornerShape(16.dp)
    val tile = modifier.clip(shape)
        .background(tint.copy(alpha = if (state.pressing == button.id) .55f else .28f))
        .border(1.dp, tint.copy(alpha = .6f), shape)
        .clickable(enabled = state.pressing == null, role = Role.Button, onClick = { scope.launch { state.press(button) } })
    val picture = button.image?.let { state.pictures[it] }
    // Feedback in place of the caption: running, then a tick once the PC confirms.
    val (caption, colour) = when (button.id) {
        state.pressing -> "Running…" to p.text
        state.done -> "Done ✓" to p.ok
        else -> when (button.active) {
            true -> "Muted" to p.text
            false -> "Live" to p.muted
            null -> button.caption to p.muted
        }
    }
    if (button.half) {
        Column(tile.padding(horizontal = 8.dp, vertical = 6.dp), Arrangement.spacedBy(2.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            picture?.let {
                Image(it, contentDescription = null, contentScale = ContentScale.Fit,
                    modifier = Modifier.size(28.dp).clip(RoundedCornerShape(6.dp)))
            }
            Text(button.label, color = p.text, fontSize = 16.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center, maxLines = if (picture == null) 2 else 1, overflow = TextOverflow.Ellipsis)
            if (caption.isNotBlank()) Text(caption, color = colour, fontSize = 13.sp, lineHeight = 16.sp, maxLines = 1)
        }
    } else {
        Row(tile.padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            picture?.let {
                Image(it, contentDescription = null, contentScale = ContentScale.Fit,
                    modifier = Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)))
            }
            Column {
                Text(button.label, color = p.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (caption.isNotBlank()) Text(caption, color = colour, fontSize = 13.sp, maxLines = 1)
            }
        }
    }
}

/** PC volume: mute, and a − / + pair. Works whatever is playing. */
@Composable
private fun VolumeControl(state: PcMediaState) {
    val scope = rememberCoroutineScope()
    val p = LocalPalette.current
    val shape = RoundedCornerShape(24.dp)
    val muted = state.playback?.muted == true
    @Composable
    fun Key(description: String, action: PcMediaAction, content: @Composable () -> Unit) = Box(
        Modifier.size(56.dp, 48.dp)
            .clickable(enabled = !state.busy, role = Role.Button, onClick = { scope.launch { state.send(action) } })
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { content() }
    @Composable
    fun Key(label: String, description: String, action: PcMediaAction) =
        Key(description, action) { Text(label, color = p.text, fontSize = 24.sp) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        // Shows the PC's state: a struck-through speaker while muted, and tapping it unmutes.
        Box(Modifier.clip(shape).background(if (muted) p.warn.copy(alpha = .18f) else Color.Transparent)
            .border(1.dp, if (muted) p.warn else p.text.copy(alpha = .24f), shape)) {
            Key(if (muted) "Unmute PC" else "Mute PC", PcMediaAction.Mute) { SpeakerGlyph(muted, if (muted) p.warn else p.text) }
        }
        Row(Modifier.clip(shape).border(1.dp, p.text.copy(alpha = .24f), shape), verticalAlignment = Alignment.CenterVertically) {
            Key("−", "Volume down", PcMediaAction.VolumeDown)
            Box(Modifier.size(1.dp, 28.dp).background(p.text.copy(alpha = .24f)))
            Key("+", "Volume up", PcMediaAction.VolumeUp)
        }
    }
}

/** A speaker with sound waves, or with a cross when muted. */
@Composable
private fun SpeakerGlyph(muted: Boolean, color: Color) = Canvas(Modifier.size(26.dp)) {
    val w = size.width
    val h = size.height
    drawPath(Path().apply {
        moveTo(w * .08f, h * .36f); lineTo(w * .28f, h * .36f); lineTo(w * .52f, h * .14f)
        lineTo(w * .52f, h * .86f); lineTo(w * .28f, h * .64f); lineTo(w * .08f, h * .64f); close()
    }, color)
    val stroke = Stroke(width = w * .08f, cap = StrokeCap.Round)
    if (muted) {
        drawLine(color, Offset(w * .66f, h * .36f), Offset(w * .94f, h * .64f), stroke.width, StrokeCap.Round)
        drawLine(color, Offset(w * .94f, h * .36f), Offset(w * .66f, h * .64f), stroke.width, StrokeCap.Round)
    } else {
        for (r in listOf(.2f, .36f)) {
            drawArc(color, -50f, 100f, false, Offset(w * .5f - w * r, h * .5f - h * r), Size(w * r * 2, h * r * 2), style = stroke)
        }
    }
}
