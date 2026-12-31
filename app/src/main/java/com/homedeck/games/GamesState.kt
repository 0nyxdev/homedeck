package com.homedeck.games

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.IntSize
import androidx.core.graphics.scale
import com.homedeck.media.PcClient
import com.homedeck.media.PcGame
import com.homedeck.media.PcGames
import com.homedeck.media.PcRefused
import com.homedeck.media.isUnreachable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Tiles kept ready on each side of the ones on screen: about five screens' worth, 60 KB each. */
private const val AHEAD = 100

/** Dropped only once this many have piled up, not a few at every row. */
private const val KEPT = AHEAD * 2 + 72

/** Two, so the Show's four slow cores have room left for the scrolling itself. */
private const val LOADERS = 2

/** A cover on disk is asked for again after this long: Steam does change them. */
private const val COVER_AGE_MS = 7 * 24 * 3_600_000L

/** What a tile shows once it is ready. Until then it is an empty card. */
internal sealed interface Tile {
    class Cover(val brush: ShaderBrush) : Tile
    class Name(val text: TextLayoutResult) : Tile
}

/** The PC's games and their tiles. Everything here runs on the main thread, except reading and decoding covers. */
internal class GamesState(
    private val list: suspend () -> PcGames,
    private val fetchCover: suspend (String) -> ByteArray?,
    private val start: suspend (String) -> Unit,
    private val folder: File,
    /** The list as last seen, so the page opens full while the PC is asked again. */
    private val saved: File? = null,
) {
    constructor(client: PcClient, folder: File) : this(client::games, client::gameCover, client::startGame, folder, File("${folder.path}.json"))

    var games by mutableStateOf(runCatching { Json.decodeFromString<PcGames>(saved!!.readText()).games }.getOrDefault(emptyList()))
        private set
    /** Why there is nothing to show, or what happened to the last tap. */
    var message by mutableStateOf(if (games.isEmpty()) LOOKING else "")
        private set
    /** Not known yet, rather than none. */
    val waiting get() = games.isEmpty() && message == LOOKING
    /** Goes up when a tile on screen is ready, so the grid is drawn again. */
    var arrived by mutableIntStateOf(0)
        private set
    private var starting = false

    private val tiles = HashMap<String, Tile>()
    private val loading = HashSet<String>()
    /** Shown by name because the PC couldn't be asked; after the next refresh they move to [retry]. */
    private val failed = HashSet<String>()
    private val retry = HashSet<String>()
    private var tileSize = IntSize.Zero
    private var view = IntRange.EMPTY
    /** Goes up when there may be something new to load. */
    private val changes = MutableStateFlow(0)

    /** Returns whether the PC has finished looking. */
    suspend fun refresh(): Boolean {
        val found = try {
            list()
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
            if (found.games != games) {
                // A game that gained or lost its cover starts over; the rest keep their tiles.
                val before = games.associateBy { it.id }
                found.games.forEach { if (before[it.id] != it) tiles.remove(it.id) }
                games = found.games
                forgetOldCovers(found.games)
                withContext(Dispatchers.IO) { runCatching { saved?.writeText(Json.encodeToString(found)) } }
            }
            retry += failed
            failed.clear()
            changes.update { it + 1 }
            if (!starting) message = if (games.isEmpty()) "No games found on your PC. Steam, Epic, GOG and Ubisoft games show up here." else ""
        }
        return found.ready
    }

    fun tile(game: PcGame): Tile? = tiles[game.id]

    /** The tiles now on screen, from every scrolled frame, so cheap unless a new row comes in. */
    fun look(visible: IntRange) {
        if (visible == view) return
        view = visible
        if (tiles.size > KEPT) {
            val near = HashSet<String>()
            for (i in visible.first - AHEAD..visible.last + AHEAD) games.getOrNull(i)?.let { near += it.id }
            tiles.keys.retainAll(near)
        }
        changes.update { it + 1 }
    }

    /** Gets tiles ready for as long as it runs: those on screen first, then outwards from there. */
    suspend fun load(size: IntSize, layOut: (String) -> TextLayoutResult): Unit = coroutineScope {
        if (size != tileSize) tiles.clear()
        tileSize = size
        repeat(LOADERS) {
            launch {
                while (true) {
                    val seen = changes.value
                    val game = next()
                    if (game == null) changes.first { it != seen } else load(game, size, layOut)
                }
            }
        }
    }

    private fun next(): PcGame? {
        fun missing(i: Int) = games.getOrNull(i)?.takeIf { (it.id !in tiles || it.id in retry) && it.id !in loading }
        view.firstNotNullOfOrNull(::missing)?.let { return it }
        for (d in 1..AHEAD) (missing(view.last + d) ?: missing(view.first - d))?.let { return it }
        return null
    }

    private suspend fun load(game: PcGame, size: IntSize, layOut: (String) -> TextLayoutResult) {
        loading += game.id
        retry -= game.id
        try {
            val brush = if (!game.cover) null else try {
                cover(game.id, size)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed += game.id
                null
            }
            tiles[game.id] = brush?.let(Tile::Cover) ?: Tile.Name(withContext(Dispatchers.Default) { layOut(game.name) })
            if (view.any { games.getOrNull(it)?.id == game.id }) arrived++
        } finally {
            loading -= game.id
        }
    }

    /** From disk when it is there, else from the PC. Null when the PC has none. In one go, to leave the main thread to the scrolling. */
    private suspend fun cover(id: String, size: IntSize): ShaderBrush? = withContext(Dispatchers.IO) {
        val file = File(folder, fileName(id))
        val saved = file.takeIf { it.isFile }?.let { runCatching { it.readBytes() }.getOrNull() }
        val recent = saved != null && System.currentTimeMillis() - file.lastModified() in 0..COVER_AGE_MS
        if (recent) decode(saved, size)?.let { return@withContext it }
        val fresh = try {
            fetchCover(id)
        } catch (e: IOException) {
            return@withContext saved?.let { decode(it, size) } ?: throw e
        }
        val brush = fresh?.let { decode(it, size) }
        val _ = runCatching { // a full disk only means asking the PC again next time
            if (brush == null) file.delete() else {
                folder.mkdirs()
                val part = File(folder, "${file.name}.part")
                part.writeBytes(fresh)
                part.renameTo(file)
            }
        }
        brush
    }

    private fun decode(bytes: ByteArray, size: IntSize): ShaderBrush? {
        // Half the memory of ARGB, and a photo-like cover doesn't show it.
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.scale(size.width, size.height) ?: return null
        bitmap.prepareToDraw() // uploaded to the GPU here rather than in the middle of a scroll
        return ShaderBrush(ImageShader(bitmap.asImageBitmap()))
    }

    private suspend fun forgetOldCovers(games: List<PcGame>) = withContext(Dispatchers.IO) {
        if (games.isEmpty()) return@withContext
        val wanted = games.mapTo(HashSet()) { fileName(it.id) }
        folder.listFiles()?.forEach { if (it.name.removeSuffix(".part") !in wanted) it.delete() }
    }

    suspend fun launch(game: PcGame) {
        if (starting) return
        starting = true
        message = "Starting ${game.name}…"
        try {
            start(game.id)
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

    internal companion object {
        const val LOOKING = "Looking for games on your PC…"

        /** The PC chooses the ids, so none is used as a path. */
        fun fileName(id: String) = MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
