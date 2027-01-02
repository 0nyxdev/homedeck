package com.homedeck.nerdochat

import com.homedeck.wheel.SOUND_RATE
import com.homedeck.wheel.replay
import com.homedeck.wheel.soundTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** Little beeps and scratches in the manner of a handheld of its time, made here rather than copied from one. */
internal class NerdoChatSounds {
    enum class Sound { PEN, RUBBER, KEY, TOOL, SEND, ARRIVED, ENTER, LEAVE, CLEAR, COPY, NO }

    private val tracks = Sound.entries.associateWith { lazy { soundTrack(made(it)) } }

    fun play(sound: Sound) = tracks.getValue(sound).replay()

    fun release() = tracks.values.forEach { if (it.isInitialized()) it.value?.release() }

    private fun made(sound: Sound): ShortArray = when (sound) {
        Sound.PEN -> scratch(26, .5, .07)
        Sound.RUBBER -> scratch(40, .12, .16)
        Sound.KEY -> beeps(14, 1_760.0)
        Sound.TOOL -> beeps(28, 1_319.0, 1_760.0)
        Sound.SEND -> beeps(34, 784.0, 1_047.0, 1_319.0, 1_568.0, 2_093.0)
        Sound.ARRIVED -> beeps(75, 1_568.0, 1_047.0, 1_568.0)
        Sound.ENTER -> beeps(85, 659.0, 784.0, 1_047.0)
        Sound.LEAVE -> beeps(85, 1_047.0, 784.0, 659.0)
        Sound.CLEAR -> beeps(22, 1_568.0, 1_319.0, 1_175.0, 988.0, 784.0, 659.0)
        Sound.COPY -> beeps(40, 988.0, 1_319.0)
        Sound.NO -> beeps(70, 220.0, 196.0)
    }

    /** One note after another, each [ms] long: a soft pulse wave in few steps, as a small sound chip makes it. */
    private fun beeps(ms: Int, vararg notes: Double): ShortArray {
        val each = SOUND_RATE * ms / 1_000
        val tail = SOUND_RATE / 25
        return ShortArray(each * notes.size + tail) { i ->
            val n = (i / each).coerceAtMost(notes.size - 1)
            val t = i / SOUND_RATE.toDouble()
            val angle = 2 * PI * notes[n] * t
            val wave = sin(angle) + .3 * sin(3 * angle) + .12 * sin(5 * angle)
            val own = (i - n * each) / SOUND_RATE.toDouble()
            val fade = ((each * notes.size + tail - i) / tail.toDouble()).coerceAtMost(1.0) * (own * 900).coerceAtMost(1.0)
            sample((wave * 16).roundToInt() / 16.0 * fade * exp(-own * 6) * .12)
        }
    }

    /** Paper under a nib. [edge] from 0 to 1 is how sharp. */
    private fun scratch(ms: Int, edge: Double, loud: Double): ShortArray {
        val random = Random(7)
        val size = SOUND_RATE * ms / 1_000
        var low = 0.0
        return ShortArray(size) { i ->
            low += (random.nextDouble(-1.0, 1.0) - low) * edge
            sample(low * sin(PI * i / size) * loud)
        }
    }

    private fun sample(v: Double) = (v.coerceIn(-1.0, 1.0) * Short.MAX_VALUE).toInt().toShort()
}
