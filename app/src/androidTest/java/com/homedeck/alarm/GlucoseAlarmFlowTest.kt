package com.homedeck.alarm

import android.content.Context
import android.os.PowerManager
import androidx.core.content.edit
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.homedeck.HomeDeckApp
import com.homedeck.MainActivity
import com.homedeck.glucose.GlucoseReading
import com.homedeck.glucose.GlucoseUnit
import com.homedeck.glucose.Trend
import com.homedeck.settings.Settings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Injects synthetic measurements at the repository boundary and uses the real Android alarm UI. */
@RunWith(AndroidJUnit4::class)
class GlucoseAlarmFlowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as HomeDeckApp
    private val device = UiDevice.getInstance(instrumentation)
    private val power = app.getSystemService(PowerManager::class.java)
    private var launcher: ActivityScenario<MainActivity>? = null
    private lateinit var originalSettings: Settings

    @Before
    fun setUp() {
        device.wakeUp()
        device.executeShellCommand("wm dismiss-keyguard")
        runBlocking {
            originalSettings = app.settingsRepo.settings.first()
            app.settingsRepo.save(Settings(
                onboardingComplete = true,
                units = GlucoseUnit.MG_DL,
                staleMinutes = 1,
                alarmSnoozeMinutes = 1,
                alarmVolumePercent = 25,
            ))
            app.glucose.enterDemo()
        }
        launcher = ActivityScenario.launch(MainActivity::class.java)
        record(110)
        awaitStatus { it.reading?.mgdl == 110 && it.sounding == null }
    }

    @After
    fun cleanUp() {
        runBlocking {
            app.glucose.exitDemo()
            app.settingsRepo.save(originalSettings)
        }
        launcher?.close()
        device.wakeUp()
        device.executeShellCommand("wm dismiss-keyguard")
    }

    @Test
    fun lowEscalatesWhileSnoozedAndUrgentLowWakesScreen() {
        record(65, Trend.FALLING)
        expectAlarm(AlarmType.LOW, "Low glucose")
        assertTrue(visible("Falling"))
        assertTrue(visible("65"))
        tap("Snooze")
        awaitQuiet()
        assertNotNull(AlarmController.status.value.state.snoozedUntil[AlarmType.LOW])

        device.sleep()
        assertFalse(power.isInteractive)
        record(50, Trend.FALLING_QUICKLY)
        expectAlarm(AlarmType.URGENT_LOW, "URGENT LOW glucose")
        assertTrue(power.isInteractive)
        assertTrue(visible("Falling fast"))
        tap("Dismiss")
        awaitQuiet()
        val until = AlarmController.status.value.state.snoozedUntil[AlarmType.URGENT_LOW]
        assertNotNull(until)
        assertTrue(until!! - System.currentTimeMillis() in 1..15 * 60_000L)
    }

    @Test
    fun highDismissalResetsWhenGlucoseRecovers() {
        record(260, Trend.RISING)
        expectAlarm(AlarmType.HIGH, "High glucose")
        assertTrue(visible("Rising"))
        tap("Dismiss")
        awaitQuiet()
        assertTrue(AlarmType.HIGH in AlarmController.status.value.state.acknowledged)

        record(270)
        awaitStatus { it.reading?.mgdl == 270 }
        assertEquals(null, AlarmController.status.value.sounding)
        record(110)
        awaitStatus { it.reading?.mgdl == 110 && it.state.active.isEmpty() }

        record(260)
        expectAlarm(AlarmType.HIGH, "High glucose")
        record(110)
        awaitQuiet()
    }

    @Test
    fun missingUpdatesTriggerStaleAlarmAndFreshDataClearsIt() {
        // Replace the synthetic history so the app sees a single 50-second-old reading.
        runBlocking {
            app.glucose.enterDemo()
            app.glucose.ingestDemo(listOf(GlucoseReading(System.currentTimeMillis() - 50_000, 115.0, Trend.STABLE)))
        }
        awaitStatus { it.reading?.mgdl == 115 && it.sounding == null }
        expectAlarm(AlarmType.STALE, "No recent glucose data", timeout = 50_000)
        assertFalse(device.hasObject(By.text("115")))
        record(110)
        awaitQuiet()
    }

    /** As after an update: the phone was away before the restart, so a high stays quiet until the phone is back. */
    @Test
    fun phoneAwayBeforeARestartKeepsAlarmsPaused() {
        val phone = "00:11:22:33:44:55"
        val realCheck = app.phone.check
        val prefs = app.getSharedPreferences("phone_presence", Context.MODE_PRIVATE)
        try {
            app.phone.check = { false }
            prefs.edit(commit = true) { putString("away", phone) }
            val settings = runBlocking { app.settingsRepo.settings.first() }
            runBlocking { app.settingsRepo.save(settings.copy(alarmPhoneBluetooth = phone)) }
            runBlocking { withTimeout(5_000) { app.phone.away.first { it } } }
            record(260)
            Thread.sleep(3_000)
            assertEquals(null, AlarmController.status.value.sounding)
            assertEquals(phone, prefs.getString("away", null))
            record(50)
            expectAlarm(AlarmType.URGENT_LOW, "URGENT LOW glucose")

            // Back in the room: restart the watch with a phone that answers.
            app.phone.check = { true }
            record(260)
            awaitQuiet()
            runBlocking {
                app.settingsRepo.save(settings)
                app.phone.away.first { !it }
                prefs.edit(commit = true) { putString("away", phone) }
                app.settingsRepo.save(settings.copy(alarmPhoneBluetooth = phone))
            }
            expectAlarm(AlarmType.HIGH, "High glucose", timeout = 70_000)
            assertEquals(null, prefs.getString("away", null))
            record(110)
            awaitQuiet()
        } finally {
            app.phone.check = realCheck
        }
    }

    @Test
    fun secondMissedPhoneCheckPausesAlarms() {
        val realCheck = app.phone.check
        val checks = java.util.concurrent.atomic.AtomicInteger()
        try {
            app.phone.check = { checks.incrementAndGet(); false }
            runBlocking {
                val settings = app.settingsRepo.settings.first()
                app.settingsRepo.save(settings.copy(alarmPhoneBluetooth = "00:11:22:33:44:66", alarmPhoneCheckSeconds = 60))
            }
            record(260)
            expectAlarm(AlarmType.HIGH, "High glucose") // one miss is not enough
            assertEquals(1, checks.get())
            runBlocking { withTimeout(80_000) { app.phone.away.first { it } } }
            assertEquals(2, checks.get())
            awaitQuiet()
        } finally {
            app.phone.check = realCheck
        }
    }

    @Test
    fun glucoseOffSilencesEverythingUntilTurnedBackOn() {
        record(50)
        expectAlarm(AlarmType.URGENT_LOW, "URGENT LOW glucose")
        val on = runBlocking { app.settingsRepo.settings.first() }
        runBlocking { app.settingsRepo.save(on.copy(glucoseEnabled = false)) }
        awaitQuiet()
        record(48)
        Thread.sleep(2_000)
        assertEquals(null, AlarmController.status.value.sounding)
        assertEquals(null, AlarmController.status.value.reading)

        runBlocking { app.settingsRepo.save(on) }
        record(47)
        expectAlarm(AlarmType.URGENT_LOW, "URGENT LOW glucose")
        record(110)
        awaitQuiet()
    }

    private fun record(value: Int, trend: Trend = Trend.STABLE) = runBlocking {
        app.glucose.ingestDemo(listOf(GlucoseReading(System.currentTimeMillis(), value.toDouble(), trend)))
    }

    private fun expectAlarm(type: AlarmType, title: String, timeout: Long = 10_000) {
        assertTrue("Missing alarm screen: $title", visible(title, timeout))
        val status = AlarmController.status.value
        assertEquals(type, status.sounding)
        assertFalse("Alarm playback setup failed", status.playbackFailed)
        assertTrue(visible("Snooze"))
        assertTrue(visible("Dismiss"))
    }

    private fun visible(text: String, timeout: Long = 5_000): Boolean =
        device.wait(Until.hasObject(By.text(text)), timeout)

    private fun tap(text: String) {
        assertTrue("Missing alarm action: $text", visible(text))
        device.findObject(By.text(text)).click()
    }

    private fun awaitQuiet() {
        awaitStatus { it.sounding == null }
        assertTrue(device.wait(Until.gone(By.text("Dismiss")), 5_000))
    }

    private fun awaitStatus(predicate: (AlarmController.Status) -> Boolean) = runBlocking {
        withTimeout(5_000) { AlarmController.status.first(predicate) }
    }
}
