package com.homedeck

import android.media.AudioAttributes
import android.media.AudioManager
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.homedeck.alarm.AlarmController
import com.homedeck.alarm.AlarmType
import com.homedeck.settings.Settings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** The PC's sound plays only while the companion has it turned on, and never under an alarm. */
@RunWith(AndroidJUnit4::class)
class PcAudioTest {
    @Test
    fun playsOnlyWhenAskedAndStopsForAlarms() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as HomeDeckApp
        val manager = app.getSystemService(AudioManager::class.java)
        val original = runBlocking { app.settingsRepo.settings.first() }
        val originalPairing = runBlocking { app.settingsRepo.pcPairing.first() }
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val tls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(certificate.certificate.encoded)
            .joinToString("") { "%02x".format(it) }
        val streams = AtomicInteger()
        val on = java.util.concurrent.atomic.AtomicBoolean(false)

        fun playing() = manager.activePlaybackConfigurations.any { it.audioAttributes.usage == AudioAttributes.USAGE_MEDIA }
        fun within(ms: Long, what: String, condition: () -> Boolean) {
            val until = SystemClock.uptimeMillis() + ms
            while (!condition()) {
                assertTrue(what, SystemClock.uptimeMillis() < until)
                SystemClock.sleep(10)
            }
        }

        try {
            MockWebServer().use { mock ->
                mock.useHttps(tls.sslSocketFactory(), false)
                mock.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                        "/v1/settings" -> MockResponse().setBody("""{"id":0,"edits":{}${if (on.get()) ""","audio":true""" else ""}}""")
                        "/v1/audio" -> {
                            streams.incrementAndGet()
                            // A minute of silence, at the speed it would play.
                            MockResponse().setBody(Buffer().write(ByteArray(60 * 48_000 * 4))).throttleBody(19_200, 100, TimeUnit.MILLISECONDS)
                        }
                        else -> MockResponse().setResponseCode(404)
                    }
                }
                mock.start(InetAddress.getByName("127.0.0.1"), 0)
                runBlocking {
                    app.settingsRepo.save(Settings(onboardingComplete = true))
                    app.settingsRepo.setPcPairing("https://localhost:${mock.port}/|$fingerprint|${"c".repeat(64)}")
                }
                SystemClock.sleep(5_000)
                assertEquals("off unless the companion says so", 0, streams.get())
                assertFalse(playing())

                on.set(true)
                within(10_000, "should start playing") { playing() }

                AlarmController.test(AlarmType.LOW, volumePercent = 5)
                within(500, "an alarm should silence it at once") { !playing() }
                val before = streams.get()
                repeat(50) { // several settings syncs
                    assertTrue(AlarmController.status.value.sounding != null)
                    assertFalse("must stay silent under an alarm", playing())
                    assertEquals(before, streams.get())
                    SystemClock.sleep(100)
                }
                AlarmController.stopTest()
                within(10_000, "should come back after the alarm") { playing() }

                on.set(false)
                within(5_000, "should stop when turned off") { !playing() }
            }
        } finally {
            AlarmController.stopTest()
            runBlocking {
                app.settingsRepo.save(original)
                app.settingsRepo.setPcPairing(originalPairing)
            }
        }
    }
}
