package com.homedeck

import com.homedeck.settings.Settings
import kotlin.math.max

/** Whether there is anything to mute: glucose alarms, or the media sound and screen when the button is set to those. */
internal val Settings.canMute get() = onboardingComplete && (glucoseEnabled || muteScreenControl)

internal enum class TopButton { WAKE, TOGGLE_MUTE, SLEEP }

/**
 * What the top button does. Never a mute nobody can see: under the black cover ([covered]) it only brings the screen back.
 * When there is nothing to mute, let Android finish sleeping. The microphone light can be in either state before a press.
 */
internal fun topButton(s: Settings, covered: Boolean, muted: Boolean): TopButton = when {
    !s.onboardingComplete || (covered && !muted) -> TopButton.WAKE
    s.canMute -> TopButton.TOGGLE_MUTE
    else -> TopButton.SLEEP
}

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
