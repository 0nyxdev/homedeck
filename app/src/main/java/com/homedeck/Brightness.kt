package com.homedeck

import com.homedeck.settings.Settings
import kotlin.math.max

/**
 * How bright to set the screen, 0 to 1. [off] is under the black cover and [dimmed] after a while untouched;
 * [roomScale] is the share of the chosen brightness that suits the light in the room.
 */
internal fun screenLevel(s: Settings, off: Boolean, night: Boolean, dimmed: Boolean, muted: Boolean, roomScale: Float): Float {
    if (off) return 0f
    val chosen = when {
        night -> s.nightBrightness / 100f * roomScale
        dimmed -> max(s.nightBrightness, 1) / 100f
        else -> s.dayBrightnessPercent / 100f * roomScale
    }
    // At least 1%: only [off] is black.
    return max(if (muted) minOf(chosen, s.mutedBrightnessPercent / 100f) else chosen, 0.01f)
}
