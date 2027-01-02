package com.homedeck.wheel

import android.graphics.Paint
import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.homedeck.R
import com.homedeck.media.PcClient
import com.homedeck.media.PcPairing
import com.homedeck.media.WheelRound
import com.homedeck.media.WheelSeat
import com.homedeck.media.WheelView
import com.homedeck.ui.Inter
import com.homedeck.ui.Skeleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

internal val Stage = Color(0xFF0B0812)
internal val Cream = Color(0xFFFFF4DC)
internal val Quiet = Color(0xFF9A93AB)
internal val Yes = Color(0xFF3ED9B0)
internal val No = Color(0xFFFF6B5E)

/** Fat and friendly, for everything that shouts. Smaller writing stays in Inter. */
internal val Display = FontFamily(Font(R.font.lilita_one, FontWeight.Bold))

/** Words giving way to the next ones: out to the left, in from the right. */
private fun passing(): ContentTransform =
    ContentTransform(slideInHorizontally(tween(320, 70)) { it / 5 } + fadeIn(tween(260, 70)), slideOutHorizontally(tween(200)) { -it / 8 } + fadeOut(tween(150)), sizeTransform = SizeTransform(clip = false))

/** The same, upwards. */
private fun rising(): ContentTransform =
    ContentTransform(slideInVertically(tween(320, 70)) { it / 3 } + fadeIn(tween(260, 70)), slideOutVertically(tween(200)) { -it / 4 } + fadeOut(tween(150)), sizeTransform = SizeTransform(clip = false))

private enum class Side { LOBBY, DRAW, SPIN, NONE }
private enum class Step { ASK, WAIT, PASSED, FAILED }

/** What the winner's screen shows. Kept while it closes, when the round itself has already moved on. */
private class Won(val view: WheelView, val pick: Int, val scene: Scene, val since: Long, val decided: Long, val cover: ImageBitmap?, val art: WheelArt?)

/** Sizes here are parts of the screen, 480 to its height, so the wheel and the words around it always line up. */
internal class Units(val unit: Dp, private val density: androidx.compose.ui.unit.Density) {
    val Int.u: Dp get() = unit * this
    val Int.t: TextUnit get() = with(density) { (unit * this@t).toSp() }
}

/** Where the wheel stands, in the same units: partly off the screen, so it can be bigger than it. */
private const val HUB_X = 236f
private const val HUB_Y = 240f
private const val RADIUS = 318f
/** Degrees the edge has to be pulled down, the way it spins, for letting go to spin it. */
private const val PULL = 12f
private const val TIP_X = HUB_X + RADIUS * (1 - RIM) + 6

/** Pick a game with friends: someone at random spins, and everyone votes on where it lands. */
@Composable
internal fun WheelPage(code: String?, onPage: () -> Boolean, silent: () -> Boolean, onTurning: (Boolean) -> Unit, night: String = NIGHT_TITLE, onNight: () -> Unit = {}) {
    val saved = File(LocalContext.current.cacheDir, "wheel.json")
    val state = remember(code) { code?.let(PcPairing::parse)?.let { WheelState(PcClient(it), saved = saved) } }
    WheelPage(state, onPage, silent, onTurning, night, onNight)
}

@Composable
internal fun WheelPage(state: WheelState?, onPage: () -> Boolean, silent: () -> Boolean = { true }, onTurning: (Boolean) -> Unit = {}, night: String = NIGHT_TITLE, onNight: () -> Unit = {}) {
    val lifecycle = (LocalContext.current as LifecycleOwner).lifecycle
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(state, lifecycle) {
        if (state == null) return@LaunchedEffect
        snapshotFlow(onPage).collectLatest { on ->
            if (on) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                try {
                    shown = true
                    while (true) {
                        state.refresh()
                        // Quick enough that a friend's spin starts here about when it does there.
                        delay(if (state.view == null) 2_000 else if (state.view?.round != null) 200 else 600)
                    }
                } finally {
                    shown = false
                    withContext(NonCancellable) { state.leave() }
                }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(Stage)) {
        val density = LocalDensity.current
        val units = remember(maxHeight, density) { Units(maxHeight / 480, density) }
        val view = state?.view
        if (state == null || view == null) {
            if (state?.loading == true) Coming(units, onPage)
            else with(units) {
                Text(
                    if (state == null) "Pair a PC on the PC page to play the game wheel." else state.message,
                    Modifier.align(Alignment.Center).padding(60.u), color = Quiet, fontSize = 24.t, textAlign = TextAlign.Center,
                )
            }
        } else {
            Game(state, view, units, { shown }, silent, onTurning, night, onNight)
        }
    }
}

/** The wheel and the words beside it, before the PC has said what is on it. */
@Composable
private fun Coming(units: Units, onPage: () -> Boolean) = with(units) {
    val r = (RADIUS * (1 - RIM)).toInt()
    Box(Modifier.fillMaxSize().clipToBounds()) {
        Skeleton(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).offset((HUB_X.toInt() - r).u, (HUB_Y.toInt() - r).u).size((r * 2).u), onPage, CircleShape, Cream)
        Column(Modifier.offset(x = 620.u).width(300.u).fillMaxHeight(), Arrangement.spacedBy(20.u, Alignment.CenterVertically)) {
            Skeleton(Modifier.size(300.u, 96.u), onPage, colour = Cream)
            Skeleton(Modifier.size(200.u, 48.u), onPage, colour = Cream)
            Skeleton(Modifier.size(300.u, 78.u), onPage, colour = Cream)
        }
    }
}

@Composable
private fun Game(state: WheelState, view: WheelView, units: Units, shown: () -> Boolean, silent: () -> Boolean, onTurning: (Boolean) -> Unit, night: String, onNight: () -> Unit) = with(units) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // The only thing that changes every frame. Read it while drawing, never while composing.
    val clock = remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val latest by rememberUpdatedState(view)
    val scene by remember { derivedStateOf { scene(latest.round, clock.longValue - state.since) } }
    val px = with(LocalDensity.current) { 1.u.toPx() }

    var art by remember { mutableStateOf<WheelArt?>(null) }
    LaunchedEffect(view.slices, px) {
        art = if (view.slices.isEmpty()) null else withContext(Dispatchers.Default) {
            WheelArt(context, view.slices, (RADIUS * px).toInt(), 316 * px, 190 * px)
        }
    }

    val sounds = remember { WheelSounds() }
    DisposableEffect(Unit) { onDispose { sounds.release() } }
    val quiet by rememberUpdatedState(silent)
    val ticks = remember { Channel<Unit>(Channel.CONFLATED) }
    LaunchedEffect(Unit) { withContext(Dispatchers.Default) { for (t in ticks) { sounds.tick(); delay(42) } } }
    fun sound(play: WheelSounds.() -> Unit) {
        if (!quiet() && shown()) scope.launch(Dispatchers.Default) { sounds.play() }
    }

    LaunchedEffect(Unit) {
        snapshotFlow(shown).collectLatest { on ->
            if (!on) return@collectLatest
            var slice = -1
            while (true) withFrameNanos {
                val at = SystemClock.elapsedRealtime()
                clock.longValue = at
                val v = latest
                if (v.round?.pick != null && at - state.since in 0..SPIN_MS && v.slices.isNotEmpty()) {
                    val now = sliceAt(state.angle(at), v.slices.size)
                    if (now != slice && slice >= 0 && !quiet()) ticks.trySend(Unit)
                    slice = now
                }
            }
        }
    }
    val moving by rememberUpdatedState(onTurning)
    LaunchedEffect(scene) {
        moving(scene != Scene.LOBBY && scene != Scene.PASSED)
        when (scene) {
            Scene.READY -> sound { drawn() }
            Scene.REVEAL -> sound { win() }
            Scene.PASSED -> sound { passed() }
            Scene.FAILED -> sound { failed() }
            else -> {}
        }
    }
    LaunchedEffect(view.round?.pick != null) { if (view.round?.pick != null) state.loadCover() }

    val pick = view.round?.pick
    val now = if (scene >= Scene.REVEAL && pick != null && pick < view.slices.size) Won(view, pick, scene, state.since, state.decided, state.cover, art) else null
    val kept = remember { arrayOfNulls<Won>(1) }
    if (now != null) kept[0] = now
    var closing by remember { mutableStateOf(false) }
    val close = remember { Animatable(0f) }
    LaunchedEffect(now != null) {
        close.snapTo(0f)
        if (now != null) closing = true
        else if (closing) {
            // A moment for the wheel underneath to be drawn without the game that went.
            close.animateTo(1f, tween(560, 130, FastOutSlowInEasing))
            closing = false
            kept[0] = null
        }
    }
    // Focus rests here when the name field goes. Left to itself it finds a button on the next page, and the pager follows it.
    val rest = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().testTag("wheel-$scene")) {
        Box(Modifier.focusRequester(rest).focusTarget())
        Spotlight(state, clock, { latest })
        Turntable(state, clock, { latest }, { art }, scene, units, onSpin = { scope.launch { state.act("spin") } })
        Column(Modifier.offset(x = 592.u).width(348.u).fillMaxHeight(), Arrangement.Center) {
            val side = when (scene) { Scene.LOBBY -> Side.LOBBY; Scene.DRAW, Scene.READY -> Side.DRAW; Scene.SPIN -> Side.SPIN; else -> Side.NONE }
            AnimatedContent(side, Modifier.fillMaxSize(), { passing() }, label = "side") { on ->
                Column(Modifier.fillMaxSize(), Arrangement.Center) {
                    when (on) {
                        Side.LOBBY -> Lobby(state, view, units, rest, night, onNight)
                        Side.DRAW -> Drawing(state, view, clock, scene != Scene.DRAW, units) { scope.launch { state.act("spin") } }
                        Side.SPIN -> NowShowing(state, clock, { latest }, { art }, units)
                        Side.NONE -> {}
                    }
                }
            }
        }
        (now ?: kept[0].takeIf { closing })?.let { Winner(it, clock, { close.value }, units) }
        // Built while the lobby is up, so pressing Start has little left to do.
        val next = remember(view.people) { WheelRound("", players = view.people.filter { it.here }.map { it.id }) }
        Ballot(state, view, view.round ?: next, scene, clock, units)
        if (scene != Scene.LOBBY) {
            var asking by remember { mutableStateOf(false) }
            // Top left: the only corner no state writes in.
            Box(
                Modifier.padding(10.u).size(52.u).clip(CircleShape).background(WheelInk.copy(alpha = .8f))
                    .clickable(role = Role.Button) { asking = true },
                Alignment.Center,
            ) { Icon(Icons.Filled.Refresh, "Back to start", Modifier.size(28.u), tint = Cream) }
            if (asking) WheelPrompt(
                "Back to start?", "This round ends for everyone.", "Keep playing", "Start over",
                onNo = { asking = false },
                onYes = { asking = false; scope.launch { state.act("finish") } }, colour = No,
            )
        }
    }
}

/** A soft pool of light in the colour under the pointer. */
@Composable
private fun Spotlight(state: WheelState, clock: LongState, view: () -> WheelView) {
    val count = view().slices.size
    if (count == 0) return
    Box(Modifier.fillMaxSize().drawWithCache {
        val u = size.height / 480
        val centre = Offset(HUB_X * u, HUB_Y * u)
        val radius = (RADIUS + 170) * u
        val brushes = List(count) { index ->
            val colour = sliceColour(index, count)
            Brush.radialGradient(
                0f to colour.copy(alpha = .175f),
                RADIUS * u / radius to colour.copy(alpha = .175f),
                1f to colour.copy(alpha = 0f),
                center = centre,
                radius = radius,
            )
        }
        onDrawBehind {
            val index = across(state.angle(clock.longValue), count).toInt().coerceIn(0, count - 1)
            drawCircle(brushes[index], radius, centre)
        }
    })
}

@Composable
private fun Turntable(state: WheelState, clock: LongState, view: () -> WheelView, art: () -> WheelArt?, scene: Scene, units: Units, onSpin: () -> Unit) {
    val mine = view().round?.canSpin == true && scene == Scene.READY
    val spin by rememberUpdatedState(onSpin)
    val bulbs = remember { Bulbs() }
    val flapper = remember { Flapper() }
    val unit = with(LocalDensity.current) { with(units) { 1.u.toPx() } }
    val frame = remember(unit) { wheelFrame((RADIUS * unit).toInt()) }
    val dome = remember(unit) { wheelHub((78 * unit).toInt()) }
    val faces = remember { arrayOfNulls<WheelArt>(2) }
    val swappedAt = remember { LongArray(1) }
    val button = animateFloatAsState(if (mine) 1f else 0f, spring(.55f, 260f), label = "button")
    val arrive = remember { Animatable(0f) }
    val ready = art() != null
    LaunchedEffect(ready) { if (ready) arrive.animateTo(1f, spring(.55f, 90f)) }
    Canvas(
        Modifier.fillMaxSize()
            .then(if (!mine) Modifier else Modifier.pointerInput(Unit) {
                // Take the wheel by hand: it follows the finger, and a pull down or a flick lets it go.
                val u = size.height / 480f
                val hub = Offset(HUB_X * u, HUB_Y * u)
                var speed = VelocityTracker()
                var turned = 0f
                var pulled = 0f
                fun angle(p: Offset) = atan2(p.y - hub.y, p.x - hub.x) * 180 / PI.toFloat()
                detectDragGestures(
                    onDragStart = { speed = VelocityTracker(); turned = 0f; pulled = 0f },
                    onDragEnd = {
                        val v = speed.calculateVelocity()
                        if (hypot(v.x, v.y) > 500 * u || turned > 50 || pulled > PULL) spin()
                    },
                ) { change, _ ->
                    if ((change.position - hub).getDistance() < RADIUS * u * 1.15f) {
                        change.consume()
                        speed.addPosition(change.uptimeMillis, change.position)
                        var by = angle(change.position) - angle(change.previousPosition)
                        if (by > 180) by -= 360 else if (by < -180) by += 360
                        turned += kotlin.math.abs(by)
                        pulled += by
                        state.nudge(by)
                    }
                }
            })
            .graphicsLayer {
                // Leans in over the last turn, towards the pointer.
                val round = view().round
                val t = if (round?.pick == null) 0f else ((clock.longValue - state.since - 3_600) / 3_400f).coerceIn(0f, 1f)
                val close = (1f + .16f * t * t * (3 - 2 * t)) * (.6f + .4f * arrive.value)
                scaleX = close
                scaleY = close
                transformOrigin = TransformOrigin(TIP_X * size.height / 480 / size.width, .5f)
            },
    ) {
        val v = view()
        val now = clock.longValue
        val u = size.height / 480
        val hub = Offset(HUB_X * u, HUB_Y * u)
        val picture = art() ?: return@Canvas
        if (picture !== faces[0]) { faces[1] = faces[0]; faces[0] = picture; swappedAt[0] = now }
        val count = picture.slices.size
        val angle = state.angle(now)
        val r = picture.image.width / 2f
        val inner = r * (1 - RIM)
        val at = across(angle, count)
        val under = at.toInt().coerceIn(0, count - 1)
        rotate(angle + pegLead(count), hub) {
            drawImage(picture.image, Offset(hub.x - r, hub.y - r))
            // A changed list blends in rather than jumping.
            val before = faces[1]
            val fading = if (before == null) 0f else (1 - (now - swappedAt[0]) / 320f).coerceIn(0f, 1f)
            if (before != null) {
                if (fading > 0) {
                    drawImage(before.image, Offset(hub.x - r, hub.y - r), alpha = fading)
                    drawImage(before.writing, Offset(hub.x - r, hub.y - r), alpha = fading)
                } else faces[1] = null
            }
            // The one under the pointer is lit.
            drawArc(Color.White, under * 360f / count, 360f / count, true, Offset(hub.x - inner, hub.y - inner), Size(inner * 2, inner * 2), alpha = .32f)
            // Landed: the slice blinks before the reveal.
            val pick = v.round?.pick
            val rest = now - state.since - SPIN_MS
            if (pick != null && rest > 0 && pick < count) {
                drawArc(Color.White, pick * 360f / count, 360f / count, true, Offset(hub.x - inner, hub.y - inner), Size(inner * 2, inner * 2), alpha = .5f * (.5f + .5f * sin(rest / 55f)))
            }
            drawImage(picture.writing, Offset(hub.x - r, hub.y - r), alpha = 1 - fading)
        }
        drawImage(frame, Offset(hub.x - r, hub.y - r))
        val since = now - state.since
        bulbs.draw(this, u, hub, now, if (v.round?.pick == null) (if (mine) Glow.BLINK else Glow.STROLL) else if (since < SPIN_MS) Glow.CHASE else Glow.FLASH)
        drawImage(dome, Offset(hub.x - dome.width / 2f, hub.y - dome.width / 2f))
        hub(u, hub, now, button.value, sliceColour(under, count))
        pointer(u, flapper.bend(now, at, count))
    }
    val there by remember { derivedStateOf { button.value > .02f } }
    if (there) with(units) {
        val press = remember { MutableInteractionSource() }
        Box(
            Modifier.offset((HUB_X - 82).toInt().u, (HUB_Y - 82).toInt().u).size(164.u).graphicsLayer { scaleX = button.value; scaleY = button.value }.clip(CircleShape)
                .clickable(press, null, enabled = mine, role = Role.Button, onClickLabel = "Spin the wheel") { spin() },
            contentAlignment = Alignment.Center,
        ) {
            Text("SPIN", color = WheelInk, fontSize = 50.t, fontWeight = FontWeight.Bold, fontFamily = Display)
        }
    }
}

private enum class Glow { STROLL, BLINK, CHASE, FLASH }

/** Lamps round the rim. They stand still while the wheel turns, so the light does the running. Nothing is made per frame. */
private class Bulbs {
    private val lit = FloatArray(COUNT * 2)
    private val dark = FloatArray(COUNT * 2)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

    fun draw(scope: DrawScope, u: Float, centre: Offset, now: Long, how: Glow) {
        val far = RADIUS * (1 - RIM * .46f) * u
        var on = 0
        var off = 0
        for (i in 0 until COUNT) {
            val shines = when (how) {
                Glow.STROLL -> (i + 4 - now / 260 % 4) % 4 == 0L
                Glow.CHASE -> (i + 4 - now / 55 % 4) % 4 == 0L
                Glow.BLINK -> (i + now / 320) % 2 == 0L
                Glow.FLASH -> now / 110 % 2 == 0L
            }
            val a = (i + .5f) * 2 * PI.toFloat() / COUNT
            val x = centre.x + cos(a) * far
            val y = centre.y + sin(a) * far
            if (shines) { lit[on++] = x; lit[on++] = y } else { dark[off++] = x; dark[off++] = y }
        }
        val canvas = scope.drawContext.canvas.nativeCanvas
        canvas.drawPoints(dark, 0, off, paint.apply { color = 0xFF8A7440.toInt(); strokeWidth = 8 * u })
        canvas.drawPoints(lit, 0, on, paint.apply { color = 0x59FFC440; strokeWidth = 20 * u })
        canvas.drawPoints(lit, 0, on, paint.apply { color = 0xFFFFF4DC.toInt(); strokeWidth = 10 * u })
    }

    private companion object { const val COUNT = 48 }
}

/** The middle: dark while waiting, and a big beating button that grows out of it ([button], 0 to 1) for whoever spins. */
private fun DrawScope.hub(u: Float, centre: Offset, now: Long, button: Float, colour: Color) {
    drawCircle(WheelInk, 30 * u, centre, alpha = .5f)
    drawCircle(colour, 26 * u, centre)
    drawCircle(Color.White, 15 * u, centre - Offset(5 * u, 7 * u), alpha = .28f)
    drawCircle(Cream, 9 * u, centre)
    if (button > .02f) {
        val beat = (now % 1_100) / 1_100f
        drawCircle(Cream, (82 + 46 * beat) * u * button, centre, alpha = .55f * (1 - beat))
        drawCircle(WheelInk, 94 * u * button, centre)
        drawCircle(colour, 88 * u * button, centre)
        drawCircle(Cream, (80 + 3 * sin(beat * 2 * PI.toFloat())) * u * button, centre)
    }
}

/** Turned by [bend] degrees about its screw. */
private fun DrawScope.pointer(u: Float, bend: Float) {
    val tip = Offset(TIP_X * u, HUB_Y * u)
    val back = tip.x + 62 * u
    rotate(-bend, Offset(back - 17 * u, tip.y)) {
        val shape = Path().apply {
            moveTo(tip.x - 14 * u, tip.y)
            lineTo(back - 10 * u, tip.y - 25 * u)
            quadraticTo(back + 8 * u, tip.y, back - 10 * u, tip.y + 25 * u)
            close()
        }
        translate(0f, 6 * u) { drawPath(shape, WheelInk, alpha = .4f) }
        drawPath(shape, WheelInk, style = Stroke(10 * u, join = StrokeJoin.Round))
        drawPath(shape, Color(0xFFE0A03A), style = Stroke(4 * u, join = StrokeJoin.Round))
        drawPath(shape, Cream)
        // Its lower half falls away from the light.
        val under = Path().apply {
            moveTo(tip.x - 14 * u, tip.y)
            lineTo(back - 1 * u, tip.y)
            quadraticTo(back - 2 * u, tip.y + 10 * u, back - 10 * u, tip.y + 25 * u)
            close()
        }
        drawPath(under, Color(0xFFE8C98A))
        drawCircle(WheelInk, 8 * u, Offset(back - 17 * u, tip.y))
        drawCircle(Color(0xFFE0A03A), 5 * u, Offset(back - 17 * u, tip.y))
    }
}

/** The name under the pointer, as big as fits, while the wheel turns. */
@Composable
private fun NowShowing(state: WheelState, clock: LongState, view: () -> WheelView, art: () -> WheelArt?, units: Units) = with(units) {
    Canvas(Modifier.fillMaxWidth().height(260.u)) {
        val picture = art() ?: return@Canvas
        val slices = view().slices
        if (picture.slices.size != slices.size) return@Canvas
        val at = across(state.angle(clock.longValue), slices.size)
        val index = at.toInt().coerceIn(0, slices.size - 1)
        val u = size.height / 260
        // Drops in from above with the slice it belongs to.
        name(picture, index, Offset(28 * u, size.height / 2 + (.5f - (at - index)) * 14 * u), sliceColour(index, slices.size))
    }
}

private fun DrawScope.name(art: WheelArt, index: Int, left: Offset, colour: Color, centred: Boolean = false) {
    val name = art.names[index]
    val ink = Paint(art.ink).apply { textSize = name.size; color = colour.toArgb() }
    val line = name.size * 1.12f
    name.lines.forEachIndexed { i, text ->
        val y = left.y + (i - (name.lines.size - 1) / 2f) * line - (ink.ascent() + ink.descent()) / 2
        drawContext.canvas.nativeCanvas.drawText(text, if (centred) left.x - ink.measureText(text) / 2 else left.x, y, ink)
    }
}

@Composable
private fun Lobby(state: WheelState, view: WheelView, units: Units, rest: FocusRequester, night: String, onNight: () -> Unit) = with(units) {
    val scope = rememberCoroutineScope()
    var naming by remember { mutableStateOf(false) }
    AnimatedContent(naming || view.myName.isEmpty(), Modifier.fillMaxSize(), { rising() }, label = "naming") { asking ->
        if (asking) {
            NameField(view.myName, units) { name -> rest.requestFocus(); naming = false; scope.launch { state.rename(name) } }
        } else Column(Modifier.fillMaxSize(), Arrangement.Center) {
            Column(Modifier.padding(start = 28.u), Arrangement.spacedBy(14.u)) {
                Text("What are we\nplaying?", color = Cream, fontSize = 52.t, lineHeight = 54.t, fontWeight = FontWeight.Bold, fontFamily = Display)
                val here = view.people.filter { it.here }
                Row(horizontalArrangement = Arrangement.spacedBy(10.u)) {
                    for (seat in here.take(5)) key(seat.id) {
                        Player(seat, view, units, Modifier.clickable(enabled = seat.id == view.me, onClickLabel = "Change your name") { naming = true })
                    }
                }
                val waiting = view.people.count { !it.here && it.online }
                Text(
                    when {
                        view.slices.isEmpty() -> "The wheel is empty. Add games in HomeDeck Companion on your PC."
                        !view.group -> "Invite friends from HomeDeck Companion on your PC, or play on your own."
                        here.size == 1 && waiting == 0 -> "Waiting for friends to open their wheel."
                        waiting > 0 -> "$waiting more online. They join by opening this page."
                        else -> "${view.slices.size} games on the wheel."
                    },
                    color = Quiet, fontSize = 18.t, lineHeight = 24.t,
                )
                if (view.slices.isNotEmpty()) BigButton("Start", Cream, units, Modifier.fillMaxWidth(), height = 84) { if (view.round == null) scope.launch { state.act("start") } }
                BigButton(night, Color(0xFF4A4260), units, Modifier.fillMaxWidth(), height = 64, ink = Cream, onClick = onNight)
            }
        }
    }
}

@Composable
private fun NameField(current: String, units: Units, onDone: (String) -> Unit) = with(units) {
    // Selected, so typing replaces it.
    var field by remember { mutableStateOf(TextFieldValue(current, TextRange(0, current.length))) }
    val name = field.text
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun done() { if (name.isNotBlank()) onDone(name.trim()) }
    // High on the page, clear of the keyboard.
    Column(Modifier.fillMaxHeight().padding(start = 28.u, top = 28.u), Arrangement.spacedBy(14.u)) {
        Text("Who's playing?", color = Cream, fontSize = 40.t, fontWeight = FontWeight.Bold, fontFamily = Display)
        BasicTextField(
            field, { field = if (it.text.length <= 20) it else it.copy(it.text.take(20)) },
            Modifier.fillMaxWidth().focusRequester(focus).clip(RoundedCornerShape(16.u)).background(Color.White.copy(alpha = .1f)).padding(18.u)
                .semantics { contentDescription = "Your name" },
            textStyle = TextStyle(Cream, 26.t, FontWeight.SemiBold, fontFamily = Inter),
            singleLine = true,
            cursorBrush = SolidColor(Cream),
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Words, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions { done() },
            decorationBox = { inner ->
                if (name.isEmpty()) Text("Your name", color = Quiet, fontSize = 26.t)
                inner()
            },
        )
        BigButton("That's me", Cream, units, Modifier.fillMaxWidth(), height = 72) { done() }
    }
}

private fun seatColour(view: WheelView, id: String): Color =
    WheelColours[view.people.map { it.id }.sorted().indexOf(id).coerceAtLeast(0) * 2 % 5]

private fun WheelView.nameOf(id: String) = people.firstOrNull { it.id == id }?.name?.ifEmpty { null } ?: "Someone"

@Composable
internal fun Player(seat: WheelSeat, view: WheelView, units: Units, modifier: Modifier = Modifier, lit: Boolean = true, vote: Boolean? = null) = with(units) {
    val pop = remember { Animatable(0f) }
    LaunchedEffect(Unit) { pop.animateTo(1f, spring(.45f, 220f)) }
    val glow by animateFloatAsState(if (lit) 1f else .35f, label = "lit")
    Column(modifier.width(58.u).graphicsLayer { scaleX = pop.value; scaleY = pop.value; alpha = glow }, horizontalAlignment = Alignment.CenterHorizontally) {
        Box {
            Box(Modifier.size(52.u).clip(CircleShape).background(seatColour(view, seat.id)), Alignment.Center) {
                Text(seat.name.take(1).uppercase().ifEmpty { "?" }, color = WheelInk, fontSize = 25.t, fontWeight = FontWeight.Bold, fontFamily = Display)
            }
            if (vote != null) {
                val stamp = remember { Animatable(0f) }
                LaunchedEffect(Unit) { stamp.animateTo(1f, spring(.4f, 300f)) }
                Box(
                    Modifier.align(Alignment.BottomEnd).offset(6.u, 4.u).graphicsLayer { scaleX = stamp.value; scaleY = stamp.value }
                        .size(26.u).clip(CircleShape).background(WheelInk).padding(3.u).clip(CircleShape).background(if (vote) Yes else No),
                    Alignment.Center,
                ) { Icon(if (vote) Icons.Filled.Check else Icons.Filled.Close, if (vote) "Voted yes" else "Voted no", Modifier.size(16.u), tint = WheelInk) }
            }
        }
        Text(seat.name.ifEmpty { "…" }, Modifier.padding(top = 4.u), color = Cream, fontSize = 14.t, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The names light up in turn and settle on whoever spins. */
@Composable
private fun Drawing(state: WheelState, view: WheelView, clock: LongState, settled: Boolean, units: Units, onSpin: () -> Unit) = with(units) {
    // Kept while this fades out, when there may be no round any more.
    val last = remember { arrayOf(view.round) }
    view.round?.let { last[0] = it }
    val round = last[0] ?: return@with
    val latest by rememberUpdatedState(round)
    val lit by remember { derivedStateOf {
        val r = latest
        drawnName(clock.longValue - state.since, r.players.indexOf(r.spinner).coerceAtLeast(0), r.players.size.coerceAtLeast(1))
    } }
    val names = if (round.players.indexOf(round.spinner) < 5) round.players.take(5) else round.players.take(4) + round.spinner
    val mine = round.spinner == view.me
    val settling = animateFloatAsState(if (settled) 1f else 0f, spring(.72f, 170f), label = "settling")
    val row = 62
    Box(Modifier.padding(start = 28.u).fillMaxSize(), Alignment.CenterStart) {
        Text("Who spins?", Modifier.graphicsLayer { translationY = -(names.size * row / 2 + 22) * 1.u.toPx(); alpha = (1 - settling.value * 2).coerceIn(0f, 1f) }, color = Quiet, fontSize = 22.t)
        names.forEachIndexed { i, id ->
            val chosen = id == round.spinner
            val on = if (settled) chosen else id == round.players.getOrNull(lit)
            val size by animateFloatAsState(if (settled && chosen) 1f else if (on) .8f else .62f, spring(.5f, if (settled) 160f else 1_500f), label = "name")
            Text(
                // The one chosen glides to the middle while the others go.
                view.nameOf(id), Modifier.graphicsLayer {
                    val s = settling.value
                    val place = (i - (names.size - 1) / 2f) * row + 10
                    translationY = (if (chosen) place * (1 - s) - 40 * s else place) * 1.u.toPx()
                    scaleX = size; scaleY = size
                    alpha = if (chosen) (if (on) 1f else .3f) else ((if (on) 1f else .3f) * (1 - s * 1.6f)).coerceIn(0f, 1f)
                    transformOrigin = TransformOrigin(0f, .5f)
                },
                color = if (on) seatColour(view, id) else Cream, fontSize = 58.t, lineHeight = 64.t, fontWeight = FontWeight.Bold, fontFamily = Display, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        AnimatedVisibility(settled, Modifier.align(Alignment.TopStart).padding(top = 246.u), fadeIn(tween(300, 160)) + slideInVertically(tween(340, 160)) { it / 2 }, fadeOut(tween(120))) {
            Column(verticalArrangement = Arrangement.spacedBy(12.u)) {
                Text(
                    if (mine) "You're up. Pull the wheel down, or hit SPIN." else "is about to spin…",
                    color = if (mine) Cream else Quiet, fontSize = 22.t, lineHeight = 28.t,
                )
                AnimatedVisibility(!mine && round.canSpin, enter = fadeIn(tween(300)) + slideInVertically(tween(340)) { it / 2 }, exit = fadeOut(tween(120))) {
                    BigButton("Spin for them", Cream, units, Modifier.fillMaxWidth().padding(top = 8.u), height = 76, onClick = onSpin)
                }
            }
        }
    }
}

/** The colour of the slice floods the screen from the pointer, the game lands on it, and the vote slides in. */
@Composable
private fun Winner(won: Won, clock: LongState, close: () -> Float, units: Units) = with(units) {
    val view = won.view
    val pick = won.pick
    val scene = won.scene
    val art = won.art
    val colour = sliceColour(pick, view.slices.size)
    val confetti = remember { Confetti(pick * 31 + view.slices.size) }
    val voting = scene == Scene.VOTE || scene == Scene.PASSED || scene == Scene.FAILED
    val aside by animateFloatAsState(if (voting) 1f else 0f, spring(.78f, 130f), label = "aside")
    val latest by rememberUpdatedState(won)
    val since = { clock.longValue - latest.since - REVEAL_MS }
    val settled = { clock.longValue - latest.decided }
    val px = with(LocalDensity.current) { 1.u.toPx() }

    // Closes into the pointer, the way it came.
    Box(Modifier.fillMaxSize().graphicsLayer {
        val c = close()
        if (c > 0f) {
            clip = true
            shape = GenericCircle(Offset(TIP_X, HUB_Y) * px(), (1 - c) * 600 * px())
        }
    }) {
        Canvas(Modifier.fillMaxSize()) {
            val ms = since()
            val u = size.height / 480
            val tip = Offset(TIP_X * u, HUB_Y * u)
            val flood = (ms / 520f).coerceIn(0f, 1f).let { 1 - (1 - it).pow(3) }
            val failed = scene == Scene.FAILED
            val drained = if (failed) (settled() / 700f).coerceIn(0f, 1f) else 0f
            val ground = lerp(colour, Color(0xFF2A2433), drained)
            drawCircle(ground, flood * size.width, tip)
            if (flood < 1f) return@Canvas
            // Rays turning slowly behind the game.
            val middle = Offset((480 - 230 * aside) * u, HUB_Y * u)
            val rays = Path()
            val far = size.width
            for (ray in 0 until 12) {
                val a = ray * PI.toFloat() / 6 + ms * .00022f
                rays.moveTo(middle.x, middle.y)
                rays.lineTo(middle.x + cos(a) * far, middle.y + sin(a) * far)
                rays.lineTo(middle.x + cos(a + .26f) * far, middle.y + sin(a + .26f) * far)
                rays.close()
            }
            drawPath(rays, Color.White, alpha = .17f * (1 - .7f * drained))
        }

        // The game itself: its cover, or its name when there is no picture.
        val land = remember { Animatable(0f) }
        LaunchedEffect(Unit) { delay(260); land.animateTo(1f, spring(.45f, 120f)) }
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val ms = settled()
                val fall = if (scene == Scene.FAILED) (ms / 1_000f).coerceAtLeast(0f) else 0f
                scaleX = land.value * (1 - .06f * aside)
                scaleY = scaleX
                translationX = -230 * aside * px()
                translationY = fall * fall * 1_500 * px()
                rotationZ = -18f * (1 - land.value) + fall * 34
            },
            Alignment.Center,
        ) {
            val cover = won.cover
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.u)) {
                if (cover != null) {
                    Box(
                        Modifier.drawBehind { drawRoundRect(WheelInk, Offset(0f, 12 * px), size, CornerRadius(20 * px), alpha = .28f) }
                            .clip(RoundedCornerShape(20.u)).background(Cream).padding(6.u).clip(RoundedCornerShape(15.u))
                            .drawWithContent {
                                drawContent()
                                // Light running over it now and then.
                                val t = ((since() - 1_100) % 3_600) / 650f
                                if (t in 0f..1f) {
                                    val x = size.width * (2.2f * t - .9f)
                                    val shine = Path().apply {
                                        moveTo(x, size.height); lineTo(x + size.width * .3f, size.height)
                                        lineTo(x + size.width * .8f, 0f); lineTo(x + size.width * .5f, 0f); close()
                                    }
                                    drawPath(shine, Color.White, alpha = .38f)
                                }
                            },
                    ) {
                        Image(cover, null, Modifier.width(212.u).height(318.u).clip(RoundedCornerShape(15.u)), contentScale = ContentScale.Crop)
                    }
                    Text(
                        view.slices[pick].name, Modifier.width(440.u), color = WheelInk, fontSize = 36.t, lineHeight = 38.t, fontWeight = FontWeight.Bold, fontFamily = Display,
                        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                } else if (art != null && pick < art.names.size) {
                    Canvas(Modifier.width(420.u).height(240.u).semantics { contentDescription = view.slices[pick].name }) { name(art, pick, center, WheelInk, centred = true) }
                }
            }
        }

        // Where it was, once it has fallen: how many are still in the running.
        if (scene == Scene.FAILED && view.slices.size > 1) {
            val pop = remember { Animatable(0f) }
            LaunchedEffect(Unit) { delay(750); pop.animateTo(1f, spring(.45f, 160f)) }
            Column(Modifier.width(500.u).fillMaxHeight().graphicsLayer { scaleX = pop.value; scaleY = pop.value }, Arrangement.Center, Alignment.CenterHorizontally) {
                // Counts down in front of you: that game is out.
                var left by remember { mutableStateOf(view.slices.size) }
                LaunchedEffect(Unit) { delay(1_350); left = view.slices.size - 1 }
                AnimatedContent(left, transitionSpec = {
                    (slideInVertically(spring(.5f, 260f)) { -it * 2 / 3 } + fadeIn(tween(160))) togetherWith (slideOutVertically(tween(220)) { it * 2 / 3 } + fadeOut(tween(160))) using SizeTransform(clip = false)
                }, label = "left") { Text("$it", color = colour, fontSize = 150.t, lineHeight = 150.t, fontWeight = FontWeight.Bold, fontFamily = Display) }
                Text("still on the wheel", color = Cream, fontSize = 32.t, fontWeight = FontWeight.Bold, fontFamily = Display)
            }
        }

        Canvas(Modifier.fillMaxSize()) {
            confetti.draw(this, since() - 300, Offset(480f, 250f))
            if (scene == Scene.PASSED) confetti.draw(this, settled(), Offset(700f, 420f))
        }

    }
}

/** Votes going in, and what to do when they are counted. Built off the edge as the round starts, so coming in is only movement. */
@Composable
private fun Ballot(state: WheelState, liveView: WheelView, liveRound: WheelRound, liveScene: Scene, clock: LongState, units: Units) = with(units) {
    val scope = rememberCoroutineScope()
    val open = liveScene >= Scene.VOTE
    val aside = remember { Animatable(0f) }
    // On its way out it still shows how the vote ended.
    val live = Triple(liveView, liveRound, liveScene)
    val kept = remember { arrayOf(live) }
    if (open) kept[0] = live
    var leaving by remember { mutableStateOf(false) }
    LaunchedEffect(open) {
        if (open) {
            leaving = true
            aside.animateTo(1f, spring(.95f, 190f))
        } else if (leaving) {
            aside.animateTo(0f, tween(420, easing = FastOutSlowInEasing))
            leaving = false
        }
    }
    val (view, round, scene) = if (!open && leaving) kept[0] else live
    fun act(action: String) { if (open) scope.launch { state.act(action) } }
    Column(
        Modifier.fillMaxSize().padding(start = 540.u).graphicsLayer {
                translationX = (1 - aside.value) * size.width
                alpha = if (aside.value == 0f) 0f else 1f // or it would lie over the next page
            }
            .clip(RoundedCornerShape(topStart = 36.u, bottomStart = 36.u)).background(WheelInk).padding(start = 32.u, end = 32.u, top = 26.u, bottom = 30.u),
        Arrangement.SpaceBetween,
    ) {
        val mine = round.votes[view.me]
        val yes = round.votes.count { it.value }
        Column(verticalArrangement = Arrangement.spacedBy(14.u)) {
            val heading = when (scene) {
                Scene.PASSED -> "Game on!" to Yes
                Scene.FAILED -> "Voted down" to No
                else -> (if (mine == null && view.me in round.players) "Play this one?" else "Votes coming in") to Cream
            }
            AnimatedContent(heading, transitionSpec = { rising() }, label = "heading") { (words, colour) ->
                Text(words, color = colour, fontSize = 46.t, lineHeight = 50.t, fontWeight = FontWeight.Bold, fontFamily = Display)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.u)) {
                for (id in round.players.take(6)) key(id) {
                    Player(view.people.firstOrNull { it.id == id } ?: WheelSeat(id), view, units, lit = id in round.votes, vote = round.votes[id])
                }
            }
        }
        val step = when {
            scene == Scene.PASSED -> Step.PASSED
            scene == Scene.FAILED -> Step.FAILED
            mine == null && view.me in round.players -> Step.ASK
            else -> Step.WAIT
        }
        AnimatedContent(step, Modifier.fillMaxWidth().height(262.u), { rising() }, label = "step") { on ->
            Box(Modifier.fillMaxSize(), Alignment.BottomStart) {
                when (on) {
                    Step.PASSED -> Column(verticalArrangement = Arrangement.spacedBy(12.u)) {
                        if (round.launch.isNotEmpty()) BigButton(if (round.launch == "installed") "Launch" else "Get it on Steam", Yes, units, Modifier.fillMaxWidth()) {
                            // The last vote swaps this in under a finger that was going for Yes.
                            if (open && clock.longValue - state.decided > 1_000) scope.launch { state.launch() }
                        }
                        Text(
                            state.message.ifEmpty { if (round.launch.isEmpty()) "It isn't on this PC, and has no Steam link." else "$yes of ${round.players.size} said yes." },
                            color = Quiet, fontSize = 17.t, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(12.u)) {
                            BigButton("Spin again", Color(0xFF352D47), units, Modifier.weight(1f), height = 72, ink = Cream) { act("start") }
                            BigButton("Done", Color(0xFF352D47), units, Modifier.weight(1f), height = 72, ink = Cream) { act("finish") }
                        }
                    }
                    Step.FAILED -> Text(
                        if (view.slices.size > 1) "It's off the wheel for now. Next spinner coming up…" else "That was the last one, so they all go back on.",
                        Modifier.padding(bottom = 60.u), color = Quiet, fontSize = 22.t, lineHeight = 30.t,
                    )
                    Step.ASK -> Column(verticalArrangement = Arrangement.spacedBy(14.u)) {
                        BigButton("Yes, let's go", Yes, units, Modifier.fillMaxWidth(), height = 104) { act("yes") }
                        BigButton("No, spin again", No, units, Modifier.fillMaxWidth(), height = 104) { act("no") }
                    }
                    Step.WAIT -> Text(
                        if (view.me !in round.players) "You'll be in the next one." else (round.players - round.votes.keys).let { late -> if (late.isEmpty()) "" else "Waiting for " + late.joinToString(" and ") { view.nameOf(it) } + "." },
                        Modifier.padding(bottom = 60.u), color = Quiet, fontSize = 22.t, lineHeight = 30.t,
                    )
                }
            }
        }
    }
    // Time left to vote.
    val bar by animateFloatAsState(if (liveScene == Scene.VOTE) 1f else 0f, tween(260), label = "bar")
    if (bar > 0f) Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = bar; translationX = (1 - aside.value) * size.width }) {
        val u = size.height / 480
        val left = (1 - (clock.longValue - state.since - VOTE_MS).toFloat() / (round.voteMs - VOTE_MS)).coerceIn(0f, 1f)
        val full = size.width - (540 + 32 + 32) * u // as wide as the buttons over it
        drawRoundRect(Color.White, Offset(size.width - full - 32 * u, 462 * u), Size(full, 6 * u), CornerRadius(3 * u), alpha = .1f)
        drawRoundRect(Cream, Offset(size.width - full - 32 * u, 462 * u), Size(full * left, 6 * u), CornerRadius(3 * u))
    }
}

private class GenericCircle(private val centre: Offset, private val radius: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(RoundRect(Rect(centre, radius), CornerRadius(radius)))
}

/** One screen unit in pixels, inside a layer. */
private fun androidx.compose.ui.graphics.GraphicsLayerScope.px() = size.height / 480

/** Paper thrown up from a point. Where each piece is follows from the time alone, so nothing is kept per frame. */
private class Confetti(seed: Int) {
    private class Piece(val vx: Float, val vy: Float, val spin: Float, val size: Float, val colour: Color, val sway: Float)

    private val pieces = Random(seed).let { r ->
        List(64) {
            val a = -PI.toFloat() / 2 + (r.nextFloat() - .5f) * 2.5f
            val v = 380 + r.nextFloat() * 520
            Piece(cos(a) * v, sin(a) * v, (r.nextFloat() - .5f) * 900, 9 + r.nextFloat() * 9, (WheelColours + Cream + WheelInk)[r.nextInt(8)], r.nextFloat() * 6)
        }
    }

    fun draw(scope: DrawScope, ms: Long, from: Offset) = with(scope) {
        if (ms !in 0..4_000) return@with
        val t = ms / 1_000f
        val u = size.height / 480
        for (p in pieces) {
            // Air slows it, so it hangs before it falls.
            val drag = (1 - kotlin.math.exp(-1.6f * t)) / 1.6f
            val x = (from.x + p.vx * drag + sin(t * 3 + p.sway) * 14) * u
            val y = (from.y + p.vy * drag + 210 * t * t) * u
            if (y > size.height + 20 || x < -20 || x > size.width + 20) continue
            rotate(p.spin * t, Offset(x, y)) {
                drawRect(p.colour, Offset(x - p.size * u / 2, y - p.size * u / 4), Size(p.size * u, p.size * u * .55f * (.35f + .65f * kotlin.math.abs(cos(t * 5 + p.sway)))))
            }
        }
    }
}

/** Stands proud of the page, and goes down when pressed. */
@Composable
internal fun BigButton(label: String, colour: Color, units: Units, modifier: Modifier = Modifier, height: Int = 92, ink: Color = WheelInk, onClick: () -> Unit) = with(units) {
    var down by remember { mutableStateOf(false) }
    val press by animateFloatAsState(if (down) 1f else 0f, spring(.45f, 900f), label = "press")
    val shape = RoundedCornerShape((height / 3).u)
    Box(
        modifier.height(height.u)
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    down = true
                    waitForUpOrCancellation()
                    down = false
                }
            }
            .clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onClick),
    ) {
        Box(Modifier.fillMaxSize().padding(top = 9.u).clip(shape).background(lerp(colour, WheelInk, .42f)))
        Box(Modifier.fillMaxSize().padding(bottom = 9.u).graphicsLayer { translationY = press * 7.u.toPx() }.clip(shape).background(colour), Alignment.Center) {
            Text(label, color = ink, fontSize = (if (height > 80) 36 else 26).t, fontWeight = FontWeight.Bold, fontFamily = Display, maxLines = 1)
        }
    }
}
