package com.homedeck.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.homedeck.ui.LocalPalette
import com.homedeck.ui.Skeleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/** How far a finger moves for one notch of the PC's mouse wheel. */
private const val SCROLL_STEP_DP = 28

/** Whole wheel notches in [moved] px, and what is left over for the next move. */
internal fun wheelNotches(moved: Float, step: Float): Pair<Int, Float> = (moved / step).toInt().let { it to moved - it * step }

private const val CONNECTING = "Connecting to your PC…"

/**
 * Decodes pictures into three bitmaps in turn, as a new one each time would keep the memory clean-up busy: one is on
 * the screen, one may still be on its way off it, and one is free.
 */
private class PictureDecoder {
    private val turns = arrayOfNulls<Bitmap>(3)
    private var turn = 0

    fun decode(jpeg: ByteArray): ImageBitmap? {
        turn = (turn + 1) % turns.size
        val options = BitmapFactory.Options().apply { inMutable = true; inBitmap = turns[turn] }
        turns[turn] = try {
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options)
        } catch (_: IllegalArgumentException) { // a bigger picture than before
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options.apply { inBitmap = null })
        }
        return turns[turn]?.asImageBitmap()
    }
}

/**
 * A screen of the PC, requested only while [onPage]. In JPEG mode, [keep] retains the last picture on return
 * while the first new picture arrives. A tap clicks there, holding right-clicks and moving up or down scrolls;
 * sideways still changes the page. [onLive] says whether the page has received a picture since it became visible.
 */
@Composable
internal fun MonitorPage(code: String?, onPage: () -> Boolean, keep: StateFlow<Boolean>, onLive: (Boolean) -> Unit) {
    val client = remember(code) { code?.let(PcPairing::parse)?.let { PcClient(it) } }
    val shown by rememberUpdatedState(onPage)
    val live by rememberUpdatedState(onLive)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val picture = remember { mutableStateOf<ImageBitmap?>(null) }
    val hardwareDecoder = remember { hardwareAvcDecoder() }
    var videoActive by remember(client) { mutableStateOf(false) }
    var videoReady by remember(client) { mutableStateOf(false) }
    var videoRatio by remember(client) { mutableStateOf(2f) }
    var videoSurface by remember(client) { mutableStateOf<Surface?>(null) }
    var message by remember { mutableStateOf(CONNECTING) }
    LaunchedEffect(client, lifecycle) {
        picture.value = null
        val decoder = PictureDecoder()
        suspend fun show(jpeg: ByteArray) {
            picture.value = withContext(Dispatchers.Default) { decoder.decode(jpeg) }
        }
        combine(snapshotFlow { shown() }, lifecycle.currentStateFlow, keep) { onPage, state, kept ->
            (onPage && state.isAtLeast(Lifecycle.State.STARTED)) to kept
        }.collectLatest { (on, kept) ->
            live(false)
            videoReady = false
            videoActive = false
            message = CONNECTING
            // Unless it is kept, nothing of the PC's screen stays behind once it is off the page, or out of reach.
            if (!kept) picture.value = null
            if (client == null || !on) return@collectLatest
            if (hardwareDecoder != null) {
                videoActive = true
                try {
                    val surface = withTimeoutOrNull(1_500) { snapshotFlow { videoSurface }.filterNotNull().first() }
                    if (surface != null) {
                        for (attempt in 0..1) {
                            try {
                                playPcScreenVideo(
                                    client.screenVideo(), hardwareDecoder, surface,
                                    onSize = { width, height -> videoRatio = width / height.toFloat() },
                                    onFrame = { _, _ ->
                                        if (!videoReady) {
                                            videoReady = true
                                            picture.value = null
                                            live(true)
                                        }
                                    },
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                // If the stream worked, retry once after a display change or network interruption.
                            }
                            if (!videoReady) break
                            videoReady = false
                            live(false)
                        }
                    }
                } finally {
                    videoActive = false
                }
            }
            while (true) {
                try {
                    coroutineScope {
                        // The next picture travels while this one is decoded; if that takes longer, only the newest is shown.
                        val pictures = Channel<ByteArray>(Channel.CONFLATED)
                        launch {
                            for (jpeg in pictures) {
                                show(jpeg)
                                live(true)
                            }
                        }
                        var last = 0L
                        while (true) {
                            val (id, jpeg) = client.screen(last) ?: continue
                            last = id
                            pictures.send(jpeg)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    picture.value = null
                    live(false)
                    message = (e as? PcRefused)?.message ?: "Can't reach your PC. Is it on, with HomeDeck Companion running?"
                    delay(2_000)
                }
            }
        }
    }
    // The picture itself is only read while drawing, so a new one composes nothing.
    val shape by remember { derivedStateOf { picture.value?.let { it.width / it.height.toFloat() } } }
    val scope = rememberCoroutineScope()
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        val ratio = if (videoActive) videoRatio else shape
        if (ratio == null) {
            if (message == CONNECTING) Skeleton(Modifier.fillMaxSize(), onPage, RectangleShape)
            Text(message, Modifier.padding(horizontal = 60.dp), color = LocalPalette.current.muted, fontSize = 20.sp, textAlign = TextAlign.Center)
            return@Box
        }
        fun touch(at: Offset, width: Int, height: Int, action: String, lines: Int = 0) {
            // One that is lost or refused is simply done again by whoever is touching the screen.
            scope.launch { runCatching { client?.touchScreen(ScreenTouch(at.x / width, at.y / height, action, lines)) } }
        }
        Box(
            Modifier.aspectRatio(ratio)
                .semantics { contentDescription = "PC screen" }
                .drawBehind { picture.value?.let { drawImage(it, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt())) } }
                .pointerInput(client) {
                    detectTapGestures(
                        onLongPress = { touch(it, size.width, size.height, "hold") },
                        onTap = { touch(it, size.width, size.height, "tap") },
                    )
                }
                .pointerInput(client) {
                    var moved = 0f
                    detectVerticalDragGestures(onDragStart = { moved = 0f }) { change, by ->
                        val (notches, rest) = wheelNotches(moved + by, SCROLL_STEP_DP.dp.toPx())
                        moved = rest
                        if (notches != 0) touch(change.position, size.width, size.height, "scroll", notches)
                    }
                },
        ) {
            if (videoActive) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        TextureView(context).apply {
                            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                private var surface: Surface? = null

                                override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                                    surface = Surface(texture).also { videoSurface = it }
                                }

                                override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                                    if (videoSurface === surface) videoSurface = null
                                    surface?.release()
                                    surface = null
                                    return true
                                }

                                override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit
                                override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
                            }
                        }
                    },
                )
                if (!videoReady && picture.value == null) {
                    Text(message, Modifier.align(Alignment.Center), color = LocalPalette.current.muted, fontSize = 20.sp)
                }
            }
        }
    }
}
