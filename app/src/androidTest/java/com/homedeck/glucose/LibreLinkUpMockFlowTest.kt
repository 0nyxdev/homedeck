package com.homedeck.glucose

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.homedeck.MainActivity
import com.homedeck.alarm.AlarmController
import com.homedeck.alarm.AlarmType
import com.homedeck.diagnostics.MonitoringAudit
import com.homedeck.settings.GlucoseUnit
import com.homedeck.settings.Panel
import com.homedeck.settings.Settings
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class LibreLinkUpMockFlowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)

    @Test
    fun pairsFollowerAndRecoversThroughActualForegroundPolls() {
        val app = instrumentation.targetContext.applicationContext
        assumeTrue("Build with -Phomedeck.mockLibreLinkUp=true", app is MockLibreLinkUpApp)
        val testApp = app as MockLibreLinkUpApp
        val mock = testApp.mock
        val original = runBlocking { testApp.settingsRepo.settings.first() }
        assumeTrue("Requires a fresh disposable install", !original.lluEmailPresent &&
            !original.onboardingComplete && runBlocking { testApp.settingsRepo.haToken() == null })
        device.wakeUp()
        device.executeShellCommand("wm dismiss-keyguard")
        val audit = MonitoringAudit(testApp)
        runBlocking {
            testApp.settingsRepo.save(Settings(
                units = GlucoseUnit.MG_DL,
                defaultPanel = Panel.GLUCOSE,
                staleMinutes = 1,
                pollIntervalSeconds = 30,
                alarmVolumePercent = 20,
            ))
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                assertTrue(device.wait(Until.hasObject(By.textStartsWith("Setup 1 of")), 15_000))
                tap("Set up glucose")
                expect("Glucose follower account")
                next("Follower login")
                fillLogin("invalid")
                scrollTap("Save login")
                waitFor("saved invalid fixture credentials") { runBlocking { testApp.settingsRepo.lluCredentials()?.second == "invalid" } }
                testConnection("rejected the email or password", mock)

                fillLogin(LibreLinkUpMock.PASSWORD)
                scrollTap("Save login")
                waitFor("saved valid fixture credentials") { runBlocking { testApp.settingsRepo.lluCredentials()?.second == LibreLinkUpMock.PASSWORD } }
                testConnection("Accept the LibreLinkUp terms", mock)
                assertFalse("The app must leave terms acceptance to the follower", mock.termsAccepted)

                mock.termsAccepted = true
                testConnection("No glucose sharing connections", mock)
                mock.invitationAccepted = true
                mock.sample = LibreLinkUpMock.Sample(112, 3, Instant.now())
                testConnection("connected, reading received", mock)
                assertEquals(Trend.STABLE, testApp.glucose.state.value.latest!!.trend)
                assertEquals(112.0, testApp.glucose.state.value.latest!!.mgdl, 0.0)
                val history = runBlocking { testApp.glucose.history(0, Long.MAX_VALUE).first() }
                assertEquals(listOf(110.0, 112.0), history.map { it.mgdl })
                assertEquals(mock.sample.observedAt.epochSecond, history.last().timestamp / 1000)

                next("Alarm thresholds")
                scrollTap("I have confirmed these thresholds with my care team")
                next("Play test alarm")
                next("Confirm setup")
                tap("Finish")
                waitFor("setup completion") { runBlocking { testApp.settingsRepo.settings.first().onboardingComplete } }

                mock.sample = LibreLinkUpMock.Sample(65, 2, Instant.now().plusSeconds(1))
                expect("Low glucose", 50_000)
                expect("Falling")
                tap("Snooze")
                assertTrue(device.wait(Until.gone(By.text("Dismiss")), 5_000))

                val beforeExpiry = mock.events.size
                mock.sample = LibreLinkUpMock.Sample(52, 1, Instant.now().plusSeconds(1))
                mock.expireSession()
                expect("URGENT LOW glucose", 50_000)
                expect("Falling fast")
                assertFalse(AlarmController.status.value.playbackFailed)
                assertEquals(AlarmType.URGENT_LOW, AlarmController.status.value.sounding)
                val renewal = mock.events.drop(beforeExpiry)
                assertTrue(renewal.any { it.path.endsWith("/graph") && it.status == 401 })
                assertTrue(renewal.any { it.region == "eu2" && it.path == "/llu/auth/login" && it.status == 0 })
                tap("Snooze")
                assertTrue(device.wait(Until.gone(By.text("Dismiss")), 5_000))
                val beforeMissing = mock.events.size
                expect("No recent glucose data", 95_000)
                expect("Dismiss")
                assertEquals(AlarmType.STALE, AlarmController.status.value.sounding)
                assertFalse("A stale warning must hide the old glucose number", device.hasObject(By.text("52")))
                assertTrue(mock.events.drop(beforeMissing).any { it.path.endsWith("/graph") && it.status == 0 })

                mock.mode = LibreLinkUpMock.GraphMode.UNAVAILABLE
                expect("LibreLinkUp unavailable", 50_000)
                assertTrue(audit.lines().any { it.endsWith("monitoring: REQUEST_FAILED") })

                mock.mode = LibreLinkUpMock.GraphMode.RATE_LIMITED
                waitFor("rate-limited poll", 50_000) { testApp.glucose.state.value.failure == MonitoringIssue.RATE_LIMITED }
                val limited = mock.events.last { it.status == 429 }
                mock.sample = LibreLinkUpMock.Sample(260, 4, Instant.now())
                mock.mode = LibreLinkUpMock.GraphMode.READING
                expect("High glucose", 50_000)
                expect("Rising fast") // 52 to 260 in minutes, whatever the arrow says
                assertEquals(null, AlarmController.status.value.display.monitoringIssue)
                val nextGraph = mock.events.first { it.path.endsWith("/graph") && it.elapsed > limited.elapsed }
                assertTrue("A retry must wait for the provider lockout", nextGraph.elapsed - limited.elapsed >= 7_900)
                mock.sample = LibreLinkUpMock.Sample(114, 3, Instant.now())
                waitFor("in-range recovery", 50_000) { testApp.glucose.state.value.latest?.mgdl == 114.0 }
                assertTrue(device.wait(Until.gone(By.text("Dismiss")), 5_000))
                assertEquals(null, AlarmController.status.value.sounding)
                assertTrue(audit.lines().last().endsWith("monitoring: RECEIVING"))
                assertTrue(mock.events.any { it.region == "global" && it.path == "/llu/auth/login" && it.status == 0 })
                assertTrue(mock.events.none { it.status in setOf(400, 403, 404) })
            }
        } finally {
            GlucosePollService.stop(testApp)
            runBlocking {
                testApp.settingsRepo.clearCredentials()
                testApp.settingsRepo.save(original)
                testApp.glucose.deleteAll()
            }
            mock.close()
        }
    }

    private fun fillLogin(password: String) {
        device.swipe(480, 100, 480, 355, 16)
        device.waitForIdle()
        repeat(10) {
            val fields = device.findObjects(By.clazz("android.widget.EditText"))
            if (fields.size == 2) {
                fields[0].text = LibreLinkUpMock.EMAIL
                fields[1].text = password
                return
            }
            device.swipe(480, 350, 480, 110, 20)
        }
        error("Cannot find both follower login fields")
    }

    private fun next(expected: String) {
        repeat(3) {
            tap("Next")
            if (device.wait(Until.hasObject(By.text(expected)), 2_000)) return
        }
        error("Setup did not reach $expected")
    }

    private fun testConnection(result: String, mock: LibreLinkUpMock) {
        scrollTap("Test connection")
        repeat(5) {
            if (device.wait(Until.hasObject(By.textContains(result)), 2_000)) return
            device.swipe(480, 355, 480, 105, 20)
        }
        val visibleResult = device.findObject(By.textStartsWith("LibreLinkUp:"))?.text
        error("Expected connection result: $result. Observed $visibleResult. Requests: ${mock.events.takeLast(8)}")
    }

    private fun scrollTap(text: String) {
        repeat(10) {
            device.findObject(By.text(text))?.let { it.click(); return }
            device.swipe(480, 365, 480, 115, 18)
            device.waitForIdle()
        }
        error("Missing control: $text")
    }

    private fun tap(text: String) {
        expect(text)
        device.findObject(By.text(text)).click()
    }

    private fun expect(text: String, timeout: Long = 10_000) {
        check(device.wait(Until.hasObject(By.text(text)), timeout)) { "Missing screen text: $text. Foreground package: ${device.currentPackageName}" }
    }

    private fun waitFor(description: String, timeout: Long = 10_000, predicate: () -> Boolean) {
        val deadline = android.os.SystemClock.elapsedRealtime() + timeout
        runBlocking {
            while (!predicate() && android.os.SystemClock.elapsedRealtime() < deadline) delay(100)
        }
        assertTrue("Timed out waiting for $description", predicate())
    }
}