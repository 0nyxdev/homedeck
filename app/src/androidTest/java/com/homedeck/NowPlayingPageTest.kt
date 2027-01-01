package com.homedeck

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.homedeck.media.LEVEL_BARS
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
import okio.Buffer
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sin

@RunWith(AndroidJUnit4::class)
class NowPlayingPageTest {
    @Test
    fun musicOpensItsPageWithBarsAndControls() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(inst)
        val app = inst.targetContext.applicationContext as HomeDeckApp
        val original = runBlocking { app.settingsRepo.settings.first() }
        val originalPairing = runBlocking { app.settingsRepo.pcPairing.first() }
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val tls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(certificate.certificate.encoded).joinToString("") { "%02x".format(it) }
        val token = "a".repeat(64)
        val playing = AtomicBoolean(false)
        val listeners = AtomicInteger()
        val cover = Buffer().apply {
            val bitmap = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
            Canvas(bitmap).drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 400f, 400f, 0xFF0B6E8F.toInt(), 0xFFE0457B.toInt(), Shader.TileMode.CLAMP) })
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, outputStream())
        }
        // Twenty seconds of bars, at the companion's pace.
        val bars = Buffer().apply {
            repeat(500) { n -> repeat(LEVEL_BARS) { b -> writeByte((110 + 100 * sin(n / 5.0 + b / 2.0)).toInt()) } }
        }
        try {
            device.wakeUp()
            device.executeShellCommand("wm dismiss-keyguard")
            MockWebServer().use { mock ->
                mock.useHttps(tls.sslSocketFactory(), false)
                mock.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
                mock.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse = when {
                        request.getHeader("Authorization") != "Bearer $token" -> MockResponse().setResponseCode(401)
                        request.path == "/v1/media" -> MockResponse().setBody(
                            """{"available":true,"source":"Spotify","title":"A demo song","artist":"Demo artist","playing":${playing.get()},"canToggle":true,
                                "canPrevious":true,"canNext":true,"artId":"a1","positionMs":83000,"durationMs":219000}""",
                        )
                        request.path == "/v1/media/art" -> MockResponse().setBody(cover.clone())
                        request.path == "/v1/media/levels" -> {
                            listeners.incrementAndGet()
                            MockResponse().setBody(bars.clone()).throttleBody(LEVEL_BARS.toLong(), 40, TimeUnit.MILLISECONDS)
                        }
                        request.path == "/v1/buttons" -> MockResponse().setBody("[]")
                        request.path == "/v1/media/toggle" -> MockResponse().setResponseCode(204).also { playing.set(!playing.get()) }
                        else -> MockResponse().setResponseCode(404)
                    }
                }
                mock.start(InetAddress.getByName("127.0.0.1"), 0)
                runBlocking {
                    app.settingsRepo.save(Settings(onboardingComplete = true, glucoseEnabled = false, themeMode = ThemeMode.DAY, musicPage = true))
                    app.settingsRepo.setPcPairing("https://localhost:${mock.port}|$fingerprint|$token")
                }
                ActivityScenario.launch(MainActivity::class.java).use {
                    assertTrue(device.wait(Until.hasObject(By.text("A demo song")), 10_000))
                    SystemClock.sleep(13_000) // a real pause, as opposed to the gap between two songs
                    assertTrue("Nothing opens while the music is paused", !device.hasObject(By.text("3:39")) && listeners.get() == 0)
                    playing.set(true)
                    assertTrue("The page did not open", device.wait(Until.hasObject(By.text("3:39")), 8_000))
                    SystemClock.sleep(3_000)
                    assertTrue("No bars", listeners.get() == 1)
                    // Pausing stops the bars; the page stays for now.
                    device.findObject(By.desc("Pause")).click()
                    assertTrue(device.wait(Until.hasObject(By.desc("Play")), 5_000))
                    assertTrue(device.hasObject(By.text("3:39")))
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
