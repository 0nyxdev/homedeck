package com.homedeck.doodle

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.homedeck.media.Doodle
import com.homedeck.media.DoodleView
import com.homedeck.media.PcClient
import com.homedeck.media.isUnreachable
import com.homedeck.settings.DoodleColour
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal enum class DoodleEvent { DOODLE, ENTER, LEAVE }

/** One thing in the log: a doodle on its piece of paper, or a line about who came and went. */
internal class LogItem(val key: String, val name: String, val colour: DoodleColour = DoodleColour.BLUE, val paper: Bitmap? = null, val rows: Int = 1, val note: String = "")

private const val LOG = 80

/** Follows the companion's doodles, and sends the ones drawn here. */
internal class DoodleState(
    private val client: PcClient,
    private val font: Paint,
    private val ask: suspend (Long, Boolean) -> DoodleView = client::doodles,
) {
    /** Oldest first. */
    val log = mutableStateListOf<LogItem>()
    var me by mutableStateOf<String?>(null)
        private set
    var alone by mutableStateOf(false)
        private set
    /** Why there is nothing to show. */
    var message by mutableStateOf("Connecting to your PC…")
        private set
    private var rev = -1L
    /** Who has the page open, by id. Null while it isn't open here. */
    private var here: Map<String, String>? = null
    private var notes = 0
    private val one = Mutex()

    /** [room]: the page is open. Returns what happened since the last time, in others' homes and this one. */
    suspend fun refresh(room: Boolean): Set<DoodleEvent> = one.withLock {
        val view = try {
            ask(rev.coerceAtLeast(0), room)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            me = null
            message = if (isUnreachable(e)) "Reconnecting to your PC… Check that it's on and HomeDeck Companion is running."
            else "Update HomeDeck Companion on your PC to send doodles."
            return emptySet()
        }
        val new = withContext(Dispatchers.Default) { view.doodles.mapNotNull(::item) }
        // Another group's: this one starts over.
        if (view.rev < rev) log.clear()
        val events = mutableSetOf<DoodleEvent>()
        // What was there before this Show looked is not news.
        if (rev >= 0 && view.rev >= rev && view.doodles.any { it.from != view.me }) events += DoodleEvent.DOODLE
        val known = log.mapTo(HashSet()) { it.key }
        log += new.filter { it.key !in known }
        rev = view.rev
        me = view.people.firstOrNull { it.id == view.me }?.name.orEmpty()
        alone = view.people.size < 2
        if (room) events += people(view)
        if (log.size > LOG) log.removeRange(0, log.size - LOG)
        events
    }

    private fun people(view: DoodleView): Set<DoodleEvent> {
        val now = view.people.filter { it.here && it.name.isNotEmpty() }.associate { it.id to it.name }
        val before = here
        here = now
        val came = now.filterKeys { before == null || it !in before }
        val left = before.orEmpty().filterKeys { it !in now }
        // Those who were here first, and then this one.
        came.entries.sortedBy { it.key == view.me }.forEach { (id, name) -> note(if (before == null && id != view.me) "Here already: " else "Now entering: ", name) }
        left.values.forEach { note("Now leaving: ", it) }
        return setOfNotNull(DoodleEvent.ENTER.takeIf { came.isNotEmpty() }, DoodleEvent.LEAVE.takeIf { left.isNotEmpty() })
    }

    private fun note(text: String, name: String) {
        log += LogItem("note${notes++}", name, note = text)
    }

    private fun item(d: Doodle): LogItem? {
        val drawn = paperOf(d.png) ?: return null
        val name = font.tabName(d.name.ifEmpty { "Friend" })
        val ink = Ink(font)
        ink.copy(drawn)
        ink.tab = font.width(name) + 8
        if (d.text.isNotEmpty()) ink.write(d.text)
        return LogItem(d.id, name, DoodleColour.entries.getOrElse(d.colour) { DoodleColour.BLUE }, ink.bitmap, ink.rows().coerceAtLeast(1))
    }

    suspend fun leave() {
        here = null
        quietly { client.doodlesLeave() }
    }

    /** Whether it went. The drawing stays on the paper when it didn't. */
    suspend fun send(colour: DoodleColour, ink: Ink): Boolean {
        val png = ink.png()
        return quietly { client.sendDoodle(colour.ordinal, png) }
    }

    suspend fun rename(name: String) = quietly { client.wheelName(name) }

    private suspend fun quietly(ask: suspend () -> Unit): Boolean = try {
        ask()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }
}
