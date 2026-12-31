package com.homedeck.media

import android.app.Application
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** The PC's screen on simulated Android, from a PC whose picture changes each time it is asked for. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [30], qualifiers = "w960dp-h480dp-land-mdpi")
class MonitorPageTest {
    init {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    }

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun picture(width: Int, height: Int) = ByteArrayOutputStream().also {
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }.compress(Bitmap.CompressFormat.JPEG, 82, it)
    }.toByteArray()

    private fun shown() = rule.onAllNodesWithContentDescription("PC screen").fetchSemanticsNodes().isNotEmpty()

    @Test
    fun videoConfigUsesOnlyTheParameterSetsWithNormalizedStartCodes() {
        val accessUnit = byteArrayOf(0, 0, 0, 1, 103, 42, 0, 0, 1, 104, 43, 0, 0, 0, 1, 101, 44)
        val (sps, pps) = avcParameterSets(accessUnit)
        assertArrayEquals(byteArrayOf(0, 0, 0, 1, 103, 42), sps)
        assertArrayEquals(byteArrayOf(0, 0, 0, 1, 104, 43), pps)
    }

    @Test
    fun keptPictureStaysButRequestsPauseWhileThePageIsHidden() {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(certificate.certificate.encoded).joinToString("") { "%02x".format(it) }
        val asked = AtomicInteger()
        // Later ones are bigger, as after changing from an extra screen to a copy of the main one, so no old bitmap fits.
        val (small, big) = picture(320, 160) to picture(853, 480)
        MockWebServer().use { pc ->
            pc.useHttps(HandshakeCertificates.Builder().heldCertificate(certificate).build().sslSocketFactory(), false)
            pc.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val n = asked.incrementAndGet()
                    return MockResponse().setBody(okio.Buffer().writeLong(n.toLong()).write(if (n < 10) small else big))
                }
            }
            pc.start()
            var onPage by mutableStateOf(true)
            var live = false
            val keep = MutableStateFlow(true)
            rule.setContent { MonitorPage("https://localhost:${pc.port}/|$fingerprint|${"d".repeat(64)}", { onPage }, keep) { live = it } }
            rule.waitUntil(20_000) { asked.get() > 30 && shown() && live }

            onPage = false
            rule.waitUntil(5_000) { !live }
            assertTrue("kept, so it is there when the page comes back", shown())
            while (pc.takeRequest(0, TimeUnit.MILLISECONDS) != null) {
                // Drain requests made while the page was visible.
            }
            assertEquals("no picture requests while kept and hidden", null, pc.takeRequest(500, TimeUnit.MILLISECONDS))

            onPage = true
            rule.waitUntil(5_000) { shown() && live }

            onPage = false
            rule.waitUntil(5_000) { !live }
            keep.value = false
            rule.waitUntil(5_000) { !shown() }
            assertFalse(live)

            onPage = true
            rule.waitUntil(5_000) { shown() && live }
        }
    }
}
