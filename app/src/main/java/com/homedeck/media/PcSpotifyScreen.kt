package com.homedeck.media

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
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

internal class PcMediaState(private val client: PcSpotifyClient) {
    private val requests = Mutex()
    var playback by mutableStateOf<PcPlayback?>(null)
        private set
    var message by mutableStateOf("Connecting to PC…")
        private set
    var busy by mutableStateOf(false)
        private set

    suspend fun refresh() = requests.withLock { refreshPlayback() }

    private suspend fun refreshPlayback() {
        try {
            playback = client.playback()
            message = if (playback?.available == true) "" else "Start playback in Spotify on your PC."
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
        try {
            requests.withLock {
                client.send(action)
                refreshPlayback()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            message = "Spotify did not accept the command."
        } finally {
            busy = false
        }
    }
}

@Composable
internal fun rememberPcMedia(code: String?, visible: Boolean): PcMediaState? {
    val state = remember(code) { code?.let(PcSpotifyPairing::parse)?.let { PcMediaState(PcSpotifyClient(it)) } }
    val lifecycle = (LocalContext.current as LifecycleOwner).lifecycle
    LaunchedEffect(state, visible, lifecycle) {
        if (state == null || !visible) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                if (!state.busy) state.refresh()
                delay(2_000)
            }
        }
    }
    return state
}

@Composable
internal fun PcSpotifySettings(code: String?, onSave: suspend (String?) -> Unit) {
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
    Text("Spotify on PC", fontSize = 22.sp)
    Text(if (code == null) "Run the HomeDeck companion on your Windows PC and paste its pairing code."
        else "PC paired. Use Spotify from the clock screen.")
    OutlinedTextField(
        value = draft,
        onValueChange = { if (it.length <= 512) draft = it },
        label = { Text("PC pairing code") },
        visualTransformation = PasswordVisualTransformation(),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(enabled = draft.isNotBlank() && !saving, onClick = {
            if (PcSpotifyPairing.parse(draft) == null) error = "Paste the complete HTTPS pairing code from the PC."
            else save(draft.trim())
        }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Pair PC") }
        if (code != null) {
            OutlinedButton(enabled = !saving, onClick = { save(null) },
                modifier = Modifier.heightIn(min = 48.dp)) { Text("Remove PC") }
        }
    }
    error?.let { Text(it, color = LocalPalette.current.chartLow) }
}

@Composable
internal fun ClockPcMedia(state: PcMediaState, onOpen: () -> Unit) {
    val p = LocalPalette.current
    Column(
        modifier = Modifier.widthIn(max = 395.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        val playback = state.playback?.takeIf { it.available }
        if (playback != null) {
            Text(playback.title.ifBlank { "Spotify on PC" }, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            TransportRow(state, playback)
        }
        TextButton(onClick = onOpen, modifier = Modifier.heightIn(min = 48.dp)) { Text("Spotify") }
    }
}

@Composable
internal fun PcSpotifyScreen(state: PcMediaState, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Box(modifier.fillMaxSize().background(p.background).padding(20.dp)) {
        TextButton(onClick = onBack, modifier = Modifier.align(Alignment.TopStart).heightIn(min = 48.dp)) { Text("Back") }
        Column(
            modifier = Modifier.align(Alignment.Center).widthIn(max = 580.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Spotify on PC", color = p.muted, fontSize = 24.sp)
            state.playback?.takeIf { it.available }?.let { playback ->
                Text(playback.title.ifBlank { "Now playing" }, color = p.text,
                    fontSize = 38.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (playback.artist.isNotBlank()) Text(playback.artist, color = p.muted, fontSize = 22.sp)
                TransportRow(state, playback)
            }
            if (state.message.isNotEmpty()) Text(state.message, color = p.muted, fontSize = 18.sp)
        }
    }
}

@Composable
private fun TransportRow(state: PcMediaState, playback: PcPlayback) {
    val scope = rememberCoroutineScope()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(enabled = playback.canPrevious && !state.busy,
            onClick = { scope.launch { state.send(PcMediaAction.Previous) } },
            modifier = Modifier.heightIn(min = 48.dp)) { Text("Previous") }
        Button(enabled = playback.canToggle && !state.busy,
            onClick = { scope.launch { state.send(PcMediaAction.Toggle) } },
            modifier = Modifier.heightIn(min = 48.dp)) { Text(if (playback.playing) "Pause" else "Play") }
        OutlinedButton(enabled = playback.canNext && !state.busy,
            onClick = { scope.launch { state.send(PcMediaAction.Next) } },
            modifier = Modifier.heightIn(min = 48.dp)) { Text("Next") }
    }
}