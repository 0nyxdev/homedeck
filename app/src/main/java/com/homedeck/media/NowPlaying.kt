package com.homedeck.media

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homedeck.settings.Settings
import com.homedeck.ui.LocalPalette
import com.homedeck.ui.NightPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/** What the PC plays, over the whole screen: its cover, its colours, and the words when there are any. */
@Composable
internal fun NowPlayingPage(state: PcMediaState?, settings: Settings, onPage: () -> Boolean) {
    val p = LocalPalette.current
    val playback = state?.playback?.takeIf { it.available }
    if (state == null || playback == null) {
        Box(Modifier.fillMaxSize().padding(horizontal = 60.dp), contentAlignment = Alignment.Center) {
            Text(
                if (state == null) "Connect your PC on the PC page, and what it plays shows here." else state.message,
                color = p.muted, fontSize = 20.sp, textAlign = TextAlign.Center,
            )
        }
        return
    }
    val art = state.art
    val night = p == NightPalette
    val look by produceState<Look?>(null, art) { value = art?.let { withContext(Dispatchers.Default) { look(it.asAndroidBitmap()) } } }
    val accent = if (night) p.text else look?.accent ?: p.text
    val now = rememberPageClock(onPage)
    Box(Modifier.fillMaxSize()) {
        // A little larger than the page, which is moved a few pixels now and then against burn-in.
        if (!night) Crossfade(look?.backdrop, Modifier.scale(1.04f), animationSpec = tween(900), label = "Now playing backdrop") { picture ->
            if (picture != null) {
                Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, filterQuality = FilterQuality.High)
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .52f)))
            }
        }
        if (settings.musicBars && settings.animationsEnabled) Bars(state.client, accent, Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(.42f)) {
            onPage() && state.playback?.playing == true
        }
        Row(
            Modifier.fillMaxSize().padding(start = 36.dp, end = 36.dp, top = 28.dp, bottom = 32.dp),
            horizontalArrangement = Arrangement.spacedBy(32.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            if (art != null) Image(
                art, null, Modifier.size(260.dp).clip(RoundedCornerShape(22.dp)), contentScale = ContentScale.Crop, alpha = if (night) .25f else 1f,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(playback.source, color = accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(
                    playback.title.ifBlank { "${playback.source.ifBlank { "PC" }} media" }, color = p.text, fontSize = 30.sp, lineHeight = 36.sp,
                    fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                val under = if (state.commandFailed) "The player did not accept that" else playback.artist
                if (under.isNotBlank()) Text(under, color = p.text.copy(alpha = .72f), fontSize = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (settings.musicLyrics) Words(state, playback, now, accent, onPage)
                Spacer(Modifier.height(4.dp))
                playback.durationMs?.let { Progress(state, it, now, accent) }
                Row(
                    Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically,
                ) { Transport(state, playback, 60.dp) }
            }
        }
    }
}

/** elapsedRealtime a few times a second, only while the page is on the screen. */
@Composable
private fun rememberPageClock(onPage: () -> Boolean): LongState {
    val now = remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val shown by rememberUpdatedState(onPage)
    LaunchedEffect(Unit) {
        snapshotFlow { shown() }.collectLatest { on ->
            while (on) {
                now.longValue = SystemClock.elapsedRealtime()
                delay(250)
            }
        }
    }
    return now
}

@Composable
private fun Progress(state: PcMediaState, length: Long, now: LongState, accent: Color) {
    val p = LocalPalette.current
    val seconds by remember(state) { derivedStateOf { (state.positionMs(now.longValue) ?: 0) / 1_000 } }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // Read while drawing, so the line moves without composing anything.
        Spacer(Modifier.fillMaxWidth().height(5.dp).drawBehind {
            val round = CornerRadius(size.height / 2)
            drawRoundRect(p.text.copy(alpha = .18f), cornerRadius = round)
            val part = if (length > 0) (state.positionMs(now.longValue) ?: 0).toFloat() / length else 0f
            drawRoundRect(accent, size = Size(size.width * part.coerceIn(0f, 1f), size.height), cornerRadius = round)
        })
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Text(clock(seconds), color = p.text.copy(alpha = .6f), fontSize = 13.sp)
            Text(clock(length / 1_000), color = p.text.copy(alpha = .6f), fontSize = 13.sp)
        }
    }
}

/** 61 is "1:01", 3661 is "1:01:01". */
internal fun clock(seconds: Long): String =
    if (seconds >= 3_600) "%d:%02d:%02d".format(seconds / 3_600, seconds / 60 % 60, seconds % 60) else "%d:%02d".format(seconds / 60, seconds % 60)

/** The line being sung and the next one. Takes no room for a song without words. */
@Composable
private fun Words(state: PcMediaState, playback: PcPlayback, now: LongState, accent: Color, onPage: () -> Boolean) {
    val p = LocalPalette.current
    var lines by remember { mutableStateOf<List<Line>>(emptyList()) }
    val shown by rememberUpdatedState(onPage)
    LaunchedEffect(playback.artId) {
        lines = emptyList()
        // Without both there is nothing to look up, and a film or a mix isn't a song.
        if (playback.artist.isBlank() || playback.title.isBlank() || (playback.durationMs ?: 0) > 15 * 60_000) return@LaunchedEffect
        snapshotFlow { shown() }.first { it }
        delay(1_200) // not for each song skipped past
        lines = try {
            finder.find(playback.artist, playback.title, playback.durationMs)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }
    if (lines.isEmpty() || playback.durationMs == null) return
    val at by remember(lines) { derivedStateOf { lines.at((state.positionMs(now.longValue) ?: 0) + 150) } }
    Column(Modifier.fillMaxWidth().height(76.dp), verticalArrangement = Arrangement.Center) {
        Text(
            lines.getOrNull(at)?.text?.ifBlank { "♪" } ?: "♪", color = accent, fontSize = 20.sp, lineHeight = 24.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        Text(
            lines.getOrNull(at + 1)?.text.orEmpty(), color = p.text.copy(alpha = .45f), fontSize = 16.sp, lineHeight = 22.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

private val finder by lazy { Lyrics() }

@Composable
private fun Bars(client: PcClient, colour: Color, modifier: Modifier, playing: () -> Boolean) {
    var levels by remember { mutableStateOf(ByteArray(LEVEL_BARS)) }
    val on by rememberUpdatedState(playing)
    LaunchedEffect(client) {
        snapshotFlow { on() }.collectLatest { listen ->
            while (listen) {
                val call = client.levels()
                try {
                    runInterruptible(Dispatchers.IO) {
                        call.execute().use { response ->
                            val source = response.body.source()
                            while (response.isSuccessful) levels = source.readByteArray(LEVEL_BARS.toLong())
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Gone for a moment, or an older companion, which has none.
                } finally {
                    call.cancel()
                    levels = ByteArray(LEVEL_BARS)
                }
                delay(5_000)
            }
        }
    }
    Spacer(modifier.drawBehind {
        val gap = 6.dp.toPx()
        val wide = (size.width - gap * (LEVEL_BARS + 1)) / LEVEL_BARS
        levels.forEachIndexed { i, level ->
            val tall = (level.toInt() and 0xff) / 255f * size.height
            if (tall > 0) drawRoundRect(
                colour.copy(alpha = .22f), Offset(gap + i * (wide + gap), size.height - tall), Size(wide, tall + wide), CornerRadius(wide / 4),
            )
        }
    })
}

/** What a cover gives the page: itself as a soft blur, and its strongest colour, bright enough to read. */
internal class Look(val backdrop: ImageBitmap, val accent: Color?)

private fun look(art: Bitmap): Look {
    val small = Bitmap.createScaledBitmap(art.copy(Bitmap.Config.ARGB_8888, false), LOOK, LOOK, true)
    var pixels = IntArray(LOOK * LOOK).also { small.getPixels(it, 0, LOOK, 0, 0, LOOK, LOOK) }
    val accent = accentOf(pixels)
    repeat(3) { pixels = blur(pixels) }
    return Look(Bitmap.createBitmap(pixels, LOOK, LOOK, Bitmap.Config.ARGB_8888).asImageBitmap(), accent?.let(::Color))
}

private const val LOOK = 32

/** Each pixel as the average of those around it. */
private fun blur(from: IntArray): IntArray = IntArray(from.size) { i ->
    val x = i % LOOK
    val y = i / LOOK
    var r = 0
    var g = 0
    var b = 0
    var n = 0
    for (v in maxOf(0, y - 2)..minOf(LOOK - 1, y + 2)) for (u in maxOf(0, x - 2)..minOf(LOOK - 1, x + 2)) {
        val c = from[v * LOOK + u]
        r += c shr 16 and 0xff
        g += c shr 8 and 0xff
        b += c and 0xff
        n++
    }
    0xff shl 24 or (r / n shl 16) or (g / n shl 8) or b / n
}

/** The colour there is most of, counting strong ones for more, lightened to read on a dark page. Null for a grey cover. */
internal fun accentOf(pixels: IntArray): Int? {
    val weight = FloatArray(12)
    val sum = Array(12) { FloatArray(3) }
    for (c in pixels) {
        val rgb = intArrayOf(c shr 16 and 0xff, c shr 8 and 0xff, c and 0xff)
        val high = rgb.max()
        val low = rgb.min()
        if (high - low < 40) continue
        val span = (high - low).toFloat()
        val hue = when (high) {
            rgb[0] -> (rgb[1] - rgb[2]) / span + 6
            rgb[1] -> (rgb[2] - rgb[0]) / span + 2
            else -> (rgb[0] - rgb[1]) / span + 4
        } % 6
        val at = (hue * 2).toInt().coerceIn(0, 11)
        val strength = span / 255 * (span / high)
        weight[at] += strength
        for (i in 0..2) sum[at][i] += rgb[i] * strength
    }
    val best = weight.indices.maxBy { weight[it] }
    if (weight[best] < pixels.size * .01f) return null
    val rgb = FloatArray(3) { sum[best][it] / weight[best] / 255 }
    // First as bright as the hue goes, then towards white until it can be read.
    val top = rgb.max()
    for (i in 0..2) rgb[i] /= top
    val light = .2126f * rgb[0] + .7152f * rgb[1] + .0722f * rgb[2]
    val white = ((.55f - light) / (1 - light)).coerceIn(0f, 1f)
    return rgb.fold(0xff) { all, v -> all shl 8 or ((v + (1 - v) * white) * 255).toInt().coerceIn(0, 255) }
}

/** Tells when music starts after a real pause and when it has really stopped, rather than between two songs. */
internal class MusicWatch {
    enum class Change { None, Started, Stopped }

    private var quietSince: Long? = null
    private var told = true

    fun see(playing: Boolean, now: Long): Change {
        val quiet = quietSince
        if (playing) {
            quietSince = null
            told = false
            return if (quiet != null && now - quiet >= 10_000) Change.Started else Change.None
        }
        if (quiet == null) quietSince = now
        else if (!told && now - quiet >= 45_000) {
            told = true
            return Change.Stopped
        }
        return Change.None
    }
}
