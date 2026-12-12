package com.homedeck.device

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlin.math.log10
import kotlin.math.roundToInt

/** What the light sensor says about the room: how much of the chosen brightness to use, and whether it's dark. */
data class RoomLight(val scale: Float = 1f, val dark: Boolean = false)

/** Share of the chosen brightness for a room at [lux]: all of it from 30 lux, down to a tenth in the dark, in 5% steps. */
internal fun roomScale(lux: Float): Float {
    val s = (log10(lux + 1f) / log10(31f)).coerceIn(0.1f, 1f)
    return (s * 20).roundToInt() / 20f
}

/** Dark below 1 lux, light again above 3, so a lamp flickering at the edge doesn't toggle the screen. */
internal fun nextDark(wasDark: Boolean, lux: Float): Boolean = if (wasDark) lux <= DARK_LEAVE_LUX else lux < DARK_ENTER_LUX

private const val DARK_ENTER_LUX = 1f
private const val DARK_LEAVE_LUX = 3f

/**
 * Follows the ambient light sensor while [enabled]. Readings are smoothed so a hand passing the sensor
 * doesn't flicker the screen, and the state only changes when the brightness step or darkness changes.
 */
@Composable
fun rememberRoomLight(enabled: Boolean): State<RoomLight> {
    val context = LocalContext.current
    val light = remember { mutableStateOf(RoomLight()) }
    DisposableEffect(enabled) {
        val manager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val sensor = manager.getDefaultSensor(Sensor.TYPE_LIGHT)
        if (!enabled || sensor == null) {
            light.value = RoomLight()
            return@DisposableEffect onDispose {}
        }
        var smoothed = -1f
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val lux = event.values[0].coerceAtLeast(0f)
                smoothed = if (smoothed < 0f) lux else smoothed + (lux - smoothed) * 0.3f
                val next = RoomLight(roomScale(smoothed), nextDark(light.value.dark, smoothed))
                if (next != light.value) light.value = next
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
        }
        manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
        onDispose { manager.unregisterListener(listener) }
    }
    return light
}
