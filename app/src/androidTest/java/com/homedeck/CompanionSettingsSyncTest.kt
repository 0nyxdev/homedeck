package com.homedeck

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.homedeck.settings.Settings
import java.net.InetAddress
import java.security.MessageDigest
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The Show reports its settings to a paired companion, applies the edits it gets back and acknowledges them. */
@RunWith(AndroidJUnit4::class)
class CompanionSettingsSyncTest {
    @Test
    fun appliesCompanionEditsAndReportsTheOutcome() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as HomeDeckApp
        val original = runBlocking { app.settingsRepo.settings.first() }
        val originalPairing = runBlocking { app.settingsRepo.pcSpotifyPairing.first() }
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val tls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(certificate.certificate.encoded)
            .joinToString("") { "%02x".format(it) }
        val token = "b".repeat(64)
        val reports = LinkedBlockingQueue<String>()
        val reply = java.util.concurrent.atomic.AtomicReference("""{"id":0,"edits":{}}""")

        fun nextReport(applied: Long): Map<String, *> {
            val until = SystemClock.uptimeMillis() + 15_000
            while (SystemClock.uptimeMillis() < until) {
                val body = reports.poll(1, TimeUnit.SECONDS) ?: continue
                val report = Json.parseToJsonElement(body).jsonObject
                if ((report["applied"]?.jsonPrimitive?.long ?: 0L) == applied) {
                    return mapOf("error" to report["error"]?.jsonPrimitive?.content, "fields" to report["fields"]!!.jsonArray)
                }
            }
            throw AssertionError("No report acknowledging $applied")
        }

        try {
            MockWebServer().use { mock ->
                mock.useHttps(tls.sslSocketFactory(), false)
                mock.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        if (request.getHeader("Authorization") != "Bearer $token") return MockResponse().setResponseCode(401)
                        if (request.method != "POST" || request.path != "/v1/settings") return MockResponse().setResponseCode(404)
                        reports.add(request.body.readUtf8())
                        return MockResponse().setBody(reply.get())
                    }
                }
                mock.start(InetAddress.getByName("127.0.0.1"), 0)
                runBlocking {
                    app.settingsRepo.save(Settings(onboardingComplete = true, clock24h = true, dayBrightnessPercent = 80))
                    app.settingsRepo.setPcSpotifyPairing("https://localhost:${mock.port}/|$fingerprint|$token")
                }

                val first = nextReport(0)
                val fields = first["fields"] as kotlinx.serialization.json.JsonArray
                assertTrue(fields.any { it.jsonObject["key"]!!.jsonPrimitive.content == "clock24h" })
                assertTrue("No secret may be reported", fields.none { "token" in it.toString().lowercase() })

                reply.set("""{"id":7,"edits":{"clock24h":"false","dayBrightnessPercent":"55"}}""")
                assertEquals("", nextReport(7)["error"])
                val saved = runBlocking { app.settingsRepo.settings.first() }
                assertEquals(false, saved.clock24h)
                assertEquals(55, saved.dayBrightnessPercent)

                // Invalid edits are refused whole and the reason goes back to the companion.
                reply.set("""{"id":8,"edits":{"clock24h":"true","dayBrightnessPercent":"0"}}""")
                assertNotNull((nextReport(8)["error"] as String).takeIf { it.contains("Brightness") })
                assertEquals(false, runBlocking { app.settingsRepo.settings.first() }.clock24h)
            }
        } finally {
            runBlocking {
                app.settingsRepo.setPcSpotifyPairing(originalPairing)
                app.settingsRepo.save(original)
            }
        }
    }
}
