package com.homedeck

import android.os.SystemClock
import androidx.compose.ui.graphics.toArgb
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.homedeck.deck.DeckButton
import com.homedeck.glucose.GlucoseReading
import com.homedeck.glucose.Trend
import com.homedeck.settings.GlucoseUnit
import com.homedeck.settings.Panel
import com.homedeck.settings.Settings
import com.homedeck.settings.ThemeMode
import com.homedeck.ui.DayPalette
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class GlucoseColourTest {
    @Test
    fun mmolReadingAndTraceUseTheAlarmThresholdColours() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val app = instrumentation.targetContext.applicationContext as HomeDeckApp
        val record = InstrumentationRegistry.getArguments().getString("colourVideo") == "true"
        val signals = File(app.filesDir, "colour-video")
        val original = runBlocking { app.settingsRepo.settings.first() }
        val originalDeck = runBlocking { app.deckRepo.buttons.first() }
        val initialTime = System.currentTimeMillis() - 17 * 60_000
        fun ingest(reading: GlucoseReading) = runBlocking { app.glucose.ingestDemo(listOf(reading)) }
        fun reading(minutes: Int, value: Int, trend: Trend) =
            GlucoseReading(initialTime + minutes * 60_000L, value.toDouble(), trend)

        fun expect(text: String) = assertTrue("Missing screen text: $text",
            device.wait(Until.hasObject(By.text(text)), 8_000))

        fun verify(value: String, status: String, rgb: Int) {
            expect(value)
            expect(status)
            expect("mmol/L")
            SystemClock.sleep(850)
            val screen = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            val pixels = IntArray(screen.width * screen.height)
            screen.getPixels(pixels, 0, screen.width, 0, 0, screen.width, screen.height)
            fun colouredPixels(leftPercent: Int, rightPercent: Int, topPercent: Int, bottomPercent: Int): Int {
                var count = 0
                for (y in screen.height * topPercent / 100 until screen.height * bottomPercent / 100) {
                    for (x in screen.width * leftPercent / 100 until screen.width * rightPercent / 100) {
                        if (pixels[y * screen.width + x] == rgb) count++
                    }
                }
                return count
            }
            assertTrue("Expected threshold colour in the mmol/L number and arrow",
                colouredPixels(2, 36, 20, 67) > 80)
            assertTrue("Expected the same threshold colour on the chart",
                colouredPixels(40, 98, 12, 91) > 10)
            if (record) SystemClock.sleep(3_500)
        }

        fun alarm(title: String, action: String) {
            expect(title)
            expect("Snooze")
            expect("Dismiss")
            if (record) SystemClock.sleep(3_300)
            device.findObject(By.text(action)).click()
            assertTrue("Alarm did not close", device.wait(Until.gone(By.text("Dismiss")), 5_000))
        }

        try {
            device.wakeUp()
            device.executeShellCommand("wm dismiss-keyguard")
            runBlocking {
                app.settingsRepo.save(Settings(onboardingComplete = true, units = GlucoseUnit.MMOL,
                    themeMode = ThemeMode.DAY, defaultPanel = if (record) Panel.CLOCK else Panel.GLUCOSE,
                    alarmVolumePercent = 20))
                app.glucose.enterDemo()
                app.glucose.ingestDemo(listOf(
                    reading(-25, 112, Trend.STABLE), reading(-20, 120, Trend.RISING),
                    reading(-15, 132, Trend.STABLE), reading(-10, 127, Trend.FALLING),
                    reading(-5, 114, Trend.FALLING), reading(0, 120, Trend.STABLE),
                ))
                if (record) app.deckRepo.save(listOf(
                    DeckButton(id = "colour-demo-lights", label = "Bedroom light", entityId = "light.bedroom", service = "light.toggle", icon = "star"),
                    DeckButton(id = "colour-demo-fan", label = "Fan", entityId = "fan.bedroom", service = "fan.toggle", icon = "refresh"),
                ))
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                if (record) {
                    expect("6.7")
                    signals.mkdirs()
                    File(signals, "ready").writeText("ready")
                    val deadline = SystemClock.elapsedRealtime() + 40_000
                    while (!File(signals, "go").exists() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(150)
                    check(File(signals, "go").exists())
                    SystemClock.sleep(2_300)
                    device.swipe(850, 240, 110, 240, 25)
                    expect("3h")
                    SystemClock.sleep(2_000)
                    device.swipe(850, 240, 110, 240, 25)
                    expect("Bedroom light")
                    SystemClock.sleep(2_500)
                    device.swipe(110, 240, 850, 240, 25)
                }
                verify("6.7", "In range", DayPalette.chartInRange.toArgb())
                ingest(reading(4, 70, Trend.FALLING))
                alarm("Low glucose", "Snooze")
                verify("3.9", "Low", DayPalette.chartLow.toArgb())
                ingest(reading(6, 64, Trend.FALLING))
                verify("3.6", "Low", DayPalette.chartLow.toArgb())

                ingest(reading(8, 250, Trend.RISING))
                alarm("High glucose", "Dismiss")
                verify("13.9", "High", DayPalette.chartHigh.toArgb())
                ingest(reading(11, 270, Trend.RISING))
                verify("15.0", "High", DayPalette.chartHigh.toArgb())

                ingest(reading(12, 52, Trend.FALLING_QUICKLY))
                alarm("URGENT LOW glucose", "Dismiss")
                verify("2.9", "Urgent low", DayPalette.chartLow.toArgb())

                ingest(reading(16, 118, Trend.RISING))
                verify("6.5", "In range", DayPalette.chartInRange.toArgb())
                if (record) {
                    File(signals, "done").writeText("done")
                    SystemClock.sleep(1_500)
                }
            }
        } finally {
            runBlocking {
                app.glucose.exitDemo()
                app.settingsRepo.save(original)
                if (record) app.deckRepo.save(originalDeck)
            }
        }
    }
}