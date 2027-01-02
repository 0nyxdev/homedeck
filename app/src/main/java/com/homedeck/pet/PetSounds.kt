package com.homedeck.pet

import android.media.AudioTrack
import com.homedeck.wheel.SOUND_RATE
import com.homedeck.wheel.soundTrack
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/** Every noise, made here rather than shipped as files, like the wheel's. */
internal enum class Noise(val make: () -> ShortArray) {
    MEOW({ voice(560, listOf(520, 780, 740, 480), listOf(500, 1900, 1300, 600)) }),
    MEW({ voice(240, listOf(760, 980, 820), listOf(700, 2200, 1200)) }),
    MROW({ voice(420, listOf(430, 470, 800), listOf(500, 900, 1900), rough = .5) }),
    TRILL({ voice(330, listOf(480, 620, 900), listOf(900, 1300, 1900), flutter = 26) }),
    CHATTER({ (voice(60, listOf(900, 820), listOf(1900, 1500)) + quiet(45)).times(5) }),
    PURR({ rumble(26.0, 620) + rumble(22.0, 620) }),
    BIG_PURR({ rumble(23.0, 780) + rumble(19.0, 820) }),
    CAT_YAWN({ voice(760, listOf(560, 860, 700, 380), listOf(700, 2100, 1600, 600), breath = .25) }),

    YIP({ (voice(95, listOf(700, 1080, 820), listOf(1100, 1900, 1200)) + quiet(70)).times(2) }),
    RUFF({ voice(150, listOf(300, 520, 260), listOf(800, 1500, 700), rough = .5, breath = .2) }),
    WOOF({ voice(130, listOf(260, 430, 230), listOf(700, 1300, 600), rough = .5, breath = .2).let { it + quiet(110) + it } }),
    WHINE({ voice(520, listOf(700, 980, 760), listOf(1000, 1300, 900)) }),
    BOOF({ voice(210, listOf(190, 260, 150), listOf(450, 800, 400), breath = .25) }),
    GRUMBLE({ voice(520, listOf(210, 290, 250, 180), listOf(450, 800, 700, 400), rough = .6) }),
    AWOO({ voice(1_250, listOf(330, 520, 560, 540, 400), listOf(500, 900, 750, 700, 450)) }),
    PANT({ (puff(110, .35) + quiet(50) + puff(100, .22) + quiet(60)).times(4) }),
    DOG_YAWN({ voice(820, listOf(420, 900, 820, 300), listOf(600, 1700, 1300, 500), breath = .3) }),

    LICK({ (puff(70, .3) + quiet(330)).times(4) }),
    SNIFF({ (puff(65, .75) + quiet(85)).times(5) }),
    SNORE({ (puff(700, .07) + quiet(250) + puff(600, .18) + quiet(700)).times(2) }),
    MUNCH({ crunch() }),
    BOING({ voice(300, listOf(300, 720, 420, 560), listOf(400, 800, 500, 600)) }),
}

private val CAT_HELLO = listOf(Noise.MEOW, Noise.MEW, Noise.MROW, Noise.TRILL)
private val DOG_HELLO = listOf(Noise.YIP, Noise.RUFF, Noise.WOOF, Noise.BOOF)

/** Huskies and beagles sing. */
internal fun hello(breed: Breed) = when {
    breed.cat -> CAT_HELLO
    breed == Breed.HUSKY || breed == Breed.BEAGLE -> DOG_HELLO + Noise.AWOO
    else -> DOG_HELLO
}
internal fun stroked(breed: Breed) =
    if (breed.cat) listOf(Noise.PURR, Noise.BIG_PURR, Noise.TRILL, Noise.MEW) else listOf(Noise.PANT, Noise.YIP, Noise.GRUMBLE, Noise.WHINE)
/** Goes on while it is rubbed. */
internal fun rubbed(breed: Breed) = if (breed.cat) listOf(Noise.PURR, Noise.BIG_PURR) else listOf(Noise.PANT, Noise.GRUMBLE)
internal fun chasing(breed: Breed) = if (breed.cat) listOf(Noise.CHATTER, Noise.TRILL) else listOf(Noise.YIP, Noise.WOOF, Noise.RUFF)
internal fun begging(breed: Breed) = if (breed.cat) listOf(Noise.MEOW, Noise.MROW) else listOf(Noise.WHINE, Noise.BOOF)

/** What is heard when it starts [doing] something by itself. */
internal fun noises(doing: Doing, breed: Breed): List<Noise> = when (doing) {
    Doing.EAT -> listOf(Noise.MUNCH)
    Doing.WASH -> if (breed.cat) listOf(Noise.LICK) else emptyList()
    Doing.YAWN -> listOf(if (breed.cat) Noise.CAT_YAWN else Noise.DOG_YAWN)
    Doing.SNIFF -> listOf(Noise.SNIFF)
    Doing.CHASE -> listOf(Noise.YIP, Noise.RUFF)
    Doing.SLEEP -> listOf(Noise.SNORE)
    else -> emptyList()
}

/** Big dogs are low and small ones high: how fast their noises are played. */
internal val Breed.pitch get() = when (this) {
    Breed.LABRADOR, Breed.HUSKY -> .8f
    Breed.GOLDEN -> .84f
    Breed.DALMATIAN, Breed.SIAMESE -> .9f
    Breed.BEAGLE, Breed.PERSIAN, Breed.GREY -> .95f
    Breed.PUG, Breed.GINGER -> 1f
    Breed.CORGI, Breed.SHIBA, Breed.TUXEDO -> 1.07f
    Breed.SAUSAGE, Breed.CALICO -> 1.15f
    Breed.POODLE -> 1.22f
}

/** One noise of the animal's and one of a thing at a time: sound memory is short, and the samples are kept instead. */
internal class PetSounds(private val random: Random = Random) {
    private val made = HashMap<Noise, ShortArray>()
    private var voice: AudioTrack? = null
    private var thing: AudioTrack? = null
    private var last: Noise? = null
    private var gone = false

    /** One of [choices], not the same twice running, and never quite the same again. */
    @Synchronized
    fun say(choices: List<Noise>, breed: Breed) {
        val noise = (choices - setOfNotNull(last)).ifEmpty { choices }.randomOrNull(random) ?: return
        last = noise
        voice?.release()
        voice = play(noise, breed.pitch * (.95f + random.nextFloat() * .1f))
    }

    @Synchronized
    fun boing() {
        thing?.release()
        thing = play(Noise.BOING, 1f)
    }

    /** A noise that can't be played is only missed. */
    private fun play(noise: Noise, rate: Float): AudioTrack? = if (gone) null else soundTrack(made.getOrPut(noise, noise.make))?.also {
        runCatching { it.playbackRate = (SOUND_RATE * rate).toInt(); it.play() }
    }

    @Synchronized
    fun release() {
        gone = true
        voice?.release()
        thing?.release()
    }
}


private fun quiet(ms: Int) = ShortArray(SOUND_RATE * ms / 1_000)
private operator fun ShortArray.times(n: Int) = ShortArray(size * n) { this[it % size] }

/** Where a line through evenly spaced [points] is at [t], 0 to 1. */
private fun along(points: List<Int>, t: Double): Double {
    val p = t * (points.size - 1)
    val i = p.toInt().coerceAtMost(points.size - 2)
    return points[i] + (points[i + 1] - points[i]) * (p - i)
}

/** As loud as the others, and in and out without a click. */
private fun DoubleArray.finished(loud: Double = .22): ShortArray {
    val peak = maxOf(maxOf { abs(it) }, 1e-9)
    val edge = minOf(size / 2, SOUND_RATE / 125)
    return ShortArray(size) { (this[it] / peak * loud * minOf(1.0, it / edge.toDouble(), (size - 1 - it) / edge.toDouble()) * Short.MAX_VALUE).toInt().toShort() }
}

/**
 * A throat and a mouth: a note that follows [pitch], in hertz, whose overtones are strongest near [mouth]. The mouth
 * opening and closing is what makes "me-ow" of it. [flutter] rolls it that many times a second.
 */
private fun voice(ms: Int, pitch: List<Int>, mouth: List<Int>, breath: Double = .04, rough: Double = 0.0, flutter: Int = 0): ShortArray {
    val n = SOUND_RATE * ms / 1_000
    val noise = Random(ms)
    val parts = DoubleArray(16)
    var phase = 0.0
    var air = 0.0
    return DoubleArray(n) {
        val t = it / n.toDouble()
        val s = it / SOUND_RATE.toDouble()
        val hz = along(pitch, t) * (1 + .012 * sin(2 * PI * 7 * s))
        if (it % 64 == 0) { // the mouth is slow
            val open = along(mouth, t)
            for (h in parts.indices) {
                val f = hz * (h + 1)
                val near = (f - open) / 450
                val upper = (f - 2.4 * open) / 700
                parts[h] = if (f > 8_000) 0.0 else .3 / (h + 1) + exp(-near * near) + .3 * exp(-upper * upper)
            }
        }
        phase += 2 * PI * hz / SOUND_RATE
        air += .3 * (noise.nextDouble() * 2 - 1 - air)
        var sum = breath * 4 * air
        for (h in parts.indices) if (parts[h] > .01) sum += parts[h] * sin(phase * (h + 1))
        val roll = if (flutter > 0) .55 + .45 * sin(2 * PI * flutter * s) else 1 - rough * (.5 + .5 * sin(2 * PI * 58 * s))
        sum * roll * minOf(1.0, t / .15, (1 - t) / .4)
    }.finished()
}

/** Breath through the nose or over the tongue, sharper as [hiss] goes to 1. */
private fun puff(ms: Int, hiss: Double): ShortArray {
    val noise = Random(ms)
    val n = SOUND_RATE * ms / 1_000
    var low = 0.0
    var lower = 0.0
    return DoubleArray(n) {
        low += hiss * (noise.nextDouble() * 2 - 1 - low)
        lower += .03 * (low - lower)
        (low - lower) * sin(PI * it / n)
    }.finished(.13)
}

/** One breath of a purr, [beats] to the second. High enough for a small speaker. */
private fun rumble(beats: Double, ms: Int): ShortArray {
    val noise = Random(ms)
    val n = SOUND_RATE * ms / 1_000
    var air = 0.0
    return DoubleArray(n) {
        val s = it / SOUND_RATE.toDouble()
        val beat = s * beats % 1
        air += .12 * (noise.nextDouble() * 2 - 1 - air)
        (2.2 * air + .5 * sin(2 * PI * 190 * s) + .35 * sin(2 * PI * 380 * s)) * exp(-beat * 4) * minOf(1.0, beat * 12) * sin(PI * it / n)
    }.finished(.34) // mostly silence between beats
}

private fun crunch(): ShortArray {
    val noise = Random(1)
    return DoubleArray(SOUND_RATE * 28 / 10) {
        val t = it / SOUND_RATE.toDouble()
        // Two crackles to a bite, and no two bites the same.
        val bite = t % .36
        (noise.nextDouble() * 2 - 1) * (exp(-bite * 45) + .5 * exp(-((bite - .09).takeIf { b -> b >= 0 } ?: 9.0) * 70)) * (.7 + .3 * sin(t * 9))
    }.finished()
}
