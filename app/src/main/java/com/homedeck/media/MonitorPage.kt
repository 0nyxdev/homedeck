package com.homedeck.media

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homedeck.ui.LocalPalette
import com.homedeck.ui.Skeleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How far a finger moves for one notch of the PC's mouse wheel. */
private const val SCROLL_STEP_DP = 28

/** Whole wheel notches in [moved] px, and what is left over for the next move. */
internal fun wheelNotches(moved: Float, step: Float): Pair<Int, Float> = (moved / step).toInt().let { it to moved - it * step }

private const val CONNECTING = "Connecting to your PC…"

/**
 * A screen of the PC, asked for one picture at a time and only while [onPage]. A tap clicks there, holding right-clicks
 * and moving up or down scrolls; sideways still changes the page. [onLive] says whether there is a picture.
 */
@Composable
internal fun MonitorPage(code: String?, onPage: () -> Boolean, onLive: (Boolean) -> Unit) {
    val client = remember(code) { code?.let(PcPairing::parse)?.let { PcClient(it) } }
    val shown by rememberUpdatedState(onPage)
    val live by rememberUpdatedState(onLive)
    var picture by remember { mutableStateOf<ImageBitmap?>(null) }
    var message by remember { mutableStateOf(CONNECTING) }
    LaunchedEffect(client) {
        snapshotFlow { shown() }.collectLatest { on ->
            // Nothing of the PC's screen stays behind once it is off the page, or out of reach.
            picture = null
            live(false)
            message = CONNECTING
            if (!on || client == null) return@collectLatest
            var last = 0L
            while (true) {
                try {
                    val (id, jpeg) = client.screen(last) ?: continue
                    picture = withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)?.asImageBitmap() }
                    last = id
                    live(true)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    picture = null
                    live(false)
                    last = 0
                    message = (e as? PcRefused)?.message ?: "Can't reach your PC. Is it on, with HomeDeck Companion running?"
                    delay(2_000)
                }
            }
        }
    }
    val scope = rememberCoroutineScope()
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        val image = picture
        if (image == null) {
            if (message == CONNECTING) Skeleton(Modifier.fillMaxSize(), onPage, RectangleShape)
            Text(message, Modifier.padding(horizontal = 60.dp), color = LocalPalette.current.muted, fontSize = 20.sp, textAlign = TextAlign.Center)
            return@Box
        }
        fun touch(at: Offset, width: Int, height: Int, action: String, lines: Int = 0) {
            // One that is lost or refused is simply done again by whoever is touching the screen.
            scope.launch { runCatching { client?.touchScreen(ScreenTouch(at.x / width, at.y / height, action, lines)) } }
        }
        Image(
            image, "PC screen",
            Modifier.aspectRatio(image.width / image.height.toFloat())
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
            contentScale = ContentScale.FillBounds,
        )
    }
}
