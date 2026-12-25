package com.homedeck.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.homedeck.ui.LocalPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private const val COLUMNS = 6

/** Covers kept decoded: about five screens' worth, 75 KB each. */
private const val COVERS_KEPT = 60

/** A tile has to stay this long before its cover is fetched, so a fling doesn't load everything it passes. */
private const val SETTLE_MS = 100L

internal class GamesState(private val client: PcClient) {
    var games by mutableStateOf<List<PcGame>>(emptyList())
        private set
    /** Why there is nothing to show, or what happened to the last tap. */
    var message by mutableStateOf("Looking for games on your PC…")
        private set
    private var starting = false
    private val covers = LruCache<String, ImageBitmap>(COVERS_KEPT)
    private val fetches = Semaphore(3)

    /** Returns whether the PC has finished looking. */
    suspend fun refresh(): Boolean {
        val found = try {
            client.games()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (games.isEmpty()) {
                message = if (isUnreachable(e)) "Reconnecting to your PC… Check that it's on and HomeDeck Companion is running."
                else "Update HomeDeck Companion on your PC to see its games here."
            }
            return false
        }
        if (found.ready) {
            if (found.games != games) games = found.games // an equal list would still redraw every tile
            if (!starting) message = if (games.isEmpty()) "No games found on your PC. Steam, Epic, GOG and Ubisoft games show up here." else ""
        }
        return found.ready
    }

    fun cached(id: String): ImageBitmap? = covers[id]

    suspend fun cover(id: String): ImageBitmap? = fetches.withPermit {
        covers[id] ?: try {
            client.gameCover(id)?.let { bytes ->
                withContext(Dispatchers.Default) {
                    // Half the memory of ARGB, and a photo-like cover doesn't show it.
                    val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
                    // Uploaded to the GPU here rather than in the middle of a scroll.
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.apply { prepareToDraw() }?.asImageBitmap()
                }
            }?.also { covers.put(id, it) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    suspend fun launch(game: PcGame) {
        if (starting) return
        starting = true
        message = "Starting ${game.name}…"
        try {
            client.startGame(game.id)
            delay(4_000)
            message = ""
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            message = "${game.name} did not start. ${if (e is PcRefused) e.message.orEmpty() else "The PC can't be reached."}"
        } finally {
            starting = false
        }
    }
}

/** The PC's installed games, most recently played first. Tap one to start it on the PC. */
@Composable
internal fun GamesPage(code: String?, onPage: () -> Boolean) {
    val p = LocalPalette.current
    val state = remember(code) { code?.let(PcPairing::parse)?.let { GamesState(PcClient(it)) } }
    val lifecycle = (LocalContext.current as LifecycleOwner).lifecycle
    LaunchedEffect(state, lifecycle) {
        if (state == null) return@LaunchedEffect
        snapshotFlow(onPage).collectLatest { shown ->
            if (shown) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) delay(if (state.refresh()) 60_000 else 2_000)
            }
        }
    }
    Column(Modifier.fillMaxSize().background(p.background).padding(start = 32.dp, end = 32.dp, top = 20.dp)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
            Text("Games", color = p.text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            Message(state)
        }
        if (state != null) GameGrid(state)
    }
}

/** On its own, so a changed message doesn't touch the grid. */
@Composable
private fun Message(state: GamesState?) = Text(
    state?.message ?: "Pair a PC on the next page to see its games here.",
    color = LocalPalette.current.muted, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
)

@Composable
private fun GameGrid(state: GamesState) {
    val scope = rememberCoroutineScope()
    LazyVerticalGrid(
        GridCells.Fixed(COLUMNS),
        Modifier.fillMaxSize().testTag("games-grid"),
        // Bottom padding clears the page dots.
        contentPadding = PaddingValues(bottom = 34.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(state.games, key = { it.id }, contentType = { 0 }) { game ->
            GameTile(state, game) { scope.launch { state.launch(game) } }
        }
    }
}

@Composable
private fun GameTile(state: GamesState, game: PcGame, onClick: () -> Unit) {
    val p = LocalPalette.current
    val cover = remember(state, game) { mutableStateOf(state.cached(game.id)) }
    // Only a game without a picture gets its name written out: laying out text is most of what a tile costs.
    var named by remember(state, game) { mutableStateOf(!game.cover) }
    LaunchedEffect(cover) {
        if (cover.value != null || named) return@LaunchedEffect
        delay(SETTLE_MS)
        cover.value = state.cover(game.id)
        named = cover.value == null
    }
    Box(
        Modifier.fillMaxWidth().aspectRatio(2f / 3f)
            .clip(RoundedCornerShape(12.dp))
            // Read while drawing, so a cover arriving mid-scroll repaints its tile and nothing more.
            .drawBehind {
                val image = cover.value
                if (image == null) drawRect(p.text, alpha = .08f)
                else drawImage(image, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
            }
            .clickable(role = Role.Button, onClickLabel = "Start", onClick = onClick)
            .semantics { contentDescription = game.name },
        contentAlignment = Alignment.Center,
    ) {
        if (named) {
            Text(game.name, Modifier.padding(8.dp), color = p.text, fontSize = 15.sp, lineHeight = 18.sp,
                textAlign = TextAlign.Center, maxLines = 5, overflow = TextOverflow.Ellipsis)
        }
    }
}
