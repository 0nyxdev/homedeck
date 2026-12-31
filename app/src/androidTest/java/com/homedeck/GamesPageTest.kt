package com.homedeck

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** The optional page left of the PC page: lists the PC's games, loads covers ahead of the scroll and starts a game. */
@RunWith(AndroidJUnit4::class)
class GamesPageTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private fun shown(tag: String) = runCatching { rule.onNodeWithTag(tag).assertIsDisplayed() }.isSuccess
    private fun gameShown(name: String) = runCatching { rule.onNodeWithContentDescription(name).assertIsDisplayed() }.isSuccess

    @Test
    fun listsScrollsAndStartsGames() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as HomeDeckApp
        val original = runBlocking { app.settingsRepo.settings.first() }
        val originalPairing = runBlocking { app.settingsRepo.pcPairing.first() }
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val tls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(certificate.certificate.encoded)
            .joinToString("") { "%02x".format(it) }
        val covers = ConcurrentHashMap.newKeySet<String>()
        val started = ConcurrentHashMap.newKeySet<String>()
        val jpeg = ByteArrayOutputStream().also {
            Bitmap.createBitmap(160, 240, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }.compress(Bitmap.CompressFormat.JPEG, 80, it)
        }.toByteArray()

        // Covers kept from an earlier run would not be asked for again.
        listOf("game-covers", "game-covers.json").forEach { java.io.File(app.cacheDir, it).deleteRecursively() }
        try {
            MockWebServer().use { mock ->
                mock.useHttps(tls.sslSocketFactory(), false)
                mock.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        val path = request.path.orEmpty()
                        return when {
                            path == "/v1/games" -> MockResponse().setBody(
                                (0 until 400).joinToString(",", """{"ready":true,"games":[""", "]}") {
                                    """{"id":"steam-$it","name":"Game $it","store":"Steam","cover":true}"""
                                },
                            )
                            path.endsWith("/cover") -> MockResponse().setBody(Buffer().write(jpeg)).also { covers += path }
                            request.method == "POST" && path.startsWith("/v1/games/") -> MockResponse().setResponseCode(204).also { started += path }
                            path == "/v1/settings" -> MockResponse().setBody("""{"id":0,"edits":{}}""")
                            else -> MockResponse().setResponseCode(404)
                        }
                    }
                }
                mock.start(InetAddress.getByName("127.0.0.1"), 0)
                val settings = Settings(onboardingComplete = true, gamesPage = true)
                runBlocking {
                    app.settingsRepo.save(settings)
                    app.settingsRepo.setPcPairing("https://localhost:${mock.port}/|$fingerprint|${"d".repeat(64)}")
                }
                ActivityScenario.launch(MainActivity::class.java).use {
                    rule.waitUntil(5_000) { shown("panel-clock") }
                    assertTrue("nothing is fetched before the page is opened", covers.isEmpty())
                    rule.onRoot().performTouchInput { swipeRight() }
                    rule.waitUntil(5_000) { shown("panel-pc") }
                    rule.onRoot().performTouchInput { swipeRight() }
                    rule.waitUntil(5_000) { shown("panel-games") && gameShown("Game 0") }
                    rule.waitUntil(5_000) { covers.size >= 12 }
                    assertTrue("covers in view and a few screens ahead are fetched, not ${covers.size}", covers.size < 150)

                    repeat(25) { rule.onNodeWithTag("games-grid").performTouchInput { swipeUp(durationMillis = 120) } }
                    rule.waitUntil(5_000) { gameShown("Game 399") }
                    repeat(25) { rule.onNodeWithTag("games-grid").performTouchInput { swipeDown(durationMillis = 120) } }
                    rule.waitUntil(5_000) { gameShown("Game 3") }

                    rule.onNodeWithContentDescription("Game 3").performClick()
                    rule.waitUntil(5_000) { started.isNotEmpty() }
                    assertTrue(started.toString(), started == setOf("/v1/games/steam-3"))

                    // Turned off, perhaps from the companion, while on another page: that page stays put.
                    rule.onRoot().performTouchInput { swipeLeftOnce() }
                    rule.waitUntil(5_000) { shown("panel-pc") }
                    runBlocking { app.settingsRepo.save(settings.copy(gamesPage = false)) }
                    rule.waitForIdle()
                    rule.waitUntil(5_000) { shown("panel-pc") && !shown("panel-games") }
                }
            }
        } finally {
            runBlocking {
                app.settingsRepo.save(original)
                app.settingsRepo.setPcPairing(originalPairing)
            }
        }
    }

    private fun androidx.compose.ui.test.TouchInjectionScope.swipeLeftOnce() =
        swipe(androidx.compose.ui.geometry.Offset(right * .8f, bottom * .06f), androidx.compose.ui.geometry.Offset(right * .1f, bottom * .06f), 200)
}
