package com.homedeck.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.homedeck.settings.Settings
import com.homedeck.settings.EntityGroup
import com.homedeck.settings.entityGroups
import com.homedeck.settings.entityIds
import com.homedeck.ui.LocalPalette
import com.homedeck.ui.Skeleton
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.roundToInt

private val Corner = RoundedCornerShape(24.dp)
private val Gap = 12.dp

/** Home Assistant tiles, and a line on what Uptime Kuma sees. Asks for either only while it is on the screen. */
@Composable
internal fun HomePage(state: HomeState, settings: Settings, onPage: () -> Boolean) {
    val ids = remember(settings.homeEntities) { entityIds(settings.homeEntities) }
    var kuma by remember(settings.kumaUrl) { mutableStateOf<KumaStatus?>(null) }
    WhileShown(onPage, ids, settings.haBaseUrl, every = 5_000) { state.refresh(ids) }
    val measured = remember(state.tiles) { state.tiles.filter { it.measured }.map { it.id } }
    if (measured.isNotEmpty()) WhileShown(onPage, measured, settings.haBaseUrl, every = 60_000) { state.refreshGraphs(measured) }
    if (settings.kumaUrl.isNotBlank()) WhileShown(onPage, settings.kumaUrl, every = 60_000) { kuma = fetchKuma(settings.kumaUrl) }

    val p = LocalPalette.current
    Column(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 30.dp), verticalArrangement = Arrangement.spacedBy(Gap)) {
        val screens = remember(state.tiles, settings.homeGroups) { rows(state.tiles, entityGroups(settings.homeGroups)).chunked(ROWS) }
        var screen by rememberSaveable { mutableIntStateOf(0) }
        val at = screen.coerceIn(0, maxOf(0, screens.lastIndex))
        val message = state.message
        if (state.loading) repeat(ROWS) {
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(Gap)) {
                repeat(COLUMNS) { Skeleton(Modifier.weight(1f).fillMaxHeight(), onPage) }
            }
        } else if (message != null) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(message, Modifier.padding(horizontal = 60.dp), color = p.muted, fontSize = 20.sp, textAlign = TextAlign.Center)
            }
        } else {
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val cell = (maxWidth - Gap * (COLUMNS - 1)) / COLUMNS
                fun span(cells: Int) = cell * cells + Gap * (cells - 1)
                Column(verticalArrangement = Arrangement.spacedBy(Gap)) {
                    repeat(ROWS) { n ->
                        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(Gap)) {
                            screens.getOrNull(at)?.getOrNull(n).orEmpty().forEach { part ->
                                Column(Modifier.width(span(part.cells))) {
                                    if (part.name != null) GroupName(part.name)
                                    Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(Gap)) {
                                        part.tiles.forEach { tile ->
                                            key(tile.id) {
                                                val c = tile.climate
                                                val size = Modifier.width(span(tile.cells))
                                                if (c != null) ClimateTile(tile, c, size, state, compact = part.name != null)
                                                else Tile(tile, size, state.graphs[tile.id].orEmpty(), compact = part.name != null, onClick = { state.tap(it) }, onLevel = state::setLevel)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        // Up and down is for brightness, so what doesn't fit is a button away rather than a scroll.
        val more = message == null && screens.size > 1
        if (settings.kumaUrl.isNotBlank() || more) Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
            if (settings.kumaUrl.isNotBlank()) KumaLine(kuma, Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
            if (more) Button("${at + 1} / ${screens.size}  ›", Modifier.width(110.dp).height(56.dp), 18, "More devices") { screen = (at + 1) % screens.size }
        }
    }
}

@Composable
private fun WhileShown(onPage: () -> Boolean, vararg keys: Any?, every: Long, block: suspend () -> Unit) {
    val lifecycle = (LocalContext.current as LifecycleOwner).lifecycle
    val shown by rememberUpdatedState(onPage)
    LaunchedEffect(lifecycle, *keys) {
        snapshotFlow { shown() }.collectLatest { on ->
            if (on) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    block()
                    delay(every)
                }
            }
        }
    }
}

private const val COLUMNS = 4
private const val ROWS = 2
private val HomeTile.cells get() = if (climate != null) 2 else 1

/** Tiles side by side in a row, under their group's name; no name when nothing is grouped. */
internal data class RowPart(val name: String?, val tiles: List<HomeTile>) {
    val cells get() = tiles.sumOf { it.cells }
}

/** In order, starting a new row when the next one doesn't fit. */
private fun <T> wrap(items: List<T>, cells: (T) -> Int): List<List<T>> = items.fold(mutableListOf<MutableList<T>>()) { rows, item ->
    val last = rows.lastOrNull()
    if (last != null && last.sumOf(cells) + cells(item) <= COLUMNS) last += item else rows += mutableListOf(item)
    rows
}

/**
 * Small groups share a row; one too wide for a row goes on in the next, with its name again.
 * What is in no group comes last. A group's entity that isn't on the page is skipped.
 */
internal fun rows(tiles: List<HomeTile>, groups: List<EntityGroup> = emptyList()): List<List<RowPart>> {
    val left = tiles.associateByTo(LinkedHashMap()) { it.id }
    val named = groups.map { g -> g.name to g.ids.mapNotNull(left::remove) }.filter { it.second.isNotEmpty() }
    val parts = named + ((if (named.isEmpty()) null else "Other") to left.values.toList())
    return wrap(parts.flatMap { (name, of) -> wrap(of) { it.cells }.map { RowPart(name, it) } }) { it.cells }
}

/** The name, and a line as wide as the group so it's clear what belongs to it. */
@Composable
private fun GroupName(name: String) {
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 6.dp).height(20.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            name, Modifier.semantics { heading() }, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold,
            color = p.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Box(Modifier.weight(1f).height(1.dp).background(p.text.copy(alpha = 0.14f)))
    }
}

/** Filled as far as the light is bright. Tap for on or off; one that dims is also dragged up and down. */
@Composable
private fun Tile(tile: HomeTile, modifier: Modifier, graph: List<Float?>, compact: Boolean, onClick: (HomeTile) -> Unit, onLevel: (HomeTile, Float) -> Unit) {
    val p = LocalPalette.current
    val now by rememberUpdatedState(tile)
    val changeLevel by rememberUpdatedState(onLevel)
    val target = if (tile.on) tile.level ?: 1f else 0f
    val animatedFill by animateFloatAsState(target, tween(200), label = "Home tile fill")
    var draggedLevel by remember { mutableStateOf<Float?>(null) }
    val adjusts = tile.level != null
    val displayedLevel = draggedLevel ?: target
    val percentage = (displayedLevel * 100).roundToInt()
        .takeIf { adjusts && tile.id.startsWith("light.") && it in 1..99 }
    Box(
        modifier.fillMaxHeight().clip(Corner).background(p.text.copy(alpha = 0.07f))
            .clickable(enabled = tile.action != TileAction.None, role = Role.Button) { onClick(now) }
            .then(if (!adjusts) Modifier else Modifier
                .semantics {
                    progressBarRangeInfo = ProgressBarRangeInfo(target, 0f..1f)
                    setProgress { changeLevel(now, it); true }
                }
                .pointerInput(tile.id) {
                    try {
                        detectVerticalDragGestures(
                            onDragStart = { draggedLevel = animatedFill },
                            onDragEnd = {
                                draggedLevel?.let { changeLevel(now, it) }
                                draggedLevel = null
                            },
                            onDragCancel = { draggedLevel = null },
                        ) { change, dy ->
                            change.consume()
                            draggedLevel = ((draggedLevel ?: animatedFill) - dy / size.height).coerceIn(0f, 1f)
                        }
                    } finally {
                        draggedLevel = null
                    }
                }),
    ) {
        if (graph.isNotEmpty()) Graph(graph, p.text, Modifier.matchParentSize())
        TileText(tile, p.text, if (tile.failed) p.warn else p.muted, percentage, compact)
        // The same again in the other colours, seen only where it is filled, so the text reads on both sides of the edge.
        Box(Modifier.matchParentSize().clearAndSetSemantics {}.drawWithContent {
            clipRect(top = size.height * (1 - (draggedLevel ?: animatedFill))) {
                drawRect(if (adjusts) Color.White else p.text)
                this@drawWithContent.drawContent()
            }
        }) { TileText(tile, p.background, p.background.copy(alpha = 0.65f), percentage, compact) }
    }
}

/** A soft line with a fade under it, low on the card so the text stays easy to read. */
@Composable
private fun Graph(heights: List<Float?>, colour: Color, modifier: Modifier) {
    Spacer(modifier.drawWithCache {
        val stroke = 2.dp.toPx()
        val top = size.height * 0.42f
        val bottom = size.height * 0.94f
        val step = size.width / (heights.size - 1)
        val points = heights.mapIndexedNotNull { i, h -> h?.let { Offset(i * step, bottom - it * (bottom - top)) } }
        val line = Path().apply {
            moveTo(points[0].x, points[0].y)
            points.zipWithNext { a, b ->
                val middle = (a.x + b.x) / 2
                cubicTo(middle, a.y, middle, b.y, b.x, b.y)
            }
        }
        val under = Path().apply {
            addPath(line)
            lineTo(points.last().x, size.height)
            lineTo(points[0].x, size.height)
            close()
        }
        val fade = Brush.verticalGradient(listOf(colour.copy(alpha = 0.20f), colour.copy(alpha = 0.03f)), top, size.height)
        onDrawBehind {
            drawPath(under, fade)
            drawPath(line, colour.copy(alpha = 0.32f), style = Stroke(stroke, cap = StrokeCap.Round))
        }
    })
}

@Composable
private fun TileText(tile: HomeTile, name: Color, status: Color, percentage: Int?, compact: Boolean) {
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = if (compact) 12.dp else 16.dp)) {
        Text(tile.name, fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, color = name, maxLines = if (compact) 2 else 3, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.weight(1f))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tile.status, Modifier.weight(1f), fontSize = 16.sp, lineHeight = 20.sp, color = status, maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis)
            if (percentage != null) Text("$percentage%", fontSize = 16.sp, lineHeight = 20.sp, color = status, maxLines = 1)
        }
    }
}

@Composable
private fun ClimateTile(tile: HomeTile, c: Climate, modifier: Modifier, state: HomeState, compact: Boolean) {
    val p = LocalPalette.current
    Row(
        modifier.fillMaxHeight().clip(Corner).background(p.text.copy(alpha = 0.07f)).padding(horizontal = 20.dp, vertical = if (compact) 8.dp else 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(tile.name, fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.weight(1f))
            Text(c.current?.let(::degrees) ?: "–", fontSize = 36.sp, lineHeight = 40.sp, fontWeight = FontWeight.SemiBold, color = p.text, maxLines = 1)
            Text(
                tile.status, fontSize = 16.sp, lineHeight = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (tile.failed || c.heating || c.boosted) p.warn else p.muted,
            )
        }
        Column(Modifier.width(180.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp, Alignment.CenterVertically)) {
            val round = Modifier.size(if (compact) 46.dp else 52.dp)
            if (c.target != null) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Button("−", round, 28, "Cooler") { state.adjust(tile, -1) }
                Text(degrees(c.target), fontSize = 26.sp, fontWeight = FontWeight.SemiBold, color = p.text, maxLines = 1)
                Button("+", round, 28, "Warmer") { state.adjust(tile, 1) }
            }
            val preset = if (c.boosted) c.cancel else c.boost
            if (preset != null) Button(if (c.boosted) "Cancel boost" else preset, Modifier.fillMaxWidth().height(if (compact) 40.dp else 44.dp), 16) { state.boost(tile) }
        }
    }
}

@Composable
private fun Button(label: String, modifier: Modifier, size: Int, description: String = label, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(
        modifier.clip(RoundedCornerShape(30.dp)).background(p.text.copy(alpha = 0.12f))
            .clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { Text(label, fontSize = size.sp, fontWeight = FontWeight.SemiBold, color = p.text, maxLines = 1) }
}

@Composable
private fun KumaLine(status: KumaStatus?, modifier: Modifier) {
    val p = LocalPalette.current
    val colour = when (status?.level) {
        KumaStatus.Level.Up -> p.ok
        KumaStatus.Level.Waiting -> p.warn
        KumaStatus.Level.Down -> p.alarm
        null -> p.muted
    }
    val down = status?.level == KumaStatus.Level.Down
    Row(
        modifier.height(56.dp).clip(Corner).background(if (down) p.alarm.copy(alpha = 0.16f) else p.text.copy(alpha = 0.07f)).padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(colour))
        Spacer(Modifier.width(12.dp))
        Text("Services", fontSize = 16.sp, color = p.muted)
        Spacer(Modifier.width(16.dp))
        Text(
            status?.text ?: "Checking…", Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
            color = if (down) p.alarm else p.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}
