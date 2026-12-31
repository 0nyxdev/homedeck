package com.homedeck.wheel

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

private const val RATE = 44_100

/** The wheel's clicks and fanfares, made here rather than shipped as files. Media volume, so alarms are always louder. */
internal class WheelSounds {
    private val tick = lazy { track(tone(18, 1_900.0, .18, decay = 260.0)) }
    private val drawn = lazy { track(chord(listOf(523.25, 783.99), 90)) }
    private val win = lazy { track(chord(listOf(523.25, 659.25, 783.99, 1046.5, 1318.5), 95)) }
    private val passed = lazy { track(chord(listOf(783.99, 1046.5, 1318.5, 1567.98), 70)) }
    private val failed = lazy { track(chord(listOf(392.0, 311.13, 233.08), 170)) }

    fun tick() = play(tick)
    fun drawn() = play(drawn)
    fun win() = play(win)
    fun passed() = play(passed)
    fun failed() = play(failed)

    fun release() = listOf(tick, drawn, win, passed, failed).forEach { if (it.isInitialized()) it.value?.release() }

    /** A sound that can't be played is only missed; the wheel goes on. */
    private fun play(sound: Lazy<AudioTrack?>) {
        runCatching {
            sound.value?.run {
                if (playState != AudioTrack.PLAYSTATE_STOPPED) stop()
                reloadStaticData()
                play()
            }
        }
    }

    private fun track(samples: ShortArray): AudioTrack? = runCatching {
        AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * 2)
            .build().apply { write(samples, 0, samples.size) }
    }.getOrNull()

    private fun tone(ms: Int, hz: Double, loud: Double, decay: Double) = ShortArray(RATE * ms / 1_000) {
        val t = it / RATE.toDouble()
        (sin(2 * PI * hz * t) * exp(-t * decay) * loud * Short.MAX_VALUE).toInt().toShort()
    }

    /** Bell-like notes, one [gap] ms after another, all left ringing. */
    private fun chord(notes: List<Double>, gap: Int): ShortArray {
        val out = DoubleArray(RATE * (notes.size * gap + 700) / 1_000)
        notes.forEachIndexed { n, hz ->
            for (i in RATE * n * gap / 1_000 until out.size) {
                val t = i / RATE.toDouble() - n * gap / 1_000.0
                val attack = (t * 200).coerceAtMost(1.0)
                out[i] += (sin(2 * PI * hz * t) + .35 * sin(4 * PI * hz * t)) * exp(-t * 5) * attack * .08
            }
        }
        // Fades out at the end, so cutting it off doesn't click.
        return ShortArray(out.size) { i -> (out[i] * ((out.size - i) / 4_000.0).coerceAtMost(1.0) * Short.MAX_VALUE).toInt().coerceIn(-32_768, 32_767).toShort() }
    }
}
