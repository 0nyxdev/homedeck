package com.homedeck.media

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.homedeck.alarm.AlarmController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import java.io.IOException

private const val RATE = 48_000
private const val FRAME_BYTES = 4 // stereo, 16-bit

/** Sound held back before playing, to ride out Wi-Fi hiccups. The buffer holds twice this, which caps the delay. */
private const val PREFILL_FRAMES = RATE * 80 / 1000

/**
 * Experimental: plays the PC's sound here. Alarms come first: the stream is dropped the moment one sounds and
 * stays off until it stops. It never touches the alarm's own player, volume or audio focus, so nothing that
 * goes wrong here can hold an alarm up.
 */
internal class PcAudio(private val scope: CoroutineScope, private val client: PcClient) {
    private var job: Job? = null

    /** Safe to call repeatedly: a stream that ended is started again. */
    @Synchronized
    fun start() {
        if (job?.isActive == true || AlarmController.status.value.sounding != null) return
        job = scope.launch {
            val playing = async { runCatching { play() } }
            val alarm = launch {
                AlarmController.status.map { it.sounding }.first { it != null }
                playing.cancel()
            }
            playing.join()
            alarm.cancel()
        }
    }

    @Synchronized
    fun stop() {
        job?.cancel()
        job = null
    }

    private suspend fun play() = coroutineScope {
        val call = client.audio()
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build(),
            )
            .setAudioFormat(
                AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build(),
            )
            .setBufferSizeInBytes(
                maxOf(
                    PREFILL_FRAMES * 2 * FRAME_BYTES,
                    AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT),
                ),
            )
            .build()
        val pump = async(Dispatchers.IO) { runCatching { pump(call, track) } }
        try {
            pump.await()
        } finally {
            call.cancel()
            runCatching { track.pause() } // silent now, not once the buffer runs out
            withContext(NonCancellable) { pump.join() }
            track.release()
        }
    }

    private fun pump(call: Call, track: AudioTrack) = call.execute().use { response ->
        if (!response.isSuccessful) throw IOException("PC audio is off")
        val source = response.body.source()
        val chunk = ByteArray(RATE / 100 * FRAME_BYTES)
        var underruns = 0
        var held = 0
        while (!call.isCanceled()) {
            source.readFully(chunk)
            // Ran dry (or just started): hold back again, or every later hiccup would be heard.
            if (track.underrunCount != underruns) {
                underruns = track.underrunCount
                track.pause()
                held = 0
            }
            // What doesn't fit is dropped, so the delay can't creep up when the PC's clock runs fast or Wi-Fi catches up.
            val written = track.write(chunk, 0, chunk.size, AudioTrack.WRITE_NON_BLOCKING)
            if (written < 0) throw IOException("Audio output lost")
            if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                held += written / FRAME_BYTES
                if (held >= PREFILL_FRAMES && !call.isCanceled()) track.play()
            }
        }
    }
}
