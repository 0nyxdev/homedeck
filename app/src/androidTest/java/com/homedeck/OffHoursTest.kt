package com.homedeck

import android.app.admin.DevicePolicyManager
import android.os.PowerManager
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.homedeck.settings.Settings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime

/** Needs HomeDeck as device owner. */
@RunWith(AndroidJUnit4::class)
class OffHoursTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app = inst.targetContext.applicationContext as HomeDeckApp
    private val power = app.getSystemService(PowerManager::class.java)
    private val hour = LocalDateTime.now().hour
    private val off = Settings(onboardingComplete = true, glucoseEnabled = false, litRoomOverridesNight = false, offHours = true, offStartHour = hour, offEndHour = (hour + 2) % 24)

    private fun save(s: Settings) = runBlocking { app.settingsRepo.save(s) }

    private fun waitFor(on: Boolean, why: String) {
        repeat(100) { if (power.isInteractive == on) return else Thread.sleep(200) }
        fail(why)
    }

    private fun withClock(test: () -> Unit) {
        assumeTrue(app.getSystemService(DevicePolicyManager::class.java).isDeviceOwnerApp(app.packageName))
        val original = runBlocking { app.settingsRepo.settings.first() }
        try {
            save(off.copy(offHours = false))
            ActivityScenario.launch(MainActivity::class.java).use {
                Thread.sleep(3_000)
                assertTrue(power.isInteractive)
                test()
            }
        } finally {
            save(original)
        }
    }

    @Test
    fun theDisplayIsOffInOffHoursUntilTheyEndOrTheButtonIsPressed() = withClock {
        save(off)
        waitFor(false, "off")
        UiDevice.getInstance(inst).wakeUp()
        Thread.sleep(6_000)
        assertTrue("the button wakes it for a while", power.isInteractive)
        save(off.copy(offHours = false))
        Thread.sleep(1_000)
        save(off)
        waitFor(false, "off again")
        save(off.copy(offHours = false))
        waitFor(true, "on when the hours end")
    }

    /** Run with `-e lamp true`, and from the PC set the light to 0, then 50 and 0 again when told: `adb emu sensor set light 50`. */
    @Test
    fun aLampKeepsTheDisplayOn() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("lamp") == "true")
        withClock {
            save(off.copy(litRoomOverridesNight = true))
            waitFor(false, "off in the dark")
            Log.i("OffHoursTest", "lamp on")
            waitFor(true, "on with a lamp")
            Thread.sleep(8_000)
            assertTrue("and stays on", power.isInteractive)
            Log.i("OffHoursTest", "lamp off")
            waitFor(false, "off again in the dark")
        }
    }
}
