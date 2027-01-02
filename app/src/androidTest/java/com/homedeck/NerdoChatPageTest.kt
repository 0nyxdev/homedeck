package com.homedeck

import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.homedeck.nerdochat.Ink
import com.homedeck.nerdochat.LINES
import com.homedeck.nerdochat.allLetters
import com.homedeck.nerdochat.paperOf
import com.homedeck.nerdochat.pixelPaint
import com.homedeck.nerdochat.status
import com.homedeck.settings.Page
import com.homedeck.settings.Settings
import com.homedeck.settings.ThemeMode
import com.homedeck.settings.pagesShown
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class NerdoChatPageTest {
    private fun ink(draw: (Ink) -> Unit) = Ink(pixelPaint(InstrumentationRegistry.getInstrumentation().targetContext)).apply(draw)

    @Test
    fun whatIsDrawnAndTypedArrives() {
        val sent = ink {
            it.tab = 40
            it.stroke(0, 0, 100, 40, 2)
            it.type("a")
            it.type("b")
        }
        assertTrue("the name stays clean", (0 until 40).all { x -> sent.bitmap.getPixel(x, 5) == 0 })
        val got = paperOf(sent.png())!!
        assertTrue("the same picture", sent.bitmap.sameAs(got))
        assertEquals(3, sent.rows())
        val after = sent.x
        assertTrue(sent.backspace() && sent.x < after)
        ink { while (it.type("W")) Unit; assertEquals(LINES - 1, it.line) }
        ink { it.write("some words that are too long for one line of it"); assertEquals(2, it.rows()) }
        for (c in allLetters()) ink { assertTrue("$c draws nothing", it.type(c) && it.rows() == 1) }
    }

    @Test
    fun theStatusSaysWhoIsHere() {
        val font = pixelPaint(InstrumentationRegistry.getInstrumentation().targetContext)
        assertEquals("Just you here", status(emptyList(), font))
        assertEquals("Ross is here", status(listOf("Ross"), font))
        assertEquals("Ross and Aaron are here", status(listOf("Ross", "Aaron"), font))
        assertEquals("9 friends here", status(List(9) { "Friend" }, font))
    }

    @Test
    fun aFriendsMessageOpensThePageAndOneGoesBack() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(inst)
        val app = inst.targetContext.applicationContext as HomeDeckApp
        val original = runBlocking { app.settingsRepo.settings.first() }
        val originalPairing = runBlocking { app.settingsRepo.pcPairing.first() }
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val tls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(certificate.certificate.encoded).joinToString("") { "%02x".format(it) }
        val token = "a".repeat(64)
        val blank = ink { }.png()
        val smile = ink {
            for (i in 0..40) {
                val at = i * Math.PI / 20
                it.stroke((110 + 24 * Math.cos(at)).toInt(), (40 + 24 * Math.sin(at)).toInt(), (110 + 24 * Math.cos(at + .16)).toInt(), (40 + 24 * Math.sin(at + .16)).toInt(), 2, rainbow = true)
            }
            it.stroke(102, 32, 102, 36, 2); it.stroke(118, 32, 118, 36, 2)
            it.stroke(100, 48, 110, 54, 2); it.stroke(110, 54, 120, 48, 2)
        }.png()
        val messages = CopyOnWriteArrayList(listOf("""{"id":"d1","from":"p2","name":"Ross","colour":8,"at":1,"png":"$blank","text":"anyone up for a game tonight?"}"""))
        val posted = AtomicInteger()
        val inRoom = AtomicBoolean()
        try {
            device.wakeUp()
            device.executeShellCommand("wm dismiss-keyguard")
            MockWebServer().use { mock ->
                mock.useHttps(tls.sslSocketFactory(), false)
                mock.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
                mock.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        val path = request.path.orEmpty()
                        return when {
                            request.getHeader("Authorization") != "Bearer $token" -> MockResponse().setResponseCode(401)
                            path == "/v1/nerdochat" -> {
                                val body = request.body.readUtf8().removePrefix("{")
                                messages += """{"id":"d${messages.size + 1}","from":"p1","name":"Matt","at":${messages.size + 1},$body"""
                                posted.incrementAndGet()
                                MockResponse().setResponseCode(204)
                            }
                            path == "/v1/nerdochat/leave" -> MockResponse().setResponseCode(204).also { inRoom.set(false) }
                            path.startsWith("/v1/nerdochat/") -> {
                                if ("/room/" in path) inRoom.set(true)
                                val rev = path.substringAfterLast('/').toInt()
                                MockResponse().setBody(
                                    """{"rev":${messages.size},"me":"p1","group":true,"people":[{"id":"p1","name":"Matt","here":${inRoom.get()},"online":true},
                                        {"id":"p2","name":"Ross","here":true,"online":true}],"messages":[${messages.drop(rev).joinToString(",")}]}""",
                                )
                            }
                            else -> MockResponse().setResponseCode(404)
                        }
                    }
                }
                mock.start(InetAddress.getByName("127.0.0.1"), 0)
                runBlocking {
                    app.settingsRepo.save(Settings(onboardingComplete = true, glucoseEnabled = false, themeMode = ThemeMode.DAY, nerdoChatPage = true, nerdoChatOpens = true, wheelPage = true, gamesPage = true, musicPage = true,
                        nightDimStartHour = 0, nightDimEndHour = 0, quietDays = 0))
                    app.settingsRepo.setPcPairing("https://localhost:${mock.port}|$fingerprint|$token")
                }
                ActivityScenario.launch(MainActivity::class.java).use {
                    SystemClock.sleep(7_000)
                    assertFalse("An old message opened the page", inRoom.get())
                    messages += """{"id":"d2","from":"p2","name":"Ross","colour":8,"at":2,"png":"$smile"}"""
                    assertTrue("The page did not open", device.wait(Until.hasObject(By.desc("Message from Ross")), 12_000))
                    assertTrue("No status", device.wait(Until.hasObject(By.desc("NerdoChat. Ross is here")), 5_000))
                    SystemClock.sleep(1_500)
                    val page = device.findObject(By.desc("Drawing paper and keyboard")).visibleBounds
                    val u = page.height() / 240f
                    fun x(v: Int) = (page.left + v * u).toInt()
                    fun y(v: Int) = (page.top + v * u).toInt()
                    device.drag(x(60), y(70), x(200), y(40), 20)
                    for ((kx, ky) in listOf(2 to 1, 7 to 1, 6 to 2)) device.click(x(37 + kx * 21), y(105 + ky * 29)) // e, i, j
                    device.drag(x(37 + 21), y(105 + 29), x(180), y(70), 30) // w, carried
                    device.click(x(12), y(4 + 7 * 29 + 14)) // the stamps
                    for ((kx, ky) in listOf(0 to 0, 2 to 0, 0 to 1, 3 to 1, 7 to 0)) device.click(x(37 + kx * 21), y(105 + ky * 29))
                    SystemClock.sleep(900)
                    val now = device.findObject(By.desc("Drawing paper and keyboard")).visibleBounds
                    assertTrue("Drawing moved the page", kotlin.math.abs(now.left - page.left) < 20) // a few pixels each minute are against burn-in
                    device.click(x(210), y(221))
                    assertTrue("It did not come back", device.wait(Until.hasObject(By.desc("Message from Matt")), 5_000))
                    assertEquals(1, posted.get())
                    // Tapping one only chooses it: what is on the paper stays until RETRIEVE.
                    device.findObjects(By.desc("Message from Ross")).last().click()
                    assertTrue("Not chosen", device.wait(Until.hasObject(By.desc("Message from Ross").checked(true)), 2_000))
                    SystemClock.sleep(2_500)
                    device.pressBack()
                    SystemClock.sleep(2_000)
                    assertFalse("Still counted as there", inRoom.get())
                    // It had been touched, so nothing waits. With the page kept closed, the next one rings.
                    val bell = By.desc("New NerdoChat message")
                    assertFalse("A bell for a message that was seen", device.hasObject(bell))
                    runBlocking { app.settingsRepo.save(app.settingsRepo.settings.first().copy(nerdoChatOpens = false)) }
                    messages += """{"id":"d${messages.size + 1}","from":"p2","name":"Ross","colour":8,"at":9,"png":"$smile"}"""
                    assertTrue("No bell", device.wait(Until.hasObject(bell), 12_000))
                    SystemClock.sleep(1_500)
                    app.pcScreen.value = true
                    SystemClock.sleep(1_000)
                    for (page in pagesShown(runBlocking { app.settingsRepo.settings.first() }, pcScreen = true) + Page.CLOCK) {
                        runBlocking { app.pageMoves.emit(PageMove(page, null)) }
                        val without = page == Page.SCREEN || page == Page.NERDOCHAT
                        assertTrue("The bell on $page", device.wait(if (without) Until.gone(bell) else Until.hasObject(bell), 3_000))
                        SystemClock.sleep(900)
                        assertEquals("The bell on $page, settled", !without, device.hasObject(bell))
                    }
                    device.findObject(bell).click()
                    assertTrue("The bell did not open the page", device.wait(Until.hasObject(By.desc("Drawing paper and keyboard")), 5_000) && device.wait(Until.gone(bell), 3_000))
                    SystemClock.sleep(1_500)
                    device.pressBack()
                    SystemClock.sleep(1_500)
                    assertFalse("The bell stayed", device.hasObject(bell))
                }
            }
        } finally {
            app.pcScreen.value = false
            runBlocking {
                app.settingsRepo.setPcPairing(originalPairing)
                app.settingsRepo.save(original)
            }
        }
    }
}
