package com.homedeck

import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.homedeck.settings.Panel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class HomePanelTest {
    @Test
    fun verticalDragSetsBrightnessOnceAndATapStillSwitchesOff() {
        val inst = InstrumentationRegistry.getInstrumentation()
        assumeTrue("Use a test-only Echo Show emulator", InstrumentationRegistry.getArguments().getString("homePanelMock") == "true")
        val device = UiDevice.getInstance(inst)
        val app = inst.targetContext.applicationContext as HomeDeckApp
        val before = runBlocking { app.settingsRepo.settings.first() }
        val token = runBlocking { app.settingsRepo.haToken() }
        val actions = LinkedBlockingQueue<Pair<String, String>>()
        MockWebServer().use { mock ->
            mock.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/api/states/light.desk" -> MockResponse().setBody(
                        """{"state":"off","attributes":{"friendly_name":"Mock desk","supported_color_modes":["brightness"]}}""",
                    )
                    "/api/services/light/turn_on", "/api/services/light/turn_off" -> {
                        actions += request.path!! to request.body.readUtf8()
                        MockResponse().setBody("[]")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
            try {
                runBlocking {
                    app.settingsRepo.save(before.copy(
                        onboardingComplete = true,
                        glucoseEnabled = false,
                        homePage = true,
                        defaultPanel = Panel.CLOCK,
                        homeEntities = "light.desk",
                        haBaseUrl = mock.url("/").toString(),
                        kumaUrl = "",
                    ))
                    app.settingsRepo.setHaToken("synthetic")
                }
                ActivityScenario.launch(MainActivity::class.java).use {
                    assertTrue(device.wait(Until.hasObject(By.pkg("com.homedeck").depth(0)), 10_000))
                    val width = device.displayWidth
                    val height = device.displayHeight
                    assertTrue(device.swipe(width * 4 / 5, height / 2, width / 5, height / 2, 28))
                    val deadline = SystemClock.uptimeMillis() + 10_000
                    var tile = android.graphics.Rect()
                    while (SystemClock.uptimeMillis() < deadline) {
                        val title = device.findObject(By.textContains("Mock desk"))
                        val bounds = generateSequence(title) { it.parent }.firstOrNull { it.isClickable }?.visibleBounds
                        if (bounds != null && bounds.left <= width / 32 && bounds.width() > width / 6) {
                            tile = bounds
                            break
                        }
                        SystemClock.sleep(100)
                    }
                    assertTrue("Home Assistant tile did not settle on screen", !tile.isEmpty)
                    val x = tile.centerX()
                    assertTrue(device.swipe(x, tile.bottom - 15, x, tile.top + 15, 24))
                    val (path, body) = actions.poll(5, TimeUnit.SECONDS)
                        ?: error("The drag did not send a service call. Tile bounds: $tile, display: $width x $height")
                    assertEquals("/api/services/light/turn_on", path)
                    val percent = Json.parseToJsonElement(body).jsonObject.getValue("brightness_pct").jsonPrimitive.int
                    assertTrue("Partial drag should set partial brightness: $percent", percent in 1..99)
                    assertTrue(actions.isEmpty())
                    device.click(x, tile.centerY())
                    assertEquals("/api/services/light/turn_off", actions.poll(5, TimeUnit.SECONDS)?.first)
                }
            } finally {
                runBlocking {
                    app.settingsRepo.saveFromOutside(before)
                    if (token != null) app.settingsRepo.setHaToken(token)
                }
            }
        }
    }
}
