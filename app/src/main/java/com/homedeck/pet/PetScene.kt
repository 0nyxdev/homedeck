package com.homedeck.pet

import kotlin.math.abs
import kotlin.random.Random

internal enum class Doing { SIT, WALK, EAT, HAPPY, SLEEP, WASH, YAWN, LIE, SNIFF, CHASE }

/** What it gets up to by itself. */
private val IDLE = mapOf(Doing.WASH to 4_000L, Doing.YAWN to 1_600L, Doing.LIE to 9_000L, Doing.SNIFF to 2_400L, Doing.CHASE to 1_800L)
private const val EAT_MS = 3_200L
private const val HAPPY_MS = 2_000L
internal const val THROW_MS = 700L
internal const val FLOOR_Y = 80
private const val BED_SPOT = BED_X - 27f

/** Where the pet is in its room and what it is up to. Moves a step each [tick], and never by itself. */
internal class PetScene(private val random: Random = Random) {
    /** The left of its picture. */
    var x = 28f
        private set
    var left = false
        private set
    var doing = Doing.SIT
        private set
    var since = 0L
        private set
    var foodOut = false
        private set
    /** Where the ball comes down, and when it was thrown. */
    var ballX: Int? = null
        private set
    var thrown = 0L
        private set
    private var target = 0f
    private var then = Doing.SIT
    private var restMs = 2_000L

    private fun start(what: Doing, now: Long) {
        doing = what
        since = now
        restMs = IDLE[what] ?: random.nextLong(2_500, 6_000)
    }

    private fun go(to: Float, what: Doing, now: Long) {
        target = to
        then = what
        start(Doing.WALK, now)
    }

    fun feed(breed: Breed, now: Long) {
        ballX = null
        foodOut = true
        go(bowl(breed), Doing.EAT, now)
    }

    /** Nothing that was asked for, so it can stop for something that is. */
    private val idle get() = doing == Doing.SIT || doing in IDLE || doing == Doing.WALK && (then == Doing.SIT || then == Doing.SNIFF)

    private fun idea(breed: Breed, now: Long) {
        when (random.nextInt(10)) {
            in 0..3 -> go(random.nextInt(0, 44).toFloat(), Doing.SIT, now)
            4, 5 -> start(Doing.WASH, now)
            6 -> start(Doing.YAWN, now)
            7 -> start(Doing.LIE, now)
            8 -> go(bowl(breed), Doing.SNIFF, now)
            else -> if (breed.cat) start(Doing.WASH, now) else start(Doing.CHASE, now)
        }
    }

    private fun bowl(breed: Breed) = BOWL_X - 5f - breed.eatX

    fun pet(now: Long) {
        if (idle || doing == Doing.HAPPY || doing == Doing.SLEEP) start(Doing.HAPPY, now)
    }

    /** The top of its picture: lower on the floor than in bed. */
    fun top(bed: Bed) = (if (doing == Doing.SLEEP) BED_Y + 3 - bed.lift else FLOOR_Y) - PET_H

    /** Whether a finger at pixel [px], [py] of the room is on the pet: its picture has some air around it. */
    fun touched(px: Float, py: Float, bed: Bed) = px - x in 6f..PET_W - 6f && py - top(bed) in 6f..PET_H + 2f

    fun play(now: Long) {
        foodOut = false
        // Always far enough to have to run.
        val to = if (x > 24) random.nextInt(0, 8) else random.nextInt(38, 44)
        ballX = to + PET_W / 2
        thrown = now
        go(to.toFloat(), Doing.HAPPY, now)
    }

    fun tick(now: Long, asleep: Boolean, breed: Breed) {
        val bedtime = doing == Doing.SLEEP || doing == Doing.WALK && then == Doing.SLEEP
        when {
            asleep && idle -> go(BED_SPOT, Doing.SLEEP, now)
            !asleep && bedtime -> start(Doing.SIT, now)
        }
        when (doing) {
            Doing.WALK -> {
                val step = if (ballX != null) 3f else if (then == Doing.EAT) 2f else 1f
                if (abs(target - x) <= step) { x = target; left = false; start(then, now) }
                else { left = target < x; x += if (left) -step else step }
            }
            Doing.EAT -> if (now - since > EAT_MS) { foodOut = false; start(Doing.HAPPY, now) }
            Doing.HAPPY -> if (now - since > HAPPY_MS) { ballX = null; start(Doing.SIT, now) }
            Doing.SIT -> if (now - since > restMs) idea(breed, now)
            Doing.CHASE -> { left = (now - since) / 200 % 2 == 1L; if (now - since > restMs) { left = false; start(Doing.SIT, now) } }
            in IDLE -> if (now - since > restMs) start(Doing.SIT, now)
            else -> {}
        }
    }
}
