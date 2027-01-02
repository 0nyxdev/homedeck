package com.homedeck.ui.clock

import com.homedeck.settings.ClockSeason
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/** Something in the air, or a leaf or petal at rest. Places are in pixels, turns in degrees. */
internal class Flake(var x: Float, var y: Float, val size: Float, val look: Int, val luck: Float, var turn: Float, val loose: Boolean = false, var vx: Float = 0f, var vy: Float = 150f) {
    /** How far it has turned over, in degrees. */
    var roll = turn * 3
}

/**
 * What falls in a [season] and where it comes to rest: on the ground, and on top of the time. Pure sums, so it can be
 * tested; [SeasonLayer] draws it. The ground keeps within [deepest] of each place, to leave what is written there readable.
 */
internal class SeasonDrift(
    val season: ClockSeason, val width: Float, val height: Float, private val dp: Float,
    private val chance: Random = Random.Default, private val deepest: (Float) -> Float,
    /** A leaf or petal that has landed on the ground for good. */
    private val onSettled: (Flake) -> Unit = {},
    /** The ground from one place to another has been swept bare. */
    private val onSwept: (Float, Float) -> Unit = { _, _ -> },
) {
    val cells = (width / CELL).toInt() + 1
    val ground = FloatArray(cells)
    /** Snow on top of the time, over [ledge]. */
    val cap = FloatArray(cells)
    /** The top of the time in each column, or [NONE]. */
    var ledge = FloatArray(cells) { NONE }
        private set
    val air = ArrayList<Flake>()
    /** Leaves and petals lying on the time. */
    val resting = ArrayList<Flake>()
    /** Where drops just hit: x, y and the seconds since. */
    val splashes = ArrayList<FloatArray>()
    /** Where the time was when [ledge] was taken. */
    var timeAt: androidx.compose.ui.geometry.Offset? = null
    var seconds = 0f
        private set

    /** How far the page is swiped away: above 0 to the left, below 0 to the right. */
    private var swipe = 0f

    private val many = when (season) { ClockSeason.SPRING -> 15; ClockSeason.SUMMER -> 42; ClockSeason.AUTUMN -> 11; else -> 60 }

    init { repeat(many) { air += fresh(chance.nextFloat() * height * .9f) } }

    private fun fresh(y: Float) = Flake(
        chance.nextFloat() * width, y,
        dp * when (season) { ClockSeason.SPRING -> 22 + 11 * chance.nextFloat(); ClockSeason.AUTUMN -> 42 + 20 * chance.nextFloat(); ClockSeason.SUMMER -> 1f; else -> 1.8f + 3.2f * chance.nextFloat() },
        chance.nextInt(5), chance.nextFloat(), chance.nextFloat() * 360,
    )

    private fun cell(x: Float) = (x / CELL).toInt().coerceIn(0, cells - 1)

    fun step(dt: Float) {
        seconds += dt
        // Water finds its level again after a swipe that was let go.
        if (season == ClockSeason.SUMMER && swipe == 0f && ground[0] != ground[cells - 1]) ground.fill(ground.average().toFloat())
        splashes.removeAll { it[2] += dt; it[2] > .35f }
        var i = 0
        while (i < air.size) {
            val f = air[i]
            val before = f.y
            val swing = sin(seconds * (.7f + f.luck) + f.luck * 2 * PI.toFloat())
            when {
                f.loose -> {
                    f.vy += (if (f.vx == 0f) 0f else 620f) * dt
                    f.x += f.vx * dp * dt
                    f.y += f.vy * dp * dt
                    f.turn += f.vx * dt
                    f.roll += 400 * dt
                    if (f.x !in 0f..width) { air.removeAt(i); continue }
                }
                season == ClockSeason.SUMMER -> f.y += height * (1.3f + .5f * f.luck) * dt
                season == ClockSeason.SPRING || season == ClockSeason.AUTUMN -> {
                    f.y += height / (9 - 3 * f.luck) * dt * (1 - .35f * abs(swing))
                    f.x += swing * 34 * dp * dt
                    f.turn += (40 + 50 * f.luck) * swing * dt * 2
                    f.roll += (50 + 90 * f.luck) * dt
                }
                else -> { f.y += height / (11 - 5 * f.luck) * dt; f.x += swing * 9 * dp * dt; f.turn += (12 + 20 * f.luck) * dt }
            }
            if (!f.loose) f.x -= swipe * 900 * dp * dt
            if (f.x < 0) f.x += width else if (f.x >= width) f.x -= width
            val c = cell(f.x)
            if (f.loose && swipe != 0f && f.y >= height) { air.removeAt(i); continue }
            if (!(f.loose && (f.vy < 0 || swipe != 0f)) && land(f, c, before)) {
                if (f.loose) { air.removeAt(i); continue }
                air[i] = fresh(-20 * dp)
            }
            i++
        }
    }

    private fun land(f: Flake, c: Int, before: Float): Boolean {
        val top = ledge[c] - cap[c]
        if (!f.loose && ledge[c] != NONE && before < top && f.y >= top) when (season) {
            ClockSeason.SUMMER -> { splash(f.x, top); return true }
            ClockSeason.SPRING, ClockSeason.AUTUMN -> if (resting.size < RESTING && f.luck < .6f && resting.none { abs(it.x - f.x) < f.size * .7f }) {
                f.y = ledge[c] - f.size * .2f
                f.roll %= 45 // it lies down
                resting += f
                return true
            }
            else -> if (cap[c] < CAP * dp) { pile(cap, c, 5f) { j -> if (ledge[j] != NONE && abs(ledge[j] - ledge[c]) < 6 * dp) CAP * dp else 0f }; return true }
        }
        if (f.y < height - ground[c]) return false
        if (swipe != 0f) return true // nothing settles behind the edge
        when (season) {
            ClockSeason.SUMMER -> {
                splash(f.x, height - ground[c])
                // Water lies flat.
                val level = (ground[0] + .0021f * dp).coerceAtMost(deepest(0f))
                ground.fill(level)
            }
            ClockSeason.SPRING, ClockSeason.AUTUMN -> {
                // A big one sinks in, so the pile stays low.
                f.y = height - ground[c] + maxOf(-f.size * .15f, f.size / 2 - PROUD * dp)
                f.roll %= 45
                onSettled(f)
                pile(ground, c, if (f.loose) 0f else if (season == ClockSeason.SPRING) 9f else 24f) { deepest(it * CELL) }
            }
            else -> pile(ground, c, if (f.loose) 1.5f else 1.5f) { deepest(it * CELL) }
        }
        return true
    }

    private fun splash(x: Float, y: Float) { if (splashes.size < 24) splashes += floatArrayOf(x, y, 0f) }

    /** Adds [much] around [c], and lets what is too steep slide down. */
    private inline fun pile(depth: FloatArray, c: Int, much: Float, most: (Int) -> Float) {
        for (d in -2..2) {
            val j = c + d
            if (j in 0 until cells) depth[j] = maxOf(depth[j], minOf(depth[j] + much * dp * SPREAD[d + 2], most(j)))
        }
        for (j in (c - 6).coerceAtLeast(0) until (c + 6).coerceAtMost(cells - 1)) {
            val steep = depth[j] - depth[j + 1]
            val over = abs(steep) - STEEP * CELL
            if (over > 0) {
                val (from, to) = if (steep > 0) j to j + 1 else j + 1 to j
                val move = minOf(over / 2, (most(to) - depth[to]).coerceAtLeast(0f))
                depth[from] -= move
                depth[to] += move
            }
        }
    }

    /**
     * The page is swiped away by [part] of its width, and its edge sweeps everything along: into a ridge in front of it, and
     * up in the air. Once the page has gone, all of it has.
     */
    fun sweep(part: Float) {
        swipe = if (abs(part) < .01f) 0f else part
        if (swipe == 0f) return
        if (abs(part) >= .98f) {
            ground.fill(0f); cap.fill(0f); resting.clear(); splashes.clear()
            air.removeAll { it.loose }
            onSwept(0f, width)
            return
        }
        val left = part > 0
        val edge = if (left) width * (1 - 1.25f * part) else width * -1.25f * part
        val way = if (left) -1 else 1
        fun passed(x: Float) = if (left) x >= edge else x <= edge
        fun throwUp(x: Float, y: Float, size: Float) {
            if (air.size < many + FLYING) air += Flake(x, y, size, chance.nextInt(5), chance.nextFloat(), chance.nextFloat() * 360, true, way * (120f + 420 * chance.nextFloat()), -(90f + 330 * chance.nextFloat()))
        }
        var pushed = 0f
        for (c in 0 until cells) if (passed(c * CELL)) {
            if (ground[c] > 0) {
                pushed += ground[c]
                if (chance.nextFloat() < ground[c] / (22 * dp)) throwUp(c * CELL, height - ground[c], sizeInAir())
                ground[c] = 0f
            }
            if (cap[c] > 0) {
                if (chance.nextFloat() < .6f) throwUp(c * CELL, ledge[c] - cap[c], sizeInAir())
                cap[c] = 0f
            }
        }
        // Water only spills; the rest heaps up ahead of the edge.
        val first = (edge / CELL).toInt() + way
        if (pushed > 0) for (k in 0 until RIDGE) {
            val c = first + way * k
            if (c in 0 until cells) ground[c] = minOf(ground[c] + pushed * 2 * (RIDGE - k) / (RIDGE * RIDGE), deepest(c * CELL) * 1.5f + 14 * dp)
        }
        resting.removeAll { f -> passed(f.x).also { if (it) throwUp(f.x, f.y, f.size) } }
        if (left) onSwept(edge, width) else onSwept(0f, edge)
    }

    private fun sizeInAir() = dp * when (season) {
        ClockSeason.SPRING -> 22 + 11 * chance.nextFloat()
        ClockSeason.AUTUMN -> 42 + 20 * chance.nextFloat()
        else -> 2.5f + 4 * chance.nextFloat()
    }

    /**
     * The time looks different now, and has moved by ([dx], [dy]). What lay on a part that is still there stays; the rest
     * comes down.
     */
    fun newLedge(top: FloatArray, dx: Float, dy: Float) {
        val shift = Math.round(dx / CELL)
        val old = ledge
        val lay = cap.copyOf()
        cap.fill(0f)
        val kept = BooleanArray(cells)
        for (c in 0 until cells) {
            val was = c - shift
            if (was in 0 until cells && top[c] != NONE && old[was] != NONE && abs(old[was] + dy - top[c]) < 3 * dp) {
                cap[c] = lay[was]
                kept[was] = true
            }
        }
        for (c in 0 until cells) if (!kept[c] && lay[c] > 1.5f * dp && air.size < many + 90) {
            air += Flake(c * CELL, old[c] - lay[c] / 2, lay[c].coerceAtMost(4 * dp), 0, chance.nextFloat(), 0f, loose = true)
        }
        val off = resting.filter { f -> val now = cell(f.x + dx); top[now] == NONE || abs(top[now] - f.size * .2f - (f.y + dy)) > 4 * dp }
        resting -= off.toSet()
        for (f in resting) { f.x += dx; f.y += dy }
        for (f in off) air += Flake(f.x, f.y, f.size, f.look, f.luck, f.turn, loose = true)
        ledge = top
    }

    companion object {
        const val CELL = 4f
        const val NONE = Float.MAX_VALUE
        /** How thick snow gets on the time, in dp, and how many leaves it holds. */
        const val CAP = 9f
        const val RESTING = 12
        /** How far a leaf on the ground sticks out above it, in dp. */
        const val PROUD = 20f
        private const val FLYING = 170
        private const val RIDGE = 14
        private const val STEEP = .55f
        private val SPREAD = floatArrayOf(.1f, .25f, .3f, .25f, .1f)
    }
}
