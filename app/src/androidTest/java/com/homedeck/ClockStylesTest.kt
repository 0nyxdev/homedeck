package com.homedeck

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.homedeck.settings.ClockStyle
import com.homedeck.settings.SeasonalTouches
import com.homedeck.settings.Settings
import com.homedeck.settings.ThemeMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Draws every clock style and seasonal touch on a real screen. The pictures stay in the app's files, under clocks. */
@RunWith(AndroidJUnit4::class)
class ClockStylesTest {
    @Test
    fun everyStyleAndTouchIsDrawn() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as HomeDeckApp
        val original = runBlocking { app.settingsRepo.settings.first() }
        val folder = File(app.filesDir, "clocks").apply { deleteRecursively(); mkdirs() }
        val plain = Settings(onboardingComplete = true, glucoseEnabled = false, themeMode = ThemeMode.DAY, seasonalTouches = SeasonalTouches.OFF, nightDimStartHour = 0, nightDimEndHour = 0, quietDays = 0)
        try {
            runBlocking { app.settingsRepo.save(plain) }
            ActivityScenario.launch(MainActivity::class.java).use {
                SystemClock.sleep(3_000)
                fun shoot(name: String, s: Settings): Int {
                    runBlocking { app.settingsRepo.save(s) }
                    SystemClock.sleep(900)
                    val screen = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
                    File(folder, "$name.png").outputStream().use { screen.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    val pixels = IntArray(screen.width * screen.height).also { screen.getPixels(it, 0, screen.width, 0, 0, screen.width, screen.height) }
                    // Nothing of a clock may reach the sides.
                    val edge = pixels.indices.count { i -> i % screen.width < 4 && pixels[i] and 0xffffff > 0x404040 }
                    if (s.seasonalTouches == SeasonalTouches.OFF) assertTrue("$name is cut off", edge == 0)
                    return pixels.count { p -> maxOf(p shr 16 and 255, p shr 8 and 255, p and 255) > 70 }
                }
                for (style in ClockStyle.entries) {
                    assertTrue("$style is empty", shoot(style.name, plain.copy(clockStyle = style)) > 2_000)
                    shoot("${style.name}-seconds", plain.copy(clockStyle = style, clockShowSeconds = true, clock24h = false))
                }
                shoot("NIXIE-red", plain.copy(clockStyle = ClockStyle.NIXIE, themeMode = ThemeMode.NIGHT, nightStyle = com.homedeck.settings.NightStyle.RED))
                val bare = shoot("none", plain)
                for (touch in SeasonalTouches.entries.drop(2)) assertTrue("$touch is empty", shoot("touch-$touch", plain.copy(seasonalTouches = touch)) > bare)
            }
        } finally {
            runBlocking { app.settingsRepo.save(original) }
        }
    }
}
