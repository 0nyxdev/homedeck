package com.homedeck.pet

import android.media.AudioTrack
import com.homedeck.wheel.SOUND_RATE
import com.homedeck.wheel.replay
import com.homedeck.wheel.soundTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/** Made here rather than shipped as files, like the wheel's. */
internal class PetSounds {
    private val yip = lazy { soundTrack(cry(150, 2, 620.0, 980.0)) }
    private val meow = lazy { soundTrack(cry(420, 1, 560.0, 860.0)) }
    private val purr = lazy { soundTrack(rumble()) }
    private val munch = lazy { soundTrack(crunch()) }

    fun yip() = yip.replay()
    fun meow() = meow.replay()
    fun purr() = purr.replay()
    fun munch() = munch.replay()
    fun release() = listOf<Lazy<AudioTrack?>>(yip, meow, purr, munch).forEach { if (it.isInitialized()) it.value?.release() }
}

/** [times] little calls that rise from [low] to [high] hertz and fall again. */
internal fun cry(ms: Int, times: Int, low: Double, high: Double): ShortArray {
    val one = SOUND_RATE * ms / 1_000
    var phase = 0.0
    return ShortArray(one * times) {
        val t = (it % one) / one.toDouble()
        phase += 2 * PI * (low + (high - low) * sin(PI * t)) / SOUND_RATE
        ((sin(phase) + .3 * sin(2 * phase) + .15 * sin(3 * phase)) * sin(PI * t) * .16 * Short.MAX_VALUE).toInt().toShort()
    }
}

internal fun rumble() = ShortArray(SOUND_RATE * 9 / 10) {
    val t = it / SOUND_RATE.toDouble()
    ((sin(2 * PI * 110 * t) + .6 * sin(2 * PI * 220 * t)) * (.5 + .5 * sin(2 * PI * 24 * t)) * sin(PI * t / .9) * .16 * Short.MAX_VALUE).toInt().toShort()
}

/** Once it is at the bowl. */
internal fun crunch(): ShortArray {
    val noise = Random(1)
    return ShortArray(SOUND_RATE * 28 / 10) {
        val t = it / SOUND_RATE.toDouble() - 1.0
        if (t < 0) 0 else ((noise.nextDouble() * 2 - 1) * exp(-(t % .36) * 45) * .12 * Short.MAX_VALUE).toInt().toShort()
    }
}
