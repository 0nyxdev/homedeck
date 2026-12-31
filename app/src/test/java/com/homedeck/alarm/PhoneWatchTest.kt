package com.homedeck.alarm

import android.content.Context
import com.homedeck.settings.Settings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PhoneWatchTest {
    private val app = RuntimeEnvironment.getApplication()
    private val stored = app.getSharedPreferences("phone_presence", Context.MODE_PRIVATE)
    private val settings = MutableStateFlow(Settings(alarmPhoneBluetooth = PHONE, alarmPhoneCheckSeconds = 60))
    private var here = true
    private var bluetooth = true
    private val asked = mutableListOf<String>()

    private fun TestScope.watch() = PhoneWatch(app, settings, { currentTime }, { bluetooth }) { asked += it; here }

    @Test
    fun awayOnTheSecondMissedCheckAndBackOnTheFirstAnswer() = runTest {
        val phone = watch().apply { start(backgroundScope) }
        assertFalse("not known yet", phone.answered.value)
        runCurrent()
        assertTrue(phone.answered.value)
        here = false
        advanceTimeBy(60_001)
        assertFalse("one can be missed", phone.away.value)
        advanceTimeBy(60_000)
        assertTrue(phone.away.value)
        assertEquals(0L, phone.lastSeen.value)
        assertEquals(PHONE, stored.getString("away", null))
        here = true
        advanceTimeBy(60_000)
        assertFalse(phone.away.value)
        assertEquals(180_000L, phone.lastSeen.value)
        assertFalse(stored.contains("away"))
        assertEquals("only on the interval", 4, asked.size)
    }

    @Test
    fun aPhoneAwayBeforeARestartIsAwayAtOnceAndAskedOnceBluetoothIsUp() = runTest {
        stored.edit().putString("away", PHONE).commit()
        bluetooth = false
        here = false
        val phone = watch().apply { start(backgroundScope) }
        assertTrue("before anything else has run", phone.away.value)
        advanceTimeBy(20_000)
        assertEquals(emptyList<String>(), asked)
        bluetooth = true
        advanceTimeBy(1_001)
        assertEquals(listOf(PHONE), asked)
        assertTrue("already away: one more miss doesn't bring it back", phone.away.value)
    }

    @Test
    fun anotherPhoneStartsAfreshAndNoPhoneIsNeverAway() = runTest {
        stored.edit().putString("away", PHONE).commit()
        here = false
        val phone = watch().apply { start(backgroundScope) }
        runCurrent()
        settings.value = settings.value.copy(alarmPhoneBluetooth = "00:11:22:33:44:66")
        runCurrent()
        assertFalse(phone.away.value)
        assertFalse(stored.contains("away"))
        settings.value = settings.value.copy(glucoseEnabled = false)
        advanceTimeBy(600_000)
        assertFalse(phone.away.value)
        assertEquals("nobody asked with glucose off", 2, asked.size)
    }

    private companion object {
        const val PHONE = "00:11:22:33:44:55"
    }
}
