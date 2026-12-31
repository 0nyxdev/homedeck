package com.homedeck.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** How far a finger moves for one notch of the PC's mouse wheel. */
private const val SCROLL_STEP_DP = 28

/** Whole wheel notches in [moved] px, and what is left over for the next move. */
internal fun wheelNotches(moved: Float, step: Float): Pair<Int, Float> = (moved / step).toInt().let { it to moved - it * step }

private const val CONNECTING = "Connecting to your PC…"

/** With the PC's screen kept, how often its picture is refreshed for when the page comes back. */
private const val KEPT_REFRESH_MS = 5_000L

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
 * A screen of the PC, asked for one picture at a time and only while [onPage]; with [keep], now and then on other pages
 * too, so it is there at once. A tap clicks there, holding right-clicks and moving up or down scrolls; sideways still
 * changes the page. [onLive] says whether there is a picture to look at.
 */
@Composable
internal fun MonitorPage(code: String?, onPage: () -> Boolean, keep: StateFlow<Boolean>, onLive: (Boolean) -> Unit) {
    val client = remember(code) { code?.let(PcPairing::parse)?.let { PcClient(it) } }
    val shown by rememberUpdatedState(onPage)
    val live by rememberUpdatedState(onLive)
    val picture = remember { mutableStateOf<ImageBitmap?>(null) }
    var message by remember { mutableStateOf(CONNECTING) }
    LaunchedEffect(client) {
        picture.value = null
        val decoder = PictureDecoder()
        suspend fun show(jpeg: ByteArray) {
            picture.value = withContext(Dispatchers.Default) { decoder.decode(jpeg) }
        }
        combine(snapshotFlow { shown() }, keep, ::Pair).collectLatest { (on, kept) ->
            live(false)
            message = CONNECTING
            // Unless it is kept, nothing of the PC's screen stays behind once it is off the page, or out of reach.
            if (!kept) picture.value = null
            if (client == null || !on && !kept) return@collectLatest
            while (true) {
                try {
                    if (!on) {
                        client.screen(0)?.let { show(it.second) }
                        delay(KEPT_REFRESH_MS)
                        continue
                    }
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
        val ratio = shape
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
        )
    }
}
