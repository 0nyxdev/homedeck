package com.homedeck.glucose

import android.net.ConnectivityManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.homedeck.HomeDeckApp
import com.homedeck.MainActivity
import com.homedeck.alarm.AlarmController
import com.homedeck.diagnostics.MonitoringAudit
import com.homedeck.settings.Settings
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in because this test changes connectivity on a disposable Android 11 AVD. */
@RunWith(AndroidJUnit4::class)
class MonitoringDisconnectTest {
    @Test
    fun androidNetworkLossRaisesWarningAndReconnectStillRequiresData() {
        val registry = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("networkAudit") == "true")
        val device = UiDevice.getInstance(registry)
        val app = registry.targetContext.applicationContext as HomeDeckApp
        val network = app.getSystemService(ConnectivityManager::class.java)
        val original = runBlocking { app.settingsRepo.settings.first() }
        assumeTrue("Requires a clean test install", !original.lluEmailPresent && runBlocking { app.settingsRepo.haToken() == null })
        assumeTrue("Requires an initially connected emulator", network.activeNetwork != null)

        val wifi = device.executeShellCommand("settings get global wifi_on").trim()
        val mobile = device.executeShellCommand("settings get global mobile_data").trim()
        val audit = MonitoringAudit(app)
        val originalProvider = GlucosePollService.credentialsProvider
        try {
            // No poll can use the stored synthetic credential, even if Android delivers a pending service start.
            GlucosePollService.credentialsProvider = { null }
            device.executeShellCommand("svc wifi disable")
            device.executeShellCommand("svc data disable")
            waitFor { network.activeNetwork == null }
            runBlocking {
                app.settingsRepo.save(Settings(onboardingComplete = true, staleMinutes = 1, alarmVolumePercent = 20))
                app.settingsRepo.setLluCredentials("fixture@example.test", "synthetic")
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                assertTrue("Offline warning did not appear", device.wait(
                    Until.hasObject(By.text(MonitoringIssue.OFFLINE.title)), 95_000,
                ))
                assertTrue(audit.lines().any { it.endsWith("monitoring: OFFLINE") })
                device.findObject(By.text("Dismiss")).click()
                assertTrue(device.wait(Until.gone(By.text("Dismiss")), 5_000))
                restoreNetwork(device, wifi, mobile)
                waitFor { network.activeNetwork != null }
                waitFor { AlarmController.status.value.display.monitoringIssue == MonitoringIssue.MISSING_DATA }
                assertTrue(audit.lines().any { it.endsWith("monitoring: MISSING_DATA") })
            }
        } finally {
            runBlocking {
                app.settingsRepo.clearCredentials()
                app.settingsRepo.save(original)
            }
            GlucosePollService.credentialsProvider = originalProvider
            restoreNetwork(device, wifi, mobile)
        }
    }

    private fun restoreNetwork(device: UiDevice, wifi: String, mobile: String) {
        device.executeShellCommand(if (wifi == "0") "svc wifi disable" else "svc wifi enable")
        device.executeShellCommand(if (mobile == "0") "svc data disable" else "svc data enable")
    }

    private fun waitFor(predicate: () -> Boolean) = runBlocking {
        withTimeout(40_000) {
            while (!predicate()) delay(250)
        }
    }
}