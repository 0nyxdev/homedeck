package com.homedeck

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.MotionEvent
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.core.app.ActivityScenario
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.homedeck.deck.DeckAction
import com.homedeck.deck.DeckButton
import com.homedeck.glucose.demo.DemoScenario
import com.homedeck.glucose.demo.disableDemo
import com.homedeck.glucose.demo.enableDemo
import com.homedeck.settings.Settings
import com.homedeck.settings.ThemeMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Scripted media tour for docs/MEDIA.md. Skipped unless run with `-e mediaTour true`
 * (see scripts/capture-media.sh). Drives the real app through onboarding, every main
 * panel, settings, and the demo alarm scenarios, saving a PNG at each step to
 * <external files>/media/NN-name.png.
 */
@RunWith(AndroidJUnit4::class)
class MediaTourTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(inst)
    private val target = inst.targetContext
    private val app = target.applicationContext as HomeDeckApp
    // Internal files dir: adb cannot read Android/data on this device, but run-as can (see scripts/capture-media.sh).
    private val outDir = File(target.filesDir, "media")
    private var shotNo = 0

    @Before
    fun enabledOnlyByArgument() {
        Assume.assumeTrue(
            "Set -e mediaTour true to run the media tour",
            InstrumentationRegistry.getArguments().getString("mediaTour") == "true",
        )
    }

    @Test
    fun captureTour() {
        resetState()
        outDir.deleteRecursively()
        outDir.mkdirs()

        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            onboarding()
            homeTour()
            alarmTour()
            leaveWebDashboardRunning()
        } finally {
            scenario.close()
        }
    }

    // Clean slate: settings, credentials, deck, glucose history and alarm state.
    private fun resetState() = runBlocking {
        val _ = runCatching { disableDemo(target) }
        app.glucose.deleteAll()
        app.deckRepo.save(emptyList())
        app.settingsRepo.clearCredentials()
        app.settingsRepo.save(Settings())
        target.getSharedPreferences("alarm_state", 0).edit().clear().commit()
    }

    private fun onboarding() {
        device.wait(Until.hasObject(By.textStartsWith("Setup 1 of")), 15_000)
        shot("onboarding-1-follower")
        next(expect = "Follower login")

        device.wait(Until.hasObject(By.text("Follower login")), 5_000)
        shot("onboarding-2-login")
        next(expect = "Alarm thresholds")

        device.wait(Until.hasObject(By.text("Alarm thresholds")), 5_000)
        shot("onboarding-3-thresholds")
        tapAfterScroll("I have confirmed these thresholds with my care team")
        shot("onboarding-3-thresholds-confirmed", 300)
        next(expect = "Play test alarm")

        device.wait(Until.hasObject(By.text("Play test alarm")), 5_000)
        shot("onboarding-4-test-alarm")
        device.findObject(By.text("Play test alarm")).click()
        device.wait(Until.hasObject(By.text("Dismiss")), 10_000)
        shot("alarm-test-mode", 1_200)
        device.findObject(By.text("Dismiss")).click()
        device.wait(Until.gone(By.text("Dismiss")), 5_000)
        device.wait(Until.hasObject(By.text("Play test alarm")), 5_000)
        next(expect = "Confirm setup")

        device.wait(Until.hasObject(By.text("Confirm setup")), 5_000)
        shot("onboarding-5-confirm")
        device.findObject(By.text("Finish")).click()
        device.wait(Until.gone(By.textStartsWith("Setup")), 5_000)
    }

    private fun homeTour() {
        runBlocking { enableDemo(target, DemoScenario.NORMAL) }
        SystemClock.sleep(3_000)
        shot("clock", 800)

        swipeLeft()
        shot("glucose-1h", 800)
        device.findObject(By.text("3h")).click()
        shot("glucose-3h", 800)
        device.findObject(By.text("6h")).click()
        shot("glucose-6h", 800)
        device.findObject(By.text("24h")).click()
        shot("glucose-24h", 800)
        longPressInspect()

        swipeLeft()
        SystemClock.sleep(500)
        shot("deck-empty", 500)
        runBlocking { app.deckRepo.save(sampleButtons()) }
        SystemClock.sleep(800)
        shot("deck-buttons", 800)

        swipeRight()
        swipeRight()
        SystemClock.sleep(500)
        longPress(480, 240)
        device.wait(Until.hasObject(By.text("Tools")), 5_000)
        device.findObject(By.text("Tools")).click()
        device.wait(Until.hasObject(By.text("Open diagnostics")), 5_000)
        shot("settings", 800)
        tapAfterScroll("Open diagnostics") // it sits at the bottom of the scrolling settings
        device.wait(Until.hasObject(By.text("Copy report")), 5_000)
        shot("diagnostics", 800)
        device.findObject(By.text("Back")).click() // back to settings
        device.wait(Until.hasObject(By.text("Open diagnostics")), 5_000)
        device.findObject(By.text("Back")).click() // close settings
        device.wait(Until.gone(By.text("Open diagnostics")), 5_000)

        runBlocking {
            val current = app.settingsRepo.settings.first()
            app.settingsRepo.save(current.copy(themeMode = ThemeMode.NIGHT))
        }
        SystemClock.sleep(1_800) // palette cross-fade
        shot("clock-night", 500)
    }

    /** Leaves demo data and the LAN dashboard on (fixed test code) so capture-media.sh can screenshot it from the PC. */
    private fun leaveWebDashboardRunning() = runBlocking {
        enableDemo(target, DemoScenario.NORMAL)
        val current = app.settingsRepo.settings.first()
        app.settingsRepo.save(current.copy(webEnabled = true, webPort = 8080, webToken = "HDTOURTEST"))
        SystemClock.sleep(1_500)
    }

    private fun alarmTour() {
        for (scenario in listOf(DemoScenario.LOW, DemoScenario.URGENT_LOW, DemoScenario.HIGH, DemoScenario.STALE)) {
            runBlocking { enableDemo(target, scenario) }
            // STALE is only re-checked on the 30 s feed tick (HomeDeckApp), so it needs up to one full tick.
            val waitMs = if (scenario == DemoScenario.STALE) 75_000L else 30_000L
            device.wait(Until.hasObject(By.text("Dismiss")), waitMs)
            shot("alarm-${scenario.name.lowercase().replace('_', '-')}", 1_200)
            device.findObject(By.text("Dismiss")).click()
            device.wait(Until.gone(By.text("Dismiss")), 5_000)
            SystemClock.sleep(800)
        }
        runBlocking { disableDemo(target) }
    }

    // The step content scrolls; swipe it up until the row is on screen, then tap it.
    private fun tapAfterScroll(text: String) {
        repeat(20) {
            device.findObject(By.text(text))?.let { it.click(); return }
            device.swipe(480, 380, 480, 120, 20)
            SystemClock.sleep(400)
        }
        error("Not found on screen: $text")
    }

    // A tap on Next has been seen to go unhandled on the emulator, so retry until the expected step shows.
    private fun next(expect: String) {
        repeat(3) {
            device.findObject(By.text("Next")).click()
            if (device.wait(Until.hasObject(By.text(expect)), 2_000)) return
        }
        error("Next did not reach: $expect")
    }

    private fun swipeLeft() {
        device.swipe(850, 240, 110, 240, 25)
        SystemClock.sleep(600)
    }

    private fun swipeRight() {
        device.swipe(110, 240, 850, 240, 25)
        SystemClock.sleep(600)
    }

    private fun longPress(x: Int, y: Int) {
        val down = SystemClock.uptimeMillis()
        inst.sendPointerSync(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x.toFloat(), y.toFloat(), 0))
        SystemClock.sleep(900)
        inst.sendPointerSync(MotionEvent.obtain(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x.toFloat(), y.toFloat(), 0))
        SystemClock.sleep(300)
    }

    // Holds on the chart, drags along it so the inspection tooltip shows, then screenshots while held.
    private fun longPressInspect() {
        val x0 = 420f // on the chart (the value column sits to its left)
        val y = 340f
        val down = SystemClock.uptimeMillis()
        inst.sendPointerSync(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x0, y, 0))
        SystemClock.sleep(800)
        for (i in 1..12) {
            inst.sendPointerSync(MotionEvent.obtain(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, x0 + i * 20f, y, 0))
            SystemClock.sleep(30)
        }
        shot("glucose-inspect", 600)
        inst.sendPointerSync(MotionEvent.obtain(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x0 + 240f, y, 0))
        SystemClock.sleep(400)
    }

    private fun sampleButtons(): List<DeckButton> = listOf(
        DeckButton(id = "sample-bedroom-light", label = "Bedroom light", entityId = "light.bedroom", service = "light.toggle", icon = "star"),
        DeckButton(id = "sample-fan", label = "Fan", entityId = "fan.bedroom_fan", service = "fan.toggle", icon = "refresh"),
        DeckButton(id = "sample-heater", label = "Heater", entityId = "switch.heater", service = "switch.toggle", icon = "favorite"),
        DeckButton(id = "sample-good-night", label = "Good night scene", entityId = "scene.good_night", service = "scene.turn_on", icon = "home"),
        DeckButton(
            id = "sample-wake-pc", label = "Wake PC", entityId = "", service = "", icon = "notification",
            action = DeckAction.WakeOnLan(mac = "00:11:22:33:44:55", name = "Desktop"),
        ),
        DeckButton(id = "sample-dnd", label = "Do not disturb", entityId = "input_boolean.do_not_disturb", service = "input_boolean.toggle", icon = "lock"),
    )

    private fun shot(name: String, settleMs: Long = 600) {
        SystemClock.sleep(settleMs)
        val bitmap: Bitmap = inst.uiAutomation.takeScreenshot() ?: error("takeScreenshot returned null: $name")
        outDir.mkdirs()
        shotNo++
        File(outDir, "%02d-%s.png".format(shotNo, name)).outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
