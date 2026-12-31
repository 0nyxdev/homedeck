package com.homedeck.media

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Handler
import android.os.Looper
import android.view.Surface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import okhttp3.Call
import okio.BufferedSource
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

private const val MAX_ACCESS_UNIT = 1024 * 1024
private const val AVC = MediaFormat.MIMETYPE_VIDEO_AVC

/** Older Shows and emulators can continue using the JPEG route. */
internal fun hardwareAvcDecoder(): MediaCodecInfo? = runCatching {
    MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull {
        !it.isEncoder && it.isHardwareAccelerated && AVC in it.supportedTypes
    }
}.getOrNull()

/** Closing the socket also stops capture and encoding on the PC. */
internal suspend fun playPcScreenVideo(
    call: Call,
    info: MediaCodecInfo,
    surface: Surface,
    onSize: (Int, Int) -> Unit,
    onFrame: (captureEpochUs: Long, renderedNs: Long) -> Unit,
) = coroutineScope {
    val decoding = async(Dispatchers.IO) {
        runCatching {
            call.execute().use { response ->
                if (!response.isSuccessful) throw IOException("PC screen video unavailable")
                decodePcScreenVideo(response.body.source(), info, surface, call, onSize, onFrame)
            }
        }
    }
    try {
        decoding.await().getOrThrow()
    } finally {
        call.cancel()
    }
}

private fun decodePcScreenVideo(
    source: BufferedSource,
    info: MediaCodecInfo,
    surface: Surface,
    call: Call,
    onSize: (Int, Int) -> Unit,
    onFrame: (Long, Long) -> Unit,
) {
    if (source.readUtf8(4) != "HDV1") throw IOException("Unknown PC video stream")
    val width = source.readShort().toInt()
    val height = source.readShort().toInt()
    val epochUs = source.readLong()
    if (width !in 2..960 || height !in 2..480 || width % 2 != 0 || height % 2 != 0) {
        throw IOException("Invalid PC video size")
    }
    val firstSize = source.readAccessUnitSize()
    var captureUs = source.readLong()
    val first = source.readByteArray(firstSize.toLong())
    val (sps, pps) = avcParameterSets(first)
    val format = MediaFormat.createVideoFormat(AVC, width, height).apply {
        setByteBuffer("csd-0", ByteBuffer.wrap(sps))
        setByteBuffer("csd-1", ByteBuffer.wrap(pps))
        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, MAX_ACCESS_UNIT)
        if (info.getCapabilitiesForType(AVC).isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency)) {
            setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
        }
    }
    val main = Handler(Looper.getMainLooper())
    val codec = MediaCodec.createByCodecName(info.name)
    try {
        codec.configure(format, surface, null, 0)
        codec.setOnFrameRenderedListener({ _, pts, renderedNs ->
            if (!call.isCanceled()) onFrame(epochUs + pts, renderedNs)
        }, main)
        codec.start()
        main.post { if (!call.isCanceled()) onSize(width, height) }

        val stopped = AtomicBoolean()
        val failure = AtomicReference<Exception>()
        // Feed and drain independently so a decoded frame never waits for the next packet on Wi-Fi.
        val renderer = Thread({
            try {
                val buffer = MediaCodec.BufferInfo()
                while (!stopped.get() && !call.isCanceled()) {
                    val output = codec.dequeueOutputBuffer(buffer, 5_000)
                    if (output >= 0) codec.releaseOutputBuffer(output, buffer.size > 0)
                }
            } catch (e: Exception) {
                failure.set(e)
                call.cancel()
            }
        }, "PC screen decoder output").apply { start() }

        try {
            var size = firstSize
            var firstUnit = true
            while (!call.isCanceled()) {
                val input = codec.dequeueInputBuffer(10_000)
                if (input < 0) continue
                val bytes = codec.getInputBuffer(input) ?: throw IOException("PC video decoder lost its input buffer")
                if (size > bytes.remaining()) throw IOException("PC video frame exceeds decoder capacity")
                if (firstUnit) {
                    bytes.put(first)
                    firstUnit = false
                } else {
                    readAccessUnit(source, bytes, size)
                }
                codec.queueInputBuffer(input, 0, size, captureUs, 0)
                size = source.readAccessUnitSize()
                captureUs = source.readLong()
            }
        } catch (e: IOException) {
            throw failure.get() ?: e
        } finally {
            stopped.set(true)
            renderer.join()
        }
        failure.get()?.let { throw it }
    } finally {
        codec.release()
    }
}

private fun BufferedSource.readAccessUnitSize(): Int =
    readInt().takeIf { it in 1..MAX_ACCESS_UNIT } ?: throw IOException("Invalid PC video frame size")

private fun readAccessUnit(source: BufferedSource, buffer: ByteBuffer, size: Int) {
    buffer.limit(size)
    while (buffer.hasRemaining()) {
        if (source.read(buffer) == -1) throw IOException("Incomplete PC video frame")
    }
}

/** Codec-specific data needs separate SPS and PPS buffers, each with a four-byte Annex B prefix. */
internal fun avcParameterSets(accessUnit: ByteArray): Pair<ByteArray, ByteArray> {
    var sps: ByteArray? = null
    var pps: ByteArray? = null
    var start = 0
    var zeros = 0
    for (i in 0..accessUnit.size) {
        val b = if (i == accessUnit.size) -1 else accessUnit[i].toInt() and 255
        if ((b == 1 && zeros >= 2) || b < 0) {
            val end = i - zeros
            if (start < end) {
                val kind = accessUnit[start].toInt() and 31
                if (kind == 7 || kind == 8) {
                    val parameter = byteArrayOf(0, 0, 0, 1) + accessUnit.copyOfRange(start, end)
                    if (kind == 7) sps = parameter else pps = parameter
                }
            }
            start = i + 1
        }
        zeros = if (b == 0) zeros + 1 else 0
    }
    return (sps ?: throw IOException("PC video is missing SPS")) to (pps ?: throw IOException("PC video is missing PPS"))
}
