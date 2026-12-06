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
import java.net.InetAddress
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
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

@RunWith(AndroidJUnit4::class)
class PcSpotifyScreenTest {
    @Test
    fun clockAndSpotifyScreenControlThePairedPcSession() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(inst)
        val app = inst.targetContext.applicationContext as HomeDeckApp
        val original = runBlocking { app.settingsRepo.settings.first() }
        val originalPairing = runBlocking { app.settingsRepo.pcSpotifyPairing.first() }
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val tls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(certificate.certificate.encoded)
            .joinToString("") { "%02x".format(it) }
        val token = "a".repeat(64)
        val playing = AtomicBoolean(true)
        val next = AtomicInteger()
        val previous = AtomicInteger()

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
                mock.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        if (request.getHeader("Authorization") != "Bearer $token") {
                            return MockResponse().setResponseCode(401)
                        }
                        if (request.method == "GET" && request.path == "/v1/spotify") {
                            val track = if (next.get() > previous.get()) "Second demo track" else "First demo track"
                            return MockResponse().setBody(
                                """{"available":true,"title":"$track","artist":"Demo artist","playing":${playing.get()},"canToggle":true,"canPrevious":true,"canNext":true}""",
                            )
                        }
                        if (request.method != "POST") return MockResponse().setResponseCode(404)
                        when (request.path) {
                            "/v1/spotify/toggle" -> playing.set(!playing.get())
                            "/v1/spotify/next" -> next.incrementAndGet()
                            "/v1/spotify/previous" -> previous.incrementAndGet()
                            else -> return MockResponse().setResponseCode(404)
                        }
                        return MockResponse().setResponseCode(204)
                    }
                }
                mock.start(InetAddress.getByName("127.0.0.1"), 0)
                runBlocking {
                    app.settingsRepo.save(Settings(onboardingComplete = true, themeMode = ThemeMode.DAY))
                    app.settingsRepo.setPcSpotifyPairing("https://localhost:${mock.port}|$fingerprint|$token")
                }
                ActivityScenario.launch(MainActivity::class.java).use {
                    expect("First demo track")
                    tap("Pause")
                    expect("Play")
                    tap("Spotify")
                    expect("Spotify on PC")
                    expect("Demo artist")
                    tap("Next")
                    expect("Second demo track")
                    tap("Previous")
                    expect("First demo track")
                    tap("Play")
                    expect("Pause")
                    assertEquals(1, next.get())
                    assertEquals(1, previous.get())
                    tap("Back")
                    expect("Spotify")
                    val requests = mock.requestCount
                    runBlocking {
                        app.settingsRepo.setPcSpotifyPairing("https://localhost:${mock.port}|${"0".repeat(64)}|$token")
                    }
                    assertTrue(device.wait(Until.gone(By.text("Pause")), 8_000))
                    tap("Spotify")
                    expect("PC unavailable. Check that the companion is running and the pairing code is current.")
                    SystemClock.sleep(300)
                    assertEquals("A wrong pin must prevent requests reaching the PC", requests, mock.requestCount)
                }
            }
        } finally {
            runBlocking {
                app.settingsRepo.setPcSpotifyPairing(originalPairing)
                app.settingsRepo.save(original)
            }
        }
    }
}