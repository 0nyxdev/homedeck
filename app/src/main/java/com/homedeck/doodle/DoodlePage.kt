package com.homedeck.doodle

import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.homedeck.doodle.DoodleSounds.Sound
import com.homedeck.media.PcClient
import com.homedeck.media.PcPairing
import com.homedeck.settings.DoodleColour
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.hypot

/** The page in its own pixels: two screens side by side, each of [HALF] by [TALL]. On an Echo Show 5 each is 2 by 2. */
private const val HALF = 240
private const val TALL = 240

private val Ground = Color(0xFFDCDCE4)
private val Stripe = Color(0xFFD2D2DC)
private val Edge = Color(0xFF8E8E9C)
private val Dark = Color(0xFF2C2C34)

/** Follows friends' doodles for as long as the page is turned on: closely while [room] says it is open, and now and then otherwise. */
@Composable
internal fun rememberDoodles(code: String?, on: Boolean, room: () -> Boolean, onEvents: (Set<DoodleEvent>) -> Unit): DoodleState? {
    val context = LocalContext.current
    val state = remember(code, on) { code?.takeIf { on }?.let(PcPairing::parse)?.let { DoodleState(PcClient(it), pixelPaint(context)) } }
    val lifecycle = (context as LifecycleOwner).lifecycle
    val events by rememberUpdatedState(onEvents)
    LaunchedEffect(state, lifecycle) {
        if (state == null) return@LaunchedEffect
        snapshotFlow(room).collectLatest { open ->
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                try {
                    while (true) {
                        state.refresh(open).takeIf { it.isNotEmpty() }?.let(events)
                        delay(if (open) 800 else 5_000)
                    }
                } finally {
                    if (open) withContext(NonCancellable) { state.leave() }
                }
            }
        }
    }
    return state
}

/** Draw and write to friends: what they sent on the left, and the paper, pens and letters on the right. */
@Composable
internal fun DoodlePage(state: DoodleState?, colour: DoodleColour, sound: (Sound) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Ground), Alignment.Center) {
        // Whole pixels only, or the letters blur.
        val whole = with(LocalDensity.current) { minOf(maxHeight.roundToPx() / TALL, maxWidth.roundToPx() / (2 * HALF)) }.coerceAtLeast(1)
        val u = with(LocalDensity.current) { whole.toDp() }
        val name = state?.me
        if (state == null || name == null) {
            Text(
                if (state == null) "Pair a PC on the PC page to send doodles." else state.message,
                Modifier.padding(60.dp), color = Dark, fontSize = 20.sp, textAlign = TextAlign.Center,
            )
        } else Row(Modifier.size(u * 2 * HALF, u * TALL)) {
            val context = LocalContext.current
            val font = remember { pixelPaint(context) }
            val ink = remember { Ink(font) }
            Log(state, font, whole, Modifier.size(u * HALF, u * TALL)) { ink.copy(it); sound(Sound.COPY) }
            Composer(state, name, colour, font, ink, whole.toFloat(), sound, Modifier.size(u * HALF, u * TALL))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Log(state: DoodleState, font: Paint, px: Int, modifier: Modifier, onCopy: (android.graphics.Bitmap) -> Unit) {
    val u = with(LocalDensity.current) { px.toDp() }
    val list = rememberLazyListState()
    val last = state.log.lastOrNull()?.key
    LaunchedEffect(last) { if (state.log.isNotEmpty()) list.animateScrollToItem(state.log.size) }
    Box(modifier.drawBehind {
        for (y in 0 until TALL step 4) drawRect(Stripe, Offset(0f, y * px * 1f), size.copy(height = 2f * px))
        drawRect(Edge, Offset((HALF - 2f) * px, 0f), size.copy(width = 1f * px))
    }) {
        LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(u * 12, u * 6, u * 14, u * 10), verticalArrangement = Arrangement.spacedBy(u * 4, Alignment.Bottom)) {
            items(state.log, { it.key }, { it.paper == null }) { item ->
                val paper = item.paper
                if (paper == null) Spacer(Modifier.fillMaxWidth().height(u * LINE_H).semantics { contentDescription = item.note + item.name }.drawBehind {
                    drawRect(Dark)
                    drawIntoCanvas {
                        it.nativeCanvas.scale(px.toFloat(), px.toFloat())
                        font.color = android.graphics.Color.WHITE
                        it.nativeCanvas.drawText(item.note, 5f, BASELINE, font)
                        font.color = 0xFFFFE14A.toInt()
                        it.nativeCanvas.drawText(item.name, 5f + font.width(item.note), BASELINE, font)
                    }
                })
                else Spacer(
                    Modifier.width(u * (PAPER_W + 2)).height(u * (item.rows * LINE_H + 2))
                        .clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Copy to your paper") { onCopy(paper) }
                        .semantics { contentDescription = "Doodle from ${item.name}" }
                        .drawBehind {
                            drawIntoCanvas {
                                it.nativeCanvas.scale(px.toFloat(), px.toFloat())
                                it.nativeCanvas.paper(1, 1, item.rows, item.colour.argb, item.name, paper, font)
                            }
                        },
                )
            }
        }
        if (state.alone) {
            Text("Only you so far. Invite friends in HomeDeck Companion, under Game wheel.", Modifier.align(Alignment.TopCenter).background(Ground).padding(8.dp), color = Dark, fontSize = 14.sp, textAlign = TextAlign.Center)
        }
    }
}

private val plain = Paint().apply { isAntiAlias = false }

private fun android.graphics.Canvas.box(x: Int, y: Int, w: Int, h: Int, colour: Int) {
    plain.color = colour
    drawRect(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat(), plain)
}

/** A box with its corners cut by one pixel. */
private fun android.graphics.Canvas.round(x: Int, y: Int, w: Int, h: Int, colour: Int) {
    box(x + 1, y, w - 2, h, colour)
    box(x, y + 1, w, h - 2, colour)
}

/** Ruled paper with someone's name on its corner, in their colour. [x] and [y] are of the paper inside its frame. */
private fun android.graphics.Canvas.paper(x: Int, y: Int, rows: Int, colour: Int, name: String, ink: android.graphics.Bitmap, font: Paint) {
    val h = rows * LINE_H
    val own = Color(colour)
    round(x - 1, y - 1, PAPER_W + 2, h + 2, colour)
    round(x, y, PAPER_W, h, 0xFFFFFFFF.toInt())
    for (line in 1 until rows) box(x + 2, y + line * LINE_H - 1, PAPER_W - 4, 1, lerp(Color.White, own, .3f).toArgb())
    val tab = font.width(name) + 8
    round(x - 1, y - 1, tab, LINE_H + 1, colour)
    round(x, y, tab - 2, LINE_H - 1, lerp(Color.White, own, .25f).toArgb())
    font.color = lerp(own, Color.Black, .35f).toArgb()
    drawText(name, x + 3f, y + BASELINE - 1, font)
    drawBitmap(ink, Rect(0, 0, PAPER_W, h), Rect(x, y, x + PAPER_W, y + h), null)
}

private enum class Tool { PEN, RAINBOW, RUBBER }

private const val DEL = "DEL"
private const val CAPS = "CAP"
private val LETTERS = listOf("1234567890", "qwertyuiop", "asdfghjkl⌫", "⇧zxcvbnm,.")
private val KEYBOARDS = listOf(
    LETTERS,
    listOf("àáâäãåæçèé", "êëìíîïñòóô", "öõøœùúûüýß", "¿¡ÄÅÆÉÖØÜ⌫"),
    listOf("!?&\"'~:;@#", "+-*/×÷=<>%", "()[]{}|\\^_", "€£$¥¢°•…,⌫"),
    listOf("☺☹♥♦♠♣★☆♪♫", "☀☁☂☃☎✉✂✿❄✈", "←→↑↓✓✗○●□■", "△▲▽▼◇◆☜☞∞⌫"),
)
private val KEYBOARD_NAMES = listOf("Ab", "é", "@")

private class Key(val label: String, val x: Int, val y: Int, val w: Int, val h: Int) {
    fun has(px: Float, py: Float) = px >= x && px < x + w && py >= y && py < y + h
}

private const val PAPER_X = 28
private const val PAPER_Y = 5
private const val KEYS_Y = 91
private const val ROW = 27
private const val TOOL_H = 27

/** Tapped once it holds for one letter, twice for all of them. */
private enum class Shift { NONE, ONE, ALL }

private val ACTIONS = listOf(Key("CLEAR", 27, KEYS_Y + 4 * ROW, 40, ROW), Key("RETRIEVE", 67, KEYS_Y + 4 * ROW, 61, ROW), Key(" ", 128, KEYS_Y + 4 * ROW, 33, ROW), Key("↵", 161, KEYS_Y + 4 * ROW, 24, ROW), Key("SEND", 185, KEYS_Y + 4 * ROW, 52, ROW))
private val TOOLS = List(8) { Key("$it", 1, 4 + it * (TOOL_H + 1) + if (it > 3) 4 else 0, 23, TOOL_H) }

private fun keysOf(board: Int): List<Key> = KEYBOARDS[board].flatMapIndexed { row, letters ->
    letters.mapIndexed { i, c -> Key(when (c) { '⌫' -> DEL; '⇧' -> CAPS; else -> if (board == 3) "$c\uFE0E" else "$c" }, 27 + i * 21, KEYS_Y + row * ROW, 21, ROW) }
} + ACTIONS

/** Every letter there is a key for. */
internal fun allLetters() = KEYBOARDS.indices.flatMap(::keysOf).map { it.label }.filter { it.codePointCount(0, it.length) == 1 && it !in " ↵" || it.endsWith('\uFE0E') }

@Composable
private fun Composer(state: DoodleState, name: String, colour: DoodleColour, font: Paint, ink: Ink, px: Float, sound: (Sound) -> Unit, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    var tool by remember { mutableStateOf(Tool.PEN) }
    var thick by remember { mutableStateOf(true) }
    var board by remember { mutableIntStateOf(0) }
    var shift by remember { mutableStateOf(Shift.NONE) }
    var pressed by remember { mutableStateOf<Key?>(null) }
    /** A letter on its way from the keyboard to the paper, and where it is. */
    var carried by remember { mutableStateOf<Pair<String, Offset>?>(null) }
    var sending by remember { mutableStateOf(false) }
    /** Typed before there is a name to send under. */
    var newName by remember { mutableStateOf("") }
    val naming by rememberUpdatedState(name.isEmpty())
    val own by rememberUpdatedState(colour)
    val play by rememberUpdatedState(sound)
    val keys = remember(board) { keysOf(board) }
    val shown by rememberUpdatedState(keys)
    val tabName = remember(name) { font.tabName(name) }
    LaunchedEffect(tabName) { ink.tab = if (name.isEmpty()) 0 else font.width(tabName) + 7 }

    fun letter(key: Key) = if (shift != Shift.NONE && board == 0) key.label.uppercase() else key.label

    fun send() {
        if (sending) return
        if (naming) {
            val wanted = newName.trim()
            if (wanted.isEmpty()) return play(Sound.NO)
            sending = true
            scope.launch {
                play(if (state.rename(wanted)) Sound.ENTER else Sound.NO)
                state.refresh(true)
                sending = false
            }
            return
        }
        if (ink.rows() == 0) return play(Sound.NO)
        sending = true
        scope.launch {
            val sent = state.send(own, ink)
            play(if (sent) Sound.SEND else Sound.NO)
            if (sent) {
                ink.clear()
                state.refresh(true)
            }
            sending = false
        }
    }

    /** What a key does the moment it is touched. Returns the letter it wrote, which may still be carried to the paper. */
    fun press(key: Key): String? {
        pressed = key
        var written: String? = null
        val worked = when (key.label) {
            "SEND" -> { send(); return null }
            "CLEAR" -> { ink.clear(); newName = ""; play(Sound.CLEAR); return null }
            "RETRIEVE" -> state.log.lastOrNull { it.paper != null }?.takeIf { !naming }?.let { ink.copy(it.paper!!); play(Sound.COPY); return null } != null
            DEL -> if (naming) newName.isNotEmpty().also { newName = newName.dropLast(1) } else ink.backspace()
            CAPS -> { shift = Shift.entries[(shift.ordinal + 1) % 3]; true }
            "↵" -> !naming && ink.newLine()
            else -> {
                written = letter(key)
                if (shift == Shift.ONE && key.label != " ") shift = Shift.NONE
                if (naming) (newName.length < 10).also { if (it) newName += written } else ink.type(written)
            }
        }
        play(if (worked) Sound.KEY else Sound.NO)
        return written.takeIf { worked && !naming && it != " " }
    }

    fun choose(i: Int) {
        when (i) {
            0 -> tool = if (tool == Tool.PEN) Tool.RAINBOW else Tool.PEN
            1 -> tool = Tool.RUBBER
            2 -> thick = true
            3 -> thick = false
            else -> board = i - 4
        }
        play(Sound.TOOL)
    }

    Box(modifier.semantics { contentDescription = "Drawing paper and keyboard" }.pointerInput(Unit) {
        fun Offset.onPaper() = Offset(x / px - PAPER_X, y / px - PAPER_Y)
        fun Offset.inPaper() = onPaper().let { it.x >= -1 && it.y >= -1 && it.x <= PAPER_W && it.y <= PAPER_H }
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            down.consume()
            if (down.position.inPaper()) {
                var at = down.position.onPaper()
                var since = 0f
                fun draw(to: Offset) {
                    if (naming) return
                    val rubber = tool == Tool.RUBBER
                    val size = if (rubber) { if (thick) 10 else 4 } else if (thick) 2 else 1
                    ink.stroke(at.x.toInt(), at.y.toInt(), to.x.toInt(), to.y.toInt(), size, rubber, tool == Tool.RAINBOW)
                    since += hypot(to.x - at.x, to.y - at.y)
                    if (since > 5f) {
                        since = 0f
                        play(if (rubber) Sound.RUBBER else Sound.PEN)
                    }
                    at = to
                }
                draw(at)
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (change.isConsumed) break // it has become a pinch
                    change.historical.forEach { draw(it.position.onPaper()) }
                    draw(change.position.onPaper())
                    change.consume()
                    if (!change.pressed) break
                }
                return@awaitEachGesture
            }
            // Tools and keys. A second finger may come down before the first is up: that is how people type.
            var finger: PointerId? = null
            var letter: String? = null
            fun touch(id: PointerId, at: Offset) {
                val (x, y) = at.x / px to at.y / px
                finger = id
                letter = null
                carried = null
                val t = TOOLS.indexOfFirst { it.has(x, y) }
                if (t >= 0) choose(t) else shown.firstOrNull { it.has(x, y) }?.let { letter = press(it) }
            }
            touch(down.id, down.position)
            do {
                val event = awaitPointerEvent()
                for (c in event.changes) {
                    if (c.changedToDownIgnoreConsumed()) touch(c.id, c.position)
                    else if (c.id == finger) letter?.let { l ->
                        if (carried == null && c.position.inPaper()) ink.backspace() // it was typed: now it is carried
                        if (carried != null || c.position.inPaper()) carried = l to c.position.onPaper()
                        if (!c.pressed) carried?.let { (_, p) ->
                            if (c.position.inPaper()) { ink.place(l, p.x.toInt(), p.y.toInt()); play(Sound.TOOL) }
                        }
                    }
                    c.consume()
                }
            } while (event.changes.any { it.pressed })
            pressed = null
            carried = null
        }
    }.drawBehind {
        ink.version // drawn again when it changes
        drawIntoCanvas { on ->
            val c = on.nativeCanvas
            c.scale(px, px)
            val accent = colour.argb
            val pale = lerp(Color.White, Color(accent), .3f).toArgb()
            fun face(key: Key, chosen: Boolean) {
                c.round(key.x, key.y, key.w - 1, key.h - 1, if (chosen) accent else Edge.toArgb())
                c.round(key.x + 1, key.y + 1, key.w - 3, key.h - 3, if (chosen) pale else 0xFFFFFFFF.toInt())
            }
            fun label(key: Key, text: String, colour: Int = Dark.toArgb()) {
                font.color = colour
                c.drawText(text, key.x + ((key.w - 1 - font.measureText(text)) / 2).toInt().toFloat(), key.y + (key.h - 1) / 2 + 5f, font)
            }
            TOOLS.forEachIndexed { i, key ->
                face(key, when (i) { 0 -> tool != Tool.RUBBER; 1 -> tool == Tool.RUBBER; 2 -> thick; 3 -> !thick; else -> board == i - 4 })
                when (i) {
                    0 -> c.icon(PEN_ICON, key, if (tool == Tool.RAINBOW) null else Dark.toArgb())
                    1 -> c.icon(RUBBER_ICON, key, Dark.toArgb())
                    2 -> c.icon(THICK_ICON, key, Dark.toArgb())
                    3 -> c.icon(THIN_ICON, key, Dark.toArgb())
                    7 -> c.icon(HEART_ICON, key, Dark.toArgb())
                    else -> label(key, KEYBOARD_NAMES[i - 4])
                }
            }
            c.paper(PAPER_X, PAPER_Y, LINES, accent, if (naming) "Your name?" else tabName, ink.bitmap, font)
            font.color = android.graphics.Color.BLACK
            if (naming) {
                c.drawText(newName + "_", PAPER_X + 8f, PAPER_Y + LINE_H * 2 + BASELINE, font)
                c.drawText("Type it below, then SEND.", PAPER_X + 8f, PAPER_Y + LINE_H * 4 + BASELINE, font)
            } else if (ink.x < PAPER_W - 1) c.box(PAPER_X + ink.x + 1, PAPER_Y + ink.line * LINE_H + 3, 1, 11, accent)
            for (key in keys) {
                val down = key === pressed || (key.label == CAPS && shift != Shift.NONE) || key.label == "SEND"
                face(key, down)
                if (key === pressed) c.round(key.x + 1, key.y + 1, key.w - 3, key.h - 3, accent)
                val dark = if (key === pressed) 0xFFFFFFFF.toInt() else Dark.toArgb()
                when (key.label) {
                    "↵" -> c.icon(ENTER_ICON, key, dark)
                    DEL -> c.icon(DEL_ICON, key, dark)
                    CAPS -> c.icon(if (shift == Shift.ALL) ALL_CAPS_ICON else CAPS_ICON, key, dark)
                    else -> label(key, letter(key), dark)
                }
            }
            carried?.let { (text, at) ->
                font.color = accent
                c.drawText(text, PAPER_X + at.x - font.width(text) / 2, PAPER_Y + at.y - LINE_H / 2 + BASELINE, font)
            }
            font.color = android.graphics.Color.BLACK // the ink writes with it too
        }
    })
}

/** Pictures on the tools, a letter for each pixel. */
private val PEN_ICON = listOf(
    ".........##.", "........#..#", ".......#.#.#", "......#...#.", ".....#...#..", "....#...#...",
    "...#...#....", "..#...#.....", ".##..#......", ".#.##.......", "###.........", "#...........",
)
private val RUBBER_ICON = listOf(
    "............", "......####..", ".....#....#.", "....#......#", "...#......##", "..####...#.#",
    ".#....#.#.#.", "#......#.#..", "#......##...", "#......#....", ".######.....", "............",
)
private val THICK_ICON = listOf("..........", ".......###", "......####", ".....###..", "....###...", "..####....", "####......", "###.......")
private val THIN_ICON = listOf("..........", "........##", ".......#..", "......#...", ".....#....", "...##.....", ".##.......", "#.........")
private val ENTER_ICON = listOf(".........##", ".........##", "...#.....##", "..##.....##", ".##########", "###########", ".##........", "..##.......", "...#.......")

private val DEL_ICON = listOf("...#########", "..#........#", ".#..#...#..#", "#....#.#...#", "#.....#....#", "#....#.#...#", ".#..#...#..#", "..#........#", "...#########")
private val CAPS_ICON = listOf(".....#.....", "....#.#....", "...#...#...", "..#.....#..", ".#.......#.", "####...####", "...#...#...", "...#...#...", "...#####...")
private val ALL_CAPS_ICON = listOf(".....#.....", "....###....", "...#####...", "..#######..", ".#########.", "###########", "...#####...", "...#####...", "...........", "...#####...")
private val HEART_ICON = listOf(".###...###.", "#####.#####", "###########", "###########", ".#########.", "..#######..", "...#####...", "....###....", ".....#.....")

/** In the middle of [key]. No [colour]: every colour. */
private fun android.graphics.Canvas.icon(rows: List<String>, key: Key, colour: Int?) {
    val left = key.x + (key.w - 1 - rows[0].length) / 2
    val top = key.y + (key.h - 1 - rows.size) / 2
    rows.forEachIndexed { y, row ->
        row.forEachIndexed { x, on ->
            if (on == '#') box(left + x, top + y, 1, 1, colour ?: android.graphics.Color.HSVToColor(floatArrayOf((x - y + 12) * 14f % 360f, 1f, .9f)))
        }
    }
}

/** Plays what the page asks for, unless [silent]. Scratches come faster than they can be heard, so some are skipped. */
@Composable
internal fun rememberDoodleSounds(silent: () -> Boolean): (Sound) -> Unit {
    val sounds = remember { DoodleSounds() }
    DisposableEffect(Unit) { onDispose { sounds.release() } }
    val quiet by rememberUpdatedState(silent)
    val scratches = remember { Channel<Sound>(Channel.CONFLATED) }
    LaunchedEffect(Unit) { withContext(Dispatchers.Default) { for (s in scratches) { sounds.play(s); delay(30) } } }
    val scope = rememberCoroutineScope()
    return remember {
        { sound ->
            if (!quiet()) {
                if (sound == Sound.PEN || sound == Sound.RUBBER) scratches.trySend(sound) else scope.launch(Dispatchers.Default) { sounds.play(sound) }
            }
        }
    }
}
