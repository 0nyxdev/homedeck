package com.homedeck

import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.homedeck.agenda.CalendarEvent
import com.homedeck.settings.ClockBackdrop
import com.homedeck.settings.Page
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.InetAddress
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId

/** Against a PC that plans as the companion does, with one friend, Ross, who says yes to everything. */
@RunWith(AndroidJUnit4::class)
class NightPageTest {
    private val people = """{"id":"p2","name":"Ross","answer":%s}"""
    @Volatile private var night: String? = null
    @Volatile private var mine: Boolean? = null
    @Volatile private var ross: Boolean? = null

    private fun view(): String {
        val state = if (mine == false || ross == false) "off" else if (mine == true && ross == true) "on" else "asked"
        return """{"me":"p1","people":[{"id":"p1","name":"Matt","answer":$mine},${people.format(ross)}],"night":${night?.replace("STATE", state)}}"""
    }

    @Test
    fun aFriendAsksAndThenOneIsProposedHere() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(inst)
        val app = inst.targetContext.applicationContext as HomeDeckApp
        val original = runBlocking { app.settingsRepo.settings.first() }
        val originalPairing = runBlocking { app.settingsRepo.pcPairing.first() }
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val tls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(certificate.certificate.encoded).joinToString("") { "%02x".format(it) }
        val zone = ZoneId.systemDefault()
        fun at(days: Long, hour: Int) = LocalDate.now().plusDays(days).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
        val opened = mutableListOf<String>()
        File(app.filesDir, "night.json").delete()
        try {
            device.wakeUp()
            device.executeShellCommand("wm dismiss-keyguard")
            MockWebServer().use { mock ->
                mock.useHttps(tls.sslSocketFactory(), false)
                mock.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
                mock.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        val path = request.path.orEmpty()
                        when (path) {
                            "/v1/night" -> if (request.method == "POST") {
                                val asked = Regex("\\d+").find(request.body.readUtf8())!!.value
                                night = """{"id":"2-p1","at":$asked,"by":"p1","state":"STATE"}"""
                                mine = true
                                ross = null
                            }
                            "/v1/night/yes" -> mine = true
                            "/v1/night/no" -> mine = false
                            "/v1/night/cancel" -> { night = null; mine = null; ross = null }
                            "/v1/wheel" -> return MockResponse().setBody("""{"me":"p1","group":true,"people":[{"id":"p1","name":"Matt","here":true,"online":true},{"id":"p2","name":"Ross","online":true}],"slices":[{"id":"a","name":"Broforce"},{"id":"b","name":"Monaco"},{"id":"c","name":"Halo 3"}]}""")
                            else -> {
                                if (path.startsWith("/v1/night/calendar/")) { opened += path.substringAfterLast('/'); return MockResponse().setResponseCode(204) }
                                return MockResponse().setResponseCode(404)
                            }
                        }
                        return MockResponse().setBody(view())
                    }
                }
                mock.start(InetAddress.getByName("127.0.0.1"), 0)
                runBlocking {
                    app.settingsRepo.save(Settings(onboardingComplete = true, glucoseEnabled = false, themeMode = ThemeMode.DAY, wheelPage = true, clockBackdrop = ClockBackdrop.STARS,
                        nightDimStartHour = 0, nightDimEndHour = 0, quietDays = 0))
                    app.settingsRepo.setPcPairing("https://localhost:${mock.port}|$fingerprint|${"a".repeat(64)}")
                }
                val bell = By.desc("Game night news")
                ActivityScenario.launch(MainActivity::class.java).use {
                    SystemClock.sleep(3_000)
                    assertFalse("Rang for nothing", device.hasObject(bell))
                    ross = true
                    night = """{"id":"1-p2","at":${at(3, 20)},"by":"p2","state":"STATE"}"""
                    app.agenda.value = listOf(CalendarEvent("Dentist", System.currentTimeMillis() + 7_200_000, System.currentTimeMillis() + 9_000_000), CalendarEvent("Cinema", at(5, 19), at(5, 22)))
                    assertTrue("No bell", device.wait(Until.hasObject(bell), 15_000))
                    SystemClock.sleep(1_500)
                    device.findObject(bell).click()
                    assertTrue("The bell did not open it", device.wait(Until.hasObject(By.text("I'm in")), 5_000))
                    SystemClock.sleep(1_500)
                    device.findObject(By.text("I'm in")).click()
                    assertTrue("Not on", device.wait(Until.hasObject(By.text("It's on! Everyone's in.")), 5_000))
                    device.findObject(By.text("Google")).click()
                    assertTrue(device.wait(Until.hasObject(By.textStartsWith("Opened on your PC")), 5_000))
                    assertEquals(listOf("google"), opened)
                    SystemClock.sleep(1_500)
                    device.pressBack()
                    assertTrue("Not on the clock", device.wait(Until.hasObject(By.textStartsWith("Game night ")), 5_000))
                    SystemClock.sleep(1_500)
                    assertFalse("It was seen", device.hasObject(bell))

                    runBlocking { app.pageMoves.emit(PageMove(Page.WHEEL, null)) }
                    val button = By.textStartsWith("Game night ").hasAncestor(By.res("panel-wheel"))
                    SystemClock.sleep(2_500)
                    (device.findObject(button) ?: device.findObjects(By.textStartsWith("Game night ")).last()).click()
                    assertTrue(device.wait(Until.hasObject(By.text("Another time")), 5_000))
                    device.findObject(By.text("Another time")).click()
                    assertTrue(device.wait(Until.hasObject(By.text("Ask everyone")), 5_000))
                    val cinema = LocalDate.now().plusDays(5).format(java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM", java.util.Locale.UK)) + ", busy"
                    device.findObject(By.desc(cinema)).click()
                    assertTrue("No warning", device.wait(Until.hasObject(By.textStartsWith("You have Cinema")), 3_000))
                    SystemClock.sleep(1_500)
                    device.findObject(By.desc("Later")).click()
                    device.findObject(By.text("Ask everyone")).click()
                    assertTrue("Not asked", device.wait(Until.hasObject(By.text("You asked. Waiting for Ross.")), 5_000))
                    assertTrue(night!!.contains("${at(5, 20) + 30 * 60_000}"))
                    ross = false
                    assertTrue("Ross can't", device.wait(Until.hasObject(By.textStartsWith("Ross can't make it")), 5_000))
                    SystemClock.sleep(1_500)
                    device.findObject(By.text("Call it off")).click()
                    SystemClock.sleep(1_000)
                    device.findObjects(By.text("Call it off")).last().click()
                    assertTrue("Still planned", device.wait(Until.hasObject(By.text("When's game night?")), 5_000))
                }
            }
        } finally {
            runBlocking {
                app.settingsRepo.setPcPairing(originalPairing)
                app.settingsRepo.save(original)
            }
            File(app.filesDir, "night.json").delete()
        }
    }
}
