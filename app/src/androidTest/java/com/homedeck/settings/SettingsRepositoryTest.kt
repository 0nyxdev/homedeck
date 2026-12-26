package com.homedeck.settings

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsRepositoryTest {
    private val repo = SettingsRepository(InstrumentationRegistry.getInstrumentation().targetContext)

    @Before
    fun reset() = runBlocking {
        repo.clearCredentials()
        repo.save(Settings())
    }

    @Test
    fun settingsRoundTripThroughDataStore() = runBlocking {
        val saved = Settings(
            onboardingComplete = true,
            units = GlucoseUnit.MG_DL,
            haBaseUrl = "https://ha.example.test:8123",
            clock24h = false,
            clockFont = ClockFont.MONO,
            clockColorRgb = 0x112233,
            themeMode = ThemeMode.NIGHT,
            defaultPanel = Panel.GLUCOSE,
            urgentLowMgDl = 60,
            lowMgDl = 80,
            highMgDl = 200,
            staleMinutes = 30,
            alarmVolumePercent = 40,
            alarmHigh = false,
            alarmNoData = false,
        )
        repo.save(saved)
        assertEquals(saved, repo.settings.first())
    }

    @Test
    fun credentialsRoundTripEncrypted() = runBlocking {
        repo.setLluCredentials(" user@example.test ", "hunter2")
        repo.setHaToken("ha-token-value")
        assertEquals("user@example.test" to "hunter2", repo.lluCredentials())
        assertEquals("ha-token-value", repo.haToken())

        val s = Settings(haBaseUrl = "http://ha.example.test:8123")
        repo.save(s)
        repo.saveFromOutside(s.copy(clock24h = false, haBaseUrl = "http://ha.example.test:8123/"))
        assertEquals("the same server keeps its token", "ha-token-value", repo.haToken())
        repo.saveFromOutside(s.copy(haBaseUrl = "http://elsewhere.example.test"))
        assertNull("a token never follows a changed address", repo.haToken())

        repo.clearCredentials()
        assertNull(repo.lluCredentials())
        assertNull(repo.haToken())
    }
}
