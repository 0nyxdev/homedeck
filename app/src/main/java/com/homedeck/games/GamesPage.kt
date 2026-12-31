package com.homedeck.games

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.homedeck.media.PcClient
import com.homedeck.media.PcGame
import com.homedeck.media.PcPairing
import com.homedeck.media.PcRefused
import com.homedeck.ui.LocalPalette
import com.homedeck.ui.Skeleton
import com.homedeck.wheel.WheelPrompt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.math.roundToInt

/** A finger has to rest this long before its tile lights up, so a scroll doesn't. */
private const val PRESS_MS = 80L

private const val LABELS_MS = 400L

private const val AHEAD_MS = 5_000L

/** Where the tiles are, in pixels, with nothing scrolled. */
internal class GameLayout(width: Int, val gap: Int, private val count: Int) {
    val tile = ((width - gap * (COLUMNS - 1)) / COLUMNS).coerceAtLeast(1).let { IntSize(it, it * 3 / 2) }
    val height get() = (count + COLUMNS - 1) / COLUMNS * (tile.height + gap)

    fun place(index: Int) = IntOffset(index % COLUMNS * (tile.width + gap), index / COLUMNS * (tile.height + gap))

    /** The tiles in rows that show at least partly. */
    fun visible(scrolled: Int, viewHeight: Int): IntRange {
        val row = tile.height + gap
        val end = ((scrolled + viewHeight + row - 1) / row * COLUMNS).coerceAtMost(count)
        return (scrolled / row * COLUMNS).coerceAtMost(end) until end
    }

    /** The tile at a point, or null between tiles and past the last one. */
    fun at(x: Float, y: Float): Int? {
        val column = (x / (tile.width + gap)).toInt()
        val index = (y / (tile.height + gap)).toInt() * COLUMNS + column
        return index.takeIf { x >= 0 && y >= 0 && column < COLUMNS && it < count && x % (tile.width + gap) < tile.width && y % (tile.height + gap) < tile.height }
    }

    companion object {
        const val COLUMNS = 6
    }
}

/** The PC's installed games, most recently played first. Tap one to start it on the PC. */
@Composable
internal fun GamesPage(code: String?, onPage: () -> Boolean) {
    val folder = File(LocalContext.current.cacheDir, "game-covers")
    val client = remember(code) { code?.let(PcPairing::parse)?.let(::PcClient) }
    val state = remember(client, folder) { client?.let { GamesState(it, folder) } }
    GamesPage(state, addGame = client?.let { it::addWheelGame }, onPage = onPage)
}

@Composable
internal fun GamesPage(state: GamesState?, onPage: () -> Boolean) = GamesPage(state, null, onPage)

@Composable
private fun GamesPage(state: GamesState?, addGame: (suspend (String) -> Unit)?, onPage: () -> Boolean) {
    val scope = rememberCoroutineScope()
    var selected by remember(state) { mutableStateOf<PcGame?>(null) }
    var result by remember(state) { mutableStateOf<String?>(null) }
    var adding by remember(state) { mutableStateOf(false) }
    selected?.let { game ->
        val cover = state?.tile(game) as? Tile.Cover
        WheelPrompt(
            "Add to Game Night Wheel?", game.name, "Cancel", if (adding) "Adding…" else "Add",
            onNo = { if (!adding) selected = null },
            onYes = {
                if (!adding) {
                    adding = true
                    scope.launch {
                        try {
                            addGame?.invoke(game.id)
                            result = "Added to Game Night Wheel."
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            result = if (e is PcRefused) e.message else "Couldn't reach HomeDeck Companion."
                        } finally {
                            adding = false
                            selected = null
                        }
                    }
                }
            },
        )
    }
    state?.let { Refresh(it, onPage) }
    val p = LocalPalette.current
    Column(Modifier.fillMaxSize().padding(start = 32.dp, end = 32.dp, top = 20.dp)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
            Text(state?.games?.size?.takeIf { it > 0 }?.let { "Games ($it)" } ?: "Games", color = p.text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            Message(state, result)
        }
        if (state?.waiting == true) Column(Modifier.clipToBounds(), Arrangement.spacedBy(12.dp)) {
            repeat(2) {
                Row(Modifier.wrapContentHeight(Alignment.Top, unbounded = true), Arrangement.spacedBy(12.dp)) {
                    repeat(GameLayout.COLUMNS) { Skeleton(Modifier.weight(1f).aspectRatio(2 / 3f), onPage, RoundedCornerShape(12.dp)) }
                }
            }
        } else if (state != null) GameGrid(state, onPage, onLongPress = addGame?.let {
            { game ->
                result = null
                selected = game
            }
        })
    }
}

/** On its own, so a changed message doesn't touch the grid. */
@Composable
private fun Message(state: GamesState?, result: String?) = Text(
    state?.message?.takeIf { it.isNotEmpty() } ?: result ?: state?.message ?: "Pair a PC on the next page to see its games here.",
    color = LocalPalette.current.muted, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
)

/**
 * One drawing, not a composable per game: composing a row of tiles as it scrolls in takes the Show several frames.
 * Scrolling only moves the finished drawing.
 */
@Composable
private fun GameGrid(state: GamesState, onPage: () -> Boolean, onLongPress: ((PcGame) -> Unit)?) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val p = LocalPalette.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    val viewHeight = constraints.maxHeight
    val gap = with(density) { 12.dp.roundToPx() }
    val games = state.games
    val layout = remember(games.size, constraints.maxWidth, gap) { GameLayout(constraints.maxWidth, gap, games.size) }
    val current by rememberUpdatedState(layout)
    val longPress by rememberUpdatedState(onLongPress)
    // Changes only when a row comes in or leaves, and only then is anything drawn again.
    val rows by remember(layout, viewHeight) { derivedStateOf(structuralEqualityPolicy()) { layout.visible(scroll.value, viewHeight) } }
    var pressed by remember { mutableIntStateOf(-1) }
    val graphics = LocalGraphicsContext.current
    val kept = remember(graphics, layout) { RowDrawings(graphics) }
    DisposableEffect(kept) { onDispose(kept::release) }

    Load(state, layout.tile, onPage)
    LaunchedEffect(state) {
        snapshotFlow { current.visible(scroll.value, viewHeight) }.collect(state::look)
    }

    Box(
        Modifier.fillMaxSize().testTag("games-grid").clipToBounds()
            .pointerInput(state, onLongPress != null) {
                fun under(at: Offset) = current.at(at.x, at.y + scroll.value)
                detectTapGestures(
                    onPress = { at ->
                        if (withTimeoutOrNull(PRESS_MS) { tryAwaitRelease() } == null) {
                            pressed = under(at) ?: -1
                            tryAwaitRelease()
                            pressed = -1
                        }
                    },
                    onLongPress = if (onLongPress == null) null else { at ->
                        under(at)?.let(state.games::getOrNull)?.takeIf { it.store == "Steam" }?.let { longPress?.invoke(it) }
                    },
                    onTap = { at -> under(at)?.let(state.games::getOrNull)?.let { scope.launch { state.launch(it) } } },
                )
            }
            .verticalScroll(scroll),
    ) {
        // The space at the end clears the page dots.
        Box(
            Modifier.fillMaxWidth().height(with(density) { layout.height.toDp() } + 22.dp).drawBehind {
                state.arrived // drawn again when a tile on screen is ready
                kept.draw(this, rows, layout, { state.tile(games[it]) }, pressed, p.text)
            },
        )
        Labels(games, layout, { scroll.isScrollInProgress }, { rows }, onLongPress) { scope.launch { state.launch(it) } }
    }
}

/** Keeps each row's drawing while it is on screen, so a row scrolling in costs one row and not the whole screen. */
private class RowDrawings(private val graphics: GraphicsContext) {
    /** [drawn] is what the layer shows, to tell when it has to be drawn again. */
    private class Row(val layer: GraphicsLayer, var drawn: List<Any?> = emptyList())

    private val rows = HashMap<Int, Row>()
    private val spare = ArrayList<Row>()

    fun draw(scope: DrawScope, visible: IntRange, layout: GameLayout, tile: (Int) -> Tile?, pressed: Int, colour: Color) = with(scope) {
        val shown = visible.first / GameLayout.COLUMNS..visible.last.floorDiv(GameLayout.COLUMNS)
        rows.entries.removeAll { (row, it) -> (row !in shown).also { gone -> if (gone) spare += it } }
        for (row in shown) {
            val first = row * GameLayout.COLUMNS
            val tiles = (first..minOf(first + GameLayout.COLUMNS - 1, visible.last)).map(tile)
            val on = pressed - first
            val drawing = rows.getOrPut(row) { spare.removeLastOrNull()?.also { it.drawn = emptyList() } ?: Row(graphics.createGraphicsLayer()) }
            val wanted = tiles + colour + on.takeIf { it in tiles.indices }
            if (drawing.drawn != wanted) {
                drawing.drawn = wanted
                // A density of its own: this scope's would lead back to itself once the layer draws through it.
                drawing.layer.record(Density(density, fontScale), layoutDirection, IntSize(size.width.roundToInt(), layout.tile.height)) {
                    tiles.forEachIndexed { i, tile -> translate(left = layout.place(i).x.toFloat()) { drawTile(tile, layout.tile, colour, i == on) } }
                }
            }
            drawing.layer.topLeft = IntOffset(0, layout.place(first).y)
            drawLayer(drawing.layer)
        }
    }

    fun release() {
        (rows.values + spare).forEach { graphics.releaseGraphicsLayer(it.layer) }
        rows.clear()
        spare.clear()
    }
}

private fun DrawScope.drawTile(tile: Tile?, at: IntSize, colour: Color, pressed: Boolean) {
    val corner = CornerRadius(12.dp.toPx())
    val size = at.toSize()
    if (tile is Tile.Cover) drawRoundRect(tile.brush, size = size, cornerRadius = corner)
    else drawRoundRect(colour, size = size, cornerRadius = corner, alpha = .08f)
    if (tile is Tile.Name) drawText(tile.text, colour, Offset((size.width - tile.text.size.width) / 2, (size.height - tile.text.size.height) / 2))
    if (pressed) drawRoundRect(colour, size = size, cornerRadius = corner, alpha = .2f)
}

/** Refreshes the list while the page is on screen, with or without a list to show yet. */
@Composable
private fun Refresh(state: GamesState, onPage: () -> Boolean) {
    val lifecycle = (LocalContext.current as LifecycleOwner).lifecycle
    LaunchedEffect(state, lifecycle) {
        snapshotFlow(onPage).collectLatest { shown ->
            if (shown) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                coroutineScope {
                    launch { while (true) delay(if (state.refresh()) 60_000 else 2_000) }
                }
            }
        }
    }
}

/** Has the tiles of the list ready before the page is opened. */
@Composable
private fun Load(state: GamesState, tile: IntSize, onPage: () -> Boolean) {
    val lifecycle = (LocalContext.current as LifecycleOwner).lifecycle
    val density = LocalDensity.current
    val fonts = LocalFontFamilyResolver.current
    val direction = LocalLayoutDirection.current
    val style = LocalTextStyle.current.merge(TextStyle(fontSize = 15.sp, lineHeight = 18.sp, textAlign = TextAlign.Center))
    LaunchedEffect(state, lifecycle, tile, density, style) {
        val room = Constraints(maxWidth = (tile.width - with(density) { 16.dp.roundToPx() }).coerceAtLeast(0))
        // Once HomeDeck itself has started, or at once when the page is opened.
        withTimeoutOrNull(AHEAD_MS) { snapshotFlow(onPage).first { it } }
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // Off the main thread, so each name gets a measurer of its own: they can't be shared between threads.
            state.load(tile) { TextMeasurer(fonts, density, direction, 0).measure(it, style, TextOverflow.Ellipsis, maxLines = 5, constraints = room) }
        }
    }
}

/** What a screen reader and the tests find: a named button over each tile on screen, put there once scrolling has stopped for a while. */
@Composable
private fun Labels(games: List<PcGame>, layout: GameLayout, scrolling: () -> Boolean, visible: () -> IntRange, longPress: ((PcGame) -> Unit)?, onClick: (PcGame) -> Unit) {
    var shown by remember { mutableStateOf(IntRange.EMPTY) }
    LaunchedEffect(layout) {
        snapshotFlow { if (scrolling()) null else visible() }.collectLatest {
            if (it == null) return@collectLatest
            delay(LABELS_MS) // between two swipes, adding them would hold up the second
            shown = it
        }
    }
    val size = with(LocalDensity.current) { Modifier.size(layout.tile.width.toDp(), layout.tile.height.toDp()) }
    for (i in shown) {
        val game = games.getOrNull(i) ?: break
        key(game.id) {
            Box(Modifier.offset { layout.place(i) }.then(size).semantics {
                contentDescription = game.name
                role = Role.Button
                if (longPress != null && game.store == "Steam") {
                    onLongClick("Add to Game Night Wheel") { longPress(game); true }
                }
                onClick("Start") { onClick(game); true }
            })
        }
    }
}
