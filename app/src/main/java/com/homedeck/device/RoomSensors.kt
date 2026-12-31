package com.homedeck.device

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.File
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Room light from the ambient light sensor, smoothed so a hand passing the sensor doesn't flicker the screen,
 * and rounded (tenths below 10 lux, whole lux above) so tiny wobbles don't redraw anything. Empty without a sensor.
 */
fun roomLux(context: Context): Flow<Float> = callbackFlow {
    val manager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    val sensor = manager.getDefaultSensor(Sensor.TYPE_LIGHT)
    if (sensor == null) {
        close()
        return@callbackFlow
    }
    var smoothed = -1f
    val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val lux = event.values[0].coerceAtLeast(0f)
            smoothed = if (smoothed < 0f) lux else smoothed + (lux - smoothed) * 0.3f
            trySend(if (smoothed < 10f) (smoothed * 10).roundToInt() / 10f else smoothed.roundToInt().toFloat())
        }

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
    }
    manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
    awaitClose { manager.unregisterListener(listener) }
}.distinctUntilChanged()

/**
 * Whether the sliding cover is over the camera. LineageOS switches the cover's own event off (`disabled_switches 9`), so this
 * reads the pin behind it. Open, and no more reads, where the pin can't be read.
 */
fun cameraCovered(pins: File = File("/sys/kernel/debug/gpio")): Flow<Boolean> = flow {
    while (true) {
        val covered = runCatching { coverClosed(pins.readText()) }.getOrNull()
        emit(covered == true)
        if (covered == null) break
        delay(1_000)
    }
}.distinctUntilChanged().flowOn(Dispatchers.IO)

/** The cover's line in the kernel's list of pins, low while closed; null without one. */
internal fun coverClosed(pins: String): Boolean? =
    Regex("""\|Camera Lens Cover\s*\)\s+in\s+(hi|lo)\b""").find(pins)?.let { it.groupValues[1] == "lo" }

/** Share of the chosen brightness for a room at [lux]: all of it from [fullLux], down to a tenth in the dark, in 5% steps. */
internal fun roomScale(lux: Float, fullLux: Int): Float {
    val s = (log10(lux + 1f) / log10(max(fullLux, 2) + 1f)).coerceIn(0.1f, 1f)
    return (s * 20).roundToInt() / 20f
}

/**
 * Dark below [darkLux], light again only well above it, so a lamp flickering at the edge doesn't toggle the screen.
 * A [darkLux] of 0 never counts as dark.
 */
internal fun nextDark(wasDark: Boolean, lux: Float, darkLux: Int): Boolean =
    if (wasDark) lux <= max(darkLux * 3, darkLux + 2) else lux < darkLux
