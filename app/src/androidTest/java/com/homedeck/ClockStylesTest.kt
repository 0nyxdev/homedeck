package com.homedeck

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.homedeck.settings.ClockSeason
import com.homedeck.settings.ClockStyle
import com.homedeck.settings.Settings
import com.homedeck.settings.ThemeMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import com.homedeck.ui.clock.seasonHeadStart
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Draws every clock style and season on a real screen. The pictures stay in the app's files, under clocks. */
@RunWith(AndroidJUnit4::class)
class ClockStylesTest {
    @Test
    fun seasonsPileUpAndAreToggledOnTheClock() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val app = instrumentation.targetContext.applicationContext as HomeDeckApp
        val original = runBlocking { app.settingsRepo.settings.first() }
        val folder = File(app.filesDir, "seasons").apply { deleteRecursively(); mkdirs() }
        val plain = Settings(onboardingComplete = true, glucoseEnabled = false, themeMode = ThemeMode.DAY, clockSeason = ClockSeason.WINTER, nightDimStartHour = 0, nightDimEndHour = 0, quietDays = 0)
        fun on() = runBlocking { app.settingsRepo.settings.first().clockSeasonOn }
        try {
            seasonHeadStart = 900
            runBlocking { app.settingsRepo.save(plain) }
            ActivityScenario.launch(MainActivity::class.java).use {
                SystemClock.sleep(3_000)
                assertFalse(device.hasObject(By.desc("Snow off")))
                device.click(device.displayWidth / 8, device.displayHeight / 2)
                assertTrue("No button", device.wait(Until.hasObject(By.desc("Snow off")), 3_000))
                device.findObject(By.desc("Snow off")).click()
                assertTrue("Not on", device.wait(Until.hasObject(By.desc("Snow on")), 3_000))
                assertTrue(on())
                for (season in ClockSeason.entries.drop(1)) {
                    runBlocking { app.settingsRepo.save(plain.copy(clockSeasonOn = true, clockSeason = season, clockStyle = if (season == ClockSeason.AUTUMN) ClockStyle.PILLS else ClockStyle.BUBBLE)) }
                    SystemClock.sleep(4_000)
                    val screen = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
                    File(folder, "$season.png").outputStream().use { screen.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    val lit = (0 until screen.width / 3).count { x -> (6..18).any { up -> screen.getPixel(x, screen.height - up).let { p -> maxOf(p shr 16 and 255, p shr 8 and 255, p and 255) > 60 } } }
                    assertTrue("$season doesn't pile up: $lit", lit > screen.width / 4)
                    // Swiped away slowly, and back: nothing is left lying.
                    seasonHeadStart = 0
                    val finger = Thread { device.swipe(screen.width * 9 / 10, 40, screen.width / 10, 40, 90) }.apply { start() }
                    for (n in 1..3) { SystemClock.sleep(330); File(folder, "$season-swipe$n.png").outputStream().use { instrumentation.uiAutomation.takeScreenshot()!!.compress(Bitmap.CompressFormat.PNG, 100, it) } }
                    finger.join()
                    SystemClock.sleep(1_200)
                    device.swipe(screen.width / 10, 40, screen.width * 9 / 10, 40, 12)
                    SystemClock.sleep(1_200)
                    val after = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
                    File(folder, "$season-swipe4.png").outputStream().use { after.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    val left = (0 until after.width / 3).count { x -> after.getPixel(x, after.height - 14).let { p -> maxOf(p shr 16 and 255, p shr 8 and 255, p and 255) > 60 } }
                    assertTrue("$season is still lying there: $left", left < after.width / 12)
                    seasonHeadStart = 900
                }
            }
        } finally {
            seasonHeadStart = 0
            runBlocking { app.settingsRepo.save(original) }
        }
    }

    @Test
    fun everyStyleIsDrawn() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as HomeDeckApp
        val original = runBlocking { app.settingsRepo.settings.first() }
        val folder = File(app.filesDir, "clocks").apply { deleteRecursively(); mkdirs() }
        val plain = Settings(onboardingComplete = true, glucoseEnabled = false, themeMode = ThemeMode.DAY, nightDimStartHour = 0, nightDimEndHour = 0, quietDays = 0)
        try {
            runBlocking { app.settingsRepo.save(plain) }
            ActivityScenario.launch(MainActivity::class.java).use {
                SystemClock.sleep(3_000)
                fun shoot(name: String, s: Settings): Int {
                    runBlocking { app.settingsRepo.save(s) }
                    SystemClock.sleep(600)
                    val screen = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
                    File(folder, "$name.png").outputStream().use { screen.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    val pixels = IntArray(screen.width * screen.height).also { screen.getPixels(it, 0, screen.width, 0, 0, screen.width, screen.height) }
                    // Nothing of a clock may reach the sides.
                    val edge = pixels.indices.count { i -> i % screen.width < 4 && pixels[i] and 0xffffff > 0x404040 }
                    assertTrue("$name is cut off", edge == 0)
                    return pixels.count { p -> maxOf(p shr 16 and 255, p shr 8 and 255, p and 255) > 70 }
                }
                for (style in ClockStyle.entries) {
                    assertTrue("$style is empty", shoot(style.name, plain.copy(clockStyle = style)) > 2_000)
                    shoot("${style.name}-seconds", plain.copy(clockStyle = style, clockShowSeconds = true, clock24h = false))
                    // Pictures of a change, for looking at: am instrument -e frames true
                    if (InstrumentationRegistry.getArguments().getString("frames") == "true") {
                        SystemClock.sleep(1_000 - System.currentTimeMillis() % 1_000 + 60)
                        for (n in 1..4) File(folder, "$style-f$n.png").outputStream().use { instrumentation.uiAutomation.takeScreenshot()!!.compress(Bitmap.CompressFormat.PNG, 20, it) }
                    }
                }
                shoot("NIXIE-red", plain.copy(clockStyle = ClockStyle.NIXIE, themeMode = ThemeMode.NIGHT, nightStyle = com.homedeck.settings.NightStyle.RED))
            }
        } finally {
            runBlocking { app.settingsRepo.save(original) }
        }
    }
}
