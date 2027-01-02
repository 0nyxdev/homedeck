package com.homedeck.ui.clock

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import com.homedeck.settings.ClockBackdrop
import com.homedeck.settings.Settings
import com.homedeck.ui.LocalPalette
import com.homedeck.ui.NightPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Darkens a picture so the time stays easy to read over any of them; more on pages with small text. */
private const val SCRIM = 0.35f
private const val PAGE_SCRIM = 0.6f

/**
 * A page over the background, if it has one. Grey text is hard to read over a picture, so there it moves most of the
 * way to the main text colour.
 */
@Composable
internal fun PageBackground(settings: Settings, page: String, picture: ImageBitmap?, visible: () -> Boolean, content: @Composable BoxScope.() -> Unit) {
    val style = if (page in settings.backgroundPages) settings.clockBackdrop else ClockBackdrop.NONE
    val p = LocalPalette.current
    Box(Modifier.fillMaxSize()) {
        ClockBackdrop(style, settings.animationsEnabled, visible, picture, if (page == "CLOCK") SCRIM else PAGE_SCRIM, Modifier.matchParentSize())
        if (page == "CLOCK") SeasonalLayer(settings, visible, Modifier.matchParentSize())
        CompositionLocalProvider(LocalPalette provides if (style == ClockBackdrop.PICTURE) p.copy(muted = lerp(p.muted, p.text, 0.7f)) else p) { content() }
    }
}

/** The picture chosen in the companion, decoded once for every page, while it is the background. */
@Composable
internal fun rememberBackgroundPicture(settings: Settings, file: File?): ImageBitmap? {
    val wanted = file.takeIf { settings.clockBackdrop == ClockBackdrop.PICTURE }
    return produceState<ImageBitmap?>(null, wanted) {
        value = withContext(Dispatchers.IO) { wanted?.let { BitmapFactory.decodeFile(it.path) }?.asImageBitmap() }
    }.value
}

private const val FRAME_MS = 125L // ~8 fps: the motion is slow, so more frames only cost power.

/**
 * Screensaver behind a page. Everything drifts, so it also spreads wear across the panel.
 * Brightness follows the palette's text colour, so night and the all-red look stay dim; still when [animate] is off,
 * and while [visible] is false: every page stays composed, and the screen can be off over this one.
 */
@Composable
private fun ClockBackdrop(style: ClockBackdrop, animate: Boolean, visible: () -> Boolean, picture: ImageBitmap?, scrim: Float, modifier: Modifier) {
    if (style == ClockBackdrop.NONE) return
    val p = LocalPalette.current
    val t = remember { mutableFloatStateOf(0f) }
    if (animate) LaunchedEffect(Unit) {
        snapshotFlow(visible).collectLatest { shown ->
            while (shown) {
                delay(FRAME_MS)
                t.floatValue += FRAME_MS / 1000f
            }
        }
    }
    // Its own layer: each frame redraws only the backdrop, not the page on top.
    // Clipped, because the picture and the blobs reach past the edge and would show on the pages either side.
    val layer = modifier.graphicsLayer(clip = true)
    val level = maxOf(p.text.red, p.text.green, p.text.blue)
    val red = p.text == NightPalette.text
    when (style) {
        ClockBackdrop.AURORA -> {
            val colors = if (red) List(3) { p.text } else listOf(Color(0xFF14B8A6), Color(0xFF6366F1), Color(0xFFA855F7))
            Canvas(layer) {
                val s = t.floatValue
                colors.forEachIndexed { i, c ->
                    // Each blob follows its own slow Lissajous path, one lap every few minutes.
                    val a = s * (0.021f + i * 0.007f) + i * 2.1f
                    val centre = Offset(
                        size.width * (0.5f + 0.42f * sin(a)),
                        size.height * (0.5f + 0.4f * cos(a * 1.3f + i)),
                    )
                    val radius = size.maxDimension * (0.45f + 0.08f * sin(a * 0.7f))
                    drawCircle(Brush.radialGradient(listOf(c.copy(alpha = 0.32f * level), Color.Transparent), centre, radius), radius, centre)
                }
            }
        }
        ClockBackdrop.STARS -> {
            val stars = remember { Random(7).let { r -> List(90) { floatArrayOf(r.nextFloat(), r.nextFloat(), r.nextFloat(), 0.6f + r.nextFloat()) } } }
            Canvas(layer) {
                val s = t.floatValue
                stars.forEach { (x, y, phase, size) ->
                    // Drift right a full screen every ~10 minutes and wrap; twinkle on each star's own phase.
                    val px = ((x + s / 600f) % 1f) * this.size.width
                    val twinkle = 0.55f + 0.45f * sin(s * 0.8f * size + phase * 2f * PI.toFloat())
                    drawCircle(p.text.copy(alpha = 0.7f * twinkle * level), size * density, Offset(px, y * this.size.height))
                }
            }
        }
        ClockBackdrop.PICTURE -> {
            // Multiplied by the text colour, it dims at night and turns red with the all-red look.
            val tint = remember(p.text) { ColorFilter.tint(p.text, BlendMode.Multiply) }
            Canvas(layer) {
                val image = picture ?: return@Canvas
                val s = t.floatValue
                // A little larger than the screen, circling once every few minutes.
                val spare = 0.03f
                val scale = maxOf(size.width / image.width, size.height / image.height) * (1 + 2 * spare)
                withTransform({
                    translate(
                        (size.width - image.width * scale) / 2 + size.width * spare * sin(s * 0.02f),
                        (size.height - image.height * scale) / 2 + size.height * spare * cos(s * 0.026f),
                    )
                    scale(scale, scale, Offset.Zero)
                }) { drawImage(image, colorFilter = tint) }
                drawRect(Color.Black.copy(alpha = scrim))
            }
        }
        ClockBackdrop.NONE -> Unit
    }
}
