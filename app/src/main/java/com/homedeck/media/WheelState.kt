package com.homedeck.media

import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin

@Serializable
internal data class WheelSeat(val id: String, val name: String = "", val here: Boolean = false, val online: Boolean = false)

@Serializable
internal data class WheelSlice(val id: String, val name: String)

@Serializable
internal data class WheelRound(
    /** Changes each time the round moves on. */
    val n: String,
    val ageMs: Long = 0,
    val players: List<String> = emptyList(),
    val spinner: String = "",
    val canSpin: Boolean = false,
    /** The slice it lands on, decided the moment someone spins, and how far across it. */
    val pick: Int? = null,
    val land: Float = .5f,
    val votes: Map<String, Boolean> = emptyMap(),
    val voteMs: Long = 45_000,
    val outcome: Boolean? = null,
    val decidedMs: Long = 0,
    /** "installed" on this Show's PC, "store" when only its Steam page can be opened, or "". */
    val launch: String = "",
)

/** The game wheel as the companion last described it. [round] is null between games. */
@Serializable
internal data class WheelView(
    val me: String,
    val group: Boolean = false,
    val people: List<WheelSeat> = emptyList(),
    val slices: List<WheelSlice> = emptyList(),
    val round: WheelRound? = null,
) {
    val myName get() = people.firstOrNull { it.id == me }?.name.orEmpty()
}

/** What is on the screen. All but the lobby follow from how long ago the round moved on, so every Show agrees. */
internal enum class Scene { LOBBY, DRAW, READY, SPIN, REVEAL, VOTE, PASSED, FAILED }

internal const val DRAW_MS = 2_600L
internal const val SPIN_MS = 7_000L
/** The wheel rests on the winner for this long before it is announced. */
internal const val REVEAL_MS = SPIN_MS + 650
internal const val VOTE_MS = REVEAL_MS + 2_900

internal fun scene(round: WheelRound?, age: Long): Scene = when {
    round == null -> Scene.LOBBY
    round.pick == null -> if (age < DRAW_MS) Scene.DRAW else Scene.READY
    age < REVEAL_MS -> Scene.SPIN
    age < VOTE_MS -> Scene.REVEAL
    round.outcome == null -> Scene.VOTE
    round.outcome -> Scene.PASSED
    else -> Scene.FAILED
}

private const val TURNS = 6

/** How far the spin has got, 0 to 1: a pull back, then a hard start that takes its time to stop. */
private fun spun(t: Float): Float {
    val x = ((t - .05f) / .95f).coerceIn(0f, 1f)
    return 1f - (1f - x).pow(3.4f)
}

/**
 * The wheel's angle [ms] after someone spun it, in degrees clockwise. The pointer is at 3 o'clock, where slice 0 starts
 * with the wheel at 0. It ends exactly on [pick], so what the pointer shows is what the companion chose.
 */
internal fun spinAngle(ms: Long, from: Float, pick: Int, land: Float, count: Int): Float {
    val end = -(pick + land) * 360f / count
    val turn = ((end - from) % 360f + 360f) % 360f + TURNS * 360f
    val t = (ms.toFloat() / SPIN_MS).coerceIn(0f, 1f)
    val pull = if (t < .05f) -7f * sin(t / .05f * PI.toFloat()) else 0f
    return from + pull + turn * spun(t)
}

/** Which slice the pointer is on. */
internal fun sliceAt(angle: Float, count: Int): Int = (across(angle, count)).toInt().coerceIn(0, count - 1)

/** The same with how far across it the pointer is: 2.5 is the middle of slice 2. */
internal fun across(angle: Float, count: Int): Float = ((-angle % 360f + 360f) % 360f) / 360f * count

/**
 * How many degrees past the middle a peg is when the pointer slips off it. The wheel is drawn this far ahead, so the
 * pointer flicks onto a slice at the moment that slice counts as the one it is on. Less when the pegs are close together.
 */
internal fun pegLead(count: Int): Float = (180f / count).coerceAtMost(6f)

/**
 * The pointer as a springy thing with weight. A peg pushes it along until it slips off; then it snaps back, past the
 * middle, and shivers to a stop. The wheel has the say while a peg touches it, and the spring the rest of the time.
 */
internal class Flapper {
    private var angle = 0f
    private var speed = 0f
    private var last = 0L
    private var was = 0f

    /** Degrees it is bent at [now], with the pointer [across] this far over the slices, as in [across]. */
    fun bend(now: Long, across: Float, count: Int): Float {
        if (last == 0L) was = across
        val dt = (now - last).coerceIn(0, 50) / 1_000f
        last = now
        if (dt == 0f) return angle
        repeat(4) {
            speed += (-STIFF * angle - DRAG * speed) * dt / 4
            angle += speed * dt / 4
        }
        // The peg on its way carries the tip down with it, and lets go as [across] passes a whole number.
        val toGo = across - floor(across)
        val lead = pegLead(count)
        val carried = bent(lead - toGo * 360f / count)
        val passed = floor(across) != floor(was)
        was = across
        val push = when {
            // Went by between two frames: it was carried most of the way.
            passed -> bent(lead) * (.65f + .35f * toGo)
            else -> carried
        }
        if (push > 0f && push > angle) {
            angle = push
            speed = 0f
        }
        return angle
    }

    private companion object {
        /** In screen units, 480 to its height: the pegs' radius, pivot to peg, and how early the two meet. */
        const val PEG = 290f
        const val ARM = 55f
        const val TOUCH = 6f

        /** How far a peg this many degrees past the middle bends it; nothing, or less, before they meet. */
        fun bent(past: Float) = atan((past * PI.toFloat() / 180 * PEG + TOUCH) / ARM) * 180 / PI.toFloat()
        /** About eight swings a second, dying out over four or five of them. */
        const val STIFF = 2_500f
        const val DRAG = 15f
    }
}

/** Which of [count] names is lit [ms] into drawing the spinner: quick at first, then settling on [chosen]. */
internal fun drawnName(ms: Long, chosen: Int, count: Int): Int {
    val t = (ms / (DRAW_MS - 600f)).coerceIn(0f, 1f)
    val steps = (18 / count + 1) * count
    return ((chosen - steps + (steps * (1f - (1f - t).pow(2.6f)) + .001f).toInt()) % count + count) % count
}

/** Follows the companion's wheel, and does what is tapped here. */
internal class WheelState(
    private val client: PcClient,
    private val now: () -> Long = SystemClock::elapsedRealtime,
    /** Does an action, or null to only look, and returns the wheel as it is then. */
    private val ask: suspend (String?) -> WheelView = { if (it == null) client.wheel() else client.wheel(it) },
) {
    var view by mutableStateOf<WheelView?>(null)
        private set
    /** Why there is nothing to show, or why a tap did nothing. */
    var message by mutableStateOf("Connecting to your PC…")
        private set
    /** A picture of the game it landed on. */
    var cover by mutableStateOf<ImageBitmap?>(null)
        private set
    /** When the round last moved on, and when the vote was settled, by this Show's clock. */
    var since = 0L
        private set
    var decided = 0L
        private set
    /** Where the wheel stood at [restedAt]; it drifts from there, or spins from there. */
    private var rested = 0f
    private var restedAt = 0L

    /** The angle to draw the wheel at. */
    fun angle(at: Long): Float {
        val v = view ?: return 0f
        val pick = v.round?.pick
        return if (pick == null) rested + (at - restedAt) * .004f else spinAngle(at - since, rested, pick, v.round.land, v.slices.size)
    }

    /** Turned by a finger. */
    fun nudge(degrees: Float) {
        rested += degrees
    }

    fun take(new: WheelView) {
        val old = view
        val at = now()
        val round = new.round
        if (round?.n != old?.round?.n) {
            val moved = angle(at)
            // Joined in the middle of a spin: start from where everyone else roughly did.
            rested = if (old == null) 0f else moved % 360f
            restedAt = at
            since = at - (round?.ageMs ?: 0)
            // The reveal is over by the time the vote is out of time, so a round that only closed doesn't spin again.
            if (round?.pick != null && old?.round?.pick != null && old.round.players == round.players && old.slices == new.slices) {
                rested = 0f
                since = at - VOTE_MS
            }
            if (round?.pick == null) cover = null
        }
        if (round?.outcome != null && (old?.round?.outcome == null || old.round.n != round.n)) decided = at - round.decidedMs
        message = ""
        // An equal one would still redraw everything. Its age always differs, and only matters above.
        val same = old != null && old.copy(round = old.round?.copy(ageMs = 0, decidedMs = 0)) == new.copy(round = round?.copy(ageMs = 0, decidedMs = 0))
        if (!same) view = new
    }

    suspend fun refresh() {
        try {
            take(ask(null))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (view == null || isUnreachable(e)) {
                view = null
                message = if (isUnreachable(e)) "Reconnecting to your PC… Check that it's on and HomeDeck Companion is running."
                else "Update HomeDeck Companion on your PC to use the game wheel."
            }
        }
    }

    /** Does it on the PC. One that came too late (someone else was quicker) is left to the next refresh. */
    suspend fun act(action: String) = quietly { take(ask(action)) }

    suspend fun rename(name: String) = quietly { take(client.wheelName(name)) }

    suspend fun leave() = quietly { client.wheelLeave() }

    private suspend fun quietly(ask: suspend () -> Unit) {
        try {
            ask()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    suspend fun launch() {
        message = try {
            client.wheelLaunch()
            if (view?.round?.launch == "installed") "Starting it on your PC…" else "Opened its Steam page on your PC."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is PcRefused) e.message.orEmpty() else "The PC can't be reached."
        }
    }

    /** Fetched while the wheel still turns. The PC may have to download it first, so it gets a few tries. */
    suspend fun loadCover() {
        cover = null
        repeat(3) {
            try {
                val bytes = client.wheelCover() ?: return
                cover = withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.apply { prepareToDraw() }?.asImageBitmap() }
                return
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                delay(1_000)
            }
        }
    }
}
