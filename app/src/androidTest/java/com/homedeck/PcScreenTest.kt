package com.homedeck

import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.homedeck.settings.Settings
import com.homedeck.settings.ThemeMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class PcScreenTest {
    @Test
    fun clockAndPcScreenControlThePairedPc() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(inst)
        val app = inst.targetContext.applicationContext as HomeDeckApp
        val original = runBlocking { app.settingsRepo.settings.first() }
        val originalPairing = runBlocking { app.settingsRepo.pcPairing.first() }
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val tls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(certificate.certificate.encoded)
            .joinToString("") { "%02x".format(it) }
        val token = "a".repeat(64)
        val playing = AtomicBoolean(true)
        val next = AtomicInteger()
        val previous = AtomicInteger()
        val rejectNext = AtomicBoolean(false)
        val slowToggle = AtomicBoolean(false)
        val pressed = AtomicInteger()
        val volumeUps = AtomicInteger()

        fun expect(text: String) = assertTrue("Missing screen text: $text",
            device.wait(Until.hasObject(By.text(text)), 10_000))

        fun tap(text: String) {
            expect(text)
            device.findObject(By.text(text)).click()
        }

        try {
            device.wakeUp()
            device.executeShellCommand("wm dismiss-keyguard")
            MockWebServer().use { mock ->
                mock.useHttps(tls.sslSocketFactory(), false)
                // Like the real companion (tiny_http), HTTP/1.1 only.
                mock.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
                mock.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        if (request.getHeader("Authorization") != "Bearer $token") {
                            return MockResponse().setResponseCode(401)
                        }
                        if (request.method == "GET" && request.path == "/v1/media") {
                            val track = if (next.get() > previous.get()) "Second demo track" else "First demo track"
                            return MockResponse().setBody(
                                """{"available":true,"source":"Media","title":"$track","artist":"Demo artist","playing":${playing.get()},"canToggle":true,"canPrevious":true,"canNext":true}""",
                            )
                        }
                        if (request.method == "GET" && request.path == "/v1/buttons") {
                            return MockResponse().setBody(
                                """[{"id":"mute","label":"Mic off","color":"#0a84ff","caption":"Shortcut","half":true},{"id":"broken","label":"Broken","color":"bad","caption":"Command"}]""",
                            )
                        }
                        if (request.method != "POST") return MockResponse().setResponseCode(404)
                        when (request.path) {
                            "/v1/media/toggle" -> {
                                if (slowToggle.get()) SystemClock.sleep(2_500)
                                playing.set(!playing.get())
                            }
                            "/v1/media/next" -> {
                                if (rejectNext.get()) return MockResponse().setResponseCode(409)
                                next.incrementAndGet()
                            }
                            "/v1/media/previous" -> previous.incrementAndGet()
                            "/v1/media/volume-up" -> volumeUps.incrementAndGet()
                            "/v1/buttons/mute" -> pressed.incrementAndGet()
                            "/v1/buttons/broken" -> return MockResponse().setResponseCode(500).setBody("""{"error":"No speakers or headphones are connected."}""")
                            else -> return MockResponse().setResponseCode(404)
                        }
                        return MockResponse().setResponseCode(204)
                    }
                }
                mock.start(InetAddress.getByName("127.0.0.1"), 0)
                runBlocking {
                    app.settingsRepo.save(Settings(onboardingComplete = true, themeMode = ThemeMode.DAY))
                    app.settingsRepo.setPcPairing("https://localhost:${mock.port}|$fingerprint|$token")
                }
                ActivityScenario.launch(MainActivity::class.java).use {
                    expect("First demo track")
                    fun tapClockControl(label: String) {
                        assertTrue("Missing clock control: $label", device.wait(Until.hasObject(By.desc(label)), 8_000))
                        val control = device.findObject(By.desc(label))
                        assertTrue("Clock control is too small: $label", control.visibleBounds.height() >= 48 *
                            inst.targetContext.resources.displayMetrics.density)
                        control.click()
                    }

                    // Music is controlled from the clock.
                    tapClockControl("Next")
                    expect("Second demo track")
                    tapClockControl("Previous")
                    expect("First demo track")
                    rejectNext.set(true)
                    tapClockControl("Next")
                    expect("Command failed")
                    rejectNext.set(false)
                    tapClockControl("Next")
                    expect("Second demo track")
                    assertTrue(device.wait(Until.gone(By.text("Command failed")), 5_000))
                    tapClockControl("Previous")
                    expect("First demo track")
                    tapClockControl("Pause")
                    assertTrue(device.wait(Until.hasObject(By.desc("Play")), 8_000))
                    SystemClock.sleep(1_000)
                    // While the PC is still answering, the controls must not flicker to disabled.
                    slowToggle.set(true)
                    tapClockControl("Play")
                    assertTrue(device.wait(Until.hasObject(By.desc("Pause")), 1_500))
                    assertTrue("The PC answered too soon for this check", !playing.get())
                    for (label in listOf("Previous", "Pause", "Next")) assertTrue("$label went disabled", device.findObject(By.desc(label)).isEnabled)
                    val answered = SystemClock.uptimeMillis() + 5_000
                    while (!playing.get() && SystemClock.uptimeMillis() < answered) SystemClock.sleep(50)
                    slowToggle.set(false)
                    assertEquals(2, next.get())
                    assertEquals(2, previous.get())

                    // Tapping the clock's media opens the PC page: the same track, buttons and volume.
                    tap("First demo track")
                    expect("Mic off")
                    expect("First demo track")
                    val half = device.findObject(By.text("Mic off")).parent.visibleBounds
                    val full = device.findObject(By.text("Broken")).parent.visibleBounds
                    assertEquals("Same height", full.height(), half.height())
                    assertTrue("Half as wide: $half vs $full", half.width() < full.width() / 2 && half.width() > full.width() * 2 / 5)
                    tap("Mic off")
                    val until = SystemClock.uptimeMillis() + 5_000
                    while (pressed.get() < 1 && SystemClock.uptimeMillis() < until) SystemClock.sleep(50)
                    assertEquals(1, pressed.get())
                    tap("Broken")
                    expect("Broken did not run on the PC. No speakers or headphones are connected.")
                    tap("Mic off")
                    assertTrue(device.wait(Until.gone(By.text("Broken did not run on the PC. No speakers or headphones are connected.")), 5_000))
                    assertEquals(2, pressed.get())
                    device.findObject(By.desc("Volume up")).click()
                    val volumeBy = SystemClock.uptimeMillis() + 5_000
                    while (volumeUps.get() < 1 && SystemClock.uptimeMillis() < volumeBy) SystemClock.sleep(50)
                    assertEquals(1, volumeUps.get())
                    // The PC page sits left of the clock: swipe back to the clock.
                    device.swipe(device.displayWidth * 4 / 5, device.displayHeight / 2, device.displayWidth / 5, device.displayHeight / 2, 20)
                    expect("First demo track")
                    val requests = mock.requestCount
                    runBlocking {
                        app.settingsRepo.setPcPairing("https://localhost:${mock.port}|${"0".repeat(64)}|$token")
                    }
                    assertTrue(device.wait(Until.gone(By.desc("Pause")), 8_000))
                    expect("PC media")
                    device.swipe(device.displayWidth / 5, device.displayHeight / 2, device.displayWidth * 4 / 5, device.displayHeight / 2, 20)
                    expect("Reconnecting to your PC… Check that it's on and HomeDeck Companion is running.")
                    SystemClock.sleep(300)
                    assertEquals("A wrong pin must prevent requests reaching the PC", requests, mock.requestCount)
                }
            }
        } finally {
            runBlocking {
                app.settingsRepo.setPcPairing(originalPairing)
                app.settingsRepo.save(original)
            }
        }
    }
}