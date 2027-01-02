package com.homedeck.device

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.retryWhen
import java.io.IOException
import kotlin.math.abs

private const val WIDTH = 176
private const val HEIGHT = 144
private const val GRID_W = 16
private const val GRID_H = 12
private const val AWAY_CHECK_MS = 500L
private const val HERE_CHECK_MS = 2_000L
private const val RETRY_MS = 30_000L

/**
 * Whether there is a person in front of the camera, and for [holdMs] after one was last seen.
 *
 * Takes one tiny picture at a time rather than streaming, which more than halves the camera's CPU use. Pictures are looked
 * at in memory as they arrive (see [PresenceDetector]); nothing is stored, logged or sent.
 * The camera is open only while this is collected. Needs the CAMERA permission and the app in front.
 */
@SuppressLint("MissingPermission") // The caller checks; a SecurityException ends up in the retry below.
fun humanPresence(context: Context, holdMs: Long): Flow<Boolean> = callbackFlow {
    val thread = HandlerThread("presence", Process.THREAD_PRIORITY_BACKGROUND).apply { start() }
    val handler = Handler(thread.looper)
    val reader = ImageReader.newInstance(WIDTH, HEIGHT, ImageFormat.YUV_420_888, 2)
    val detector = PresenceDetector(holdMs)
    val model by lazy(LazyThreadSafetyMode.NONE) { PersonModel(context.assets.open("person.bin")) } // camera thread only
    var camera: CameraDevice? = null
    var closed = false // camera and closed are only touched on the camera thread

    val callback = object : CameraDevice.StateCallback() {
        override fun onOpened(device: CameraDevice) {
            if (closed) return device.close()
            camera = device
            val session = object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    val shoot = object : Runnable {
                        override fun run() {
                            if (closed) return
                            try {
                                val request = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                                request.addTarget(reader.surface)
                                session.capture(request.build(), null, handler)
                                handler.postDelayed(this, if (detector.here) HERE_CHECK_MS else AWAY_CHECK_MS)
                            } catch (e: Exception) {
                                close(IOException("Camera capture failed", e))
                            }
                        }
                    }
                    shoot.run()
                }

                override fun onConfigureFailed(session: CameraCaptureSession) {
                    close(IOException("Camera session failed"))
                }
            }
            try {
                @Suppress("DEPRECATION")
                device.createCaptureSession(listOf(reader.surface), session, handler)
            } catch (e: Exception) {
                close(IOException("Camera session failed", e))
            }
        }

        override fun onDisconnected(device: CameraDevice) {
            device.close()
            close(IOException("Camera disconnected"))
        }

        override fun onError(device: CameraDevice, error: Int) {
            device.close()
            close(IOException("Camera error $error"))
        }
    }
    reader.setOnImageAvailableListener({ r ->
        r.acquireLatestImage()?.use { image ->
            if (!closed) trySend(detector.update(SystemClock.elapsedRealtime(), brightnessGrid(image)) { model.score(modelPicture(image)) })
        }
    }, handler)
    try {
        val manager = context.getSystemService(CameraManager::class.java)
        val id = manager.cameraIdList.firstOrNull() ?: throw IOException("No camera")
        manager.openCamera(id, callback, handler)
    } catch (e: Exception) {
        close(IOException("Camera unavailable", e))
    }
    awaitClose {
        handler.post {
            closed = true
            camera?.close()
            reader.close()
            thread.quitSafely()
        }
    }
}.retryWhen { cause, _ ->
    if (cause !is IOException) return@retryWhen false
    emit(false)
    delay(RETRY_MS)
    true
}.distinctUntilChanged()

/** Mean brightness of each grid cell, from every other pixel of every other row. */
private fun brightnessGrid(image: Image): FloatArray {
    val plane = image.planes[0]
    val row = ByteArray(WIDTH)
    val grid = FloatArray(GRID_W * GRID_H)
    val cellW = WIDTH / GRID_W
    val cellH = HEIGHT / GRID_H
    val counts = IntArray(grid.size)
    for (y in 0 until HEIGHT step 2) {
        plane.buffer.position(y * plane.rowStride)
        plane.buffer.get(row, 0, WIDTH)
        for (x in 0 until WIDTH step 2) {
            val cell = y / cellH * GRID_W + x / cellW
            grid[cell] += (row[x].toInt() and 0xff).toFloat()
            counts[cell]++
        }
    }
    for (i in grid.indices) grid[i] /= counts[i]
    return grid
}

/** The middle square of the picture, shrunk to what [PersonModel] looks at. */
private fun modelPicture(image: Image): IntArray {
    val plane = image.planes[0]
    val luma = ByteArray(WIDTH * HEIGHT)
    for (y in 0 until HEIGHT) {
        plane.buffer.position(y * plane.rowStride)
        plane.buffer.get(luma, y * WIDTH, WIDTH)
    }
    return shrinkToModel(luma, WIDTH, HEIGHT)
}

/** Each output pixel averages the four around its centre, which is enough at this 1.5 times reduction. */
internal fun shrinkToModel(luma: ByteArray, width: Int, height: Int): IntArray {
    val side = minOf(width, height)
    val left = (width - side) / 2
    val top = (height - side) / 2
    return IntArray(PersonModel.SIZE * PersonModel.SIZE) {
        val x = left + (it % PersonModel.SIZE * 2 + 1) * side / (PersonModel.SIZE * 2)
        val y = top + (it / PersonModel.SIZE * 2 + 1) * side / (PersonModel.SIZE * 2)
        val x0 = (x - 1).coerceAtLeast(left)
        val y0 = (y - 1).coerceAtLeast(top)
        fun at(px: Int, py: Int) = luma[py * width + px].toInt() and 0xff
        (at(x0, y0) + at(x, y0) + at(x0, y) + at(x, y) + 2) / 4
    }
}

/**
 * Decides whether someone is here. Arriving takes movement, then [ARRIVE_LOOKS] yeses from the person model close together.
 * Staying doesn't need movement, as long as the picture looks clearly more like a person than the empty room does: a coat
 * on a chair can score like a person, so the empty room's own score is learned while nobody is here.
 * Leaving takes [holdMs] without a person.
 */
internal class PresenceDetector(private val holdMs: Long) {
    var here = false
        private set
    private var previous: FloatArray? = null
    private var movedMs = NEVER
    private var seenMs = NEVER
    private var yeses = 0
    private var empty: Float? = null // what the model makes of the room with nobody in it
    private var emptyMs = NEVER
    private var settling = SETTLE_FRAMES

    /** [person] is how sure the model is, 0 to 1, and is only asked when needed. */
    fun update(nowMs: Long, grid: FloatArray, person: () -> Float): Boolean {
        val before = previous
        previous = grid
        if (settling > 0) {
            settling--
            return here
        }
        if (before != null && moved(before, grid)) movedMs = nowMs
        val stillMs = nowMs - movedMs
        val moving = stillMs <= LOOK_AFTER_MOVE_MS
        if (!here && !moving) {
            yeses = 0
            if (nowMs - emptyMs >= EMPTY_LOOK_MS) {
                emptyMs = nowMs
                val score = person()
                empty = empty?.let { (it * 3 + score) / 4 } ?: score
            }
            return false
        }
        val needed = when {
            !here -> ARRIVE_SCORE
            moving -> STAY_SCORE
            stillMs <= STILL_MAX_MS -> empty?.let { maxOf(STAY_SCORE, it + EMPTY_GAP) }
            else -> null
        }
        if (needed != null && person() >= needed) {
            yeses++
            if (here || yeses >= ARRIVE_LOOKS) {
                here = true
                seenMs = nowMs
            }
        } else {
            yeses = 0
        }
        if (here && nowMs - seenMs >= holdMs) {
            here = false
            yeses = 0
            movedMs = NEVER
            // The screen is about to dim, which changes the light on the room: that must not count as movement.
            settling = SETTLE_FRAMES
        }
        return here
    }

    internal companion object {
        /** Pictures ignored while the camera's exposure settles. */
        const val SETTLE_FRAMES = 4

        /**
         * Brightness steps (of 255) a cell must change by. On the real Show a still room's second most restless cell
         * wobbles by about 1, rarely 3.7. Lower sees smaller movements, and asks the model more often.
         */
        const val CELL_CHANGE = 4f
        const val CELLS_MOVED = 2

        /** How long after movement the model keeps looking, for someone who sat down and stopped. */
        const val LOOK_AFTER_MOVE_MS = 5_000L
        const val ARRIVE_LOOKS = 2
        const val ARRIVE_SCORE = 0.6f
        const val STAY_SCORE = 0.5f

        /** How much more like a person than the empty room a still picture must look. On the real Show that room's score wobbles by 0.05. */
        const val EMPTY_GAP = 0.2f
        const val EMPTY_LOOK_MS = 60_000L

        /** Nobody sits this still for this long, so the model must be wrong: without this it could keep the screen bright for ever. */
        const val STILL_MAX_MS = 30 * 60_000L
        private const val NEVER = -1_000_000_000L

        /** Cells changing on their own, after taking out a change shared by the whole picture (exposure, daylight). */
        fun moved(before: FloatArray, now: FloatArray): Boolean {
            val ratios = FloatArray(now.size) { (now[it] + 1f) / (before[it] + 1f) }
            ratios.sort()
            val gain = ratios[ratios.size / 2]
            return now.indices.count { abs(now[it] + 1f - (before[it] + 1f) * gain) > CELL_CHANGE } >= CELLS_MOVED
        }
    }
}
