package com.homedeck.settings

import com.homedeck.alarm.AlarmType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteSettingsTest {
    private val base = Settings(onboardingComplete = true, clockColorRgb = 0x12ABEF, alarmPhoneBluetooth = "AA:BB:CC:DD:EE:FF")

    private fun apply(vararg edits: Pair<String, String>) = applyRemoteEdits(base, edits.toMap())

    @Test
    fun eachPageHasItsOwnBackgroundSwitch() {
        val order = remoteFields(Settings(pageOrder = "QUICK,CLOCK"), emptyMap(), pcScreen = true).first { it.key == "pageOrder" }
        assertEquals("the automatic order, whatever is set", listOf("SCREEN", "PC", "CLOCK", "GLUCOSE", "QUICK"), order.options.map { it.value })
        assertTrue(applyRemoteEdits(Settings(), mapOf("pageOrder" to "CLOCK,NOPE")).isFailure)
        assertEquals("every switch names a page", emptySet<String>(), BACKGROUND_PAGES.keys - Page.entries.map { it.name }.toSet())
        val s = apply("backgroundHOME" to "true", "backgroundCLOCK" to "false").getOrThrow()
        assertEquals(setOf("HOME"), s.backgroundPages)
        assertEquals("true", remoteFields(s, emptyMap()).first { it.key == "backgroundHOME" }.value)
    }

    @Test
    fun weatherOnTheClockIsASwitchThatKeepsAChosenEntity() {
        val on = apply("clockWeather" to "true").getOrThrow()
        assertEquals("auto", on.haWeatherEntity)
        assertEquals("weather.home", apply("clockWeather" to "true", "haWeatherEntity" to "weather.home").getOrThrow().haWeatherEntity)
        assertEquals("weather.home", applyRemoteEdits(base.copy(haWeatherEntity = "weather.home"), mapOf("clockWeather" to "true")).getOrThrow().haWeatherEntity)
        assertEquals("", applyRemoteEdits(on, mapOf("clockWeather" to "false")).getOrThrow().haWeatherEntity)
    }

    @Test
    fun echoingEveryCurrentValueChangesNothing() {
        val fields = remoteFields(base, mapOf("AA:BB:CC:DD:EE:FF" to "Pixel"))
        assertEquals(fields.size, fields.map { it.key }.toSet().size)
        assertEquals(base, applyRemoteEdits(base, fields.associate { it.key to it.value }).getOrThrow())
        // Choices always offer the current value.
        fields.filter { it.type == "choice" }.forEach { f -> assertTrue(f.key, f.options.any { it.value == f.value }) }
        assertEquals("Pixel", fields.first { it.key == "alarmPhoneBluetooth" }.options.first { it.value == base.alarmPhoneBluetooth }.label)
    }

    @Test
    fun remoteSupportIsListedOnlyWhereItWorks() {
        assertFalse(remoteFields(base, emptyMap()).any { it.key == "remoteSupport" })
        assertEquals("true", remoteFields(base, emptyMap(), remoteSupport = true).first { it.key == "remoteSupport" }.value)
        assertEquals(false, apply("remoteSupport" to "false").getOrThrow().remoteSupport)
    }

    @Test
    fun alarmSoundsAreChosenFromTheDevicesFiles() {
        val files = listOf("Libre low.mp3")
        val field = remoteFields(base, emptyMap(), soundFiles = files).first { it.key == "alarmSoundLOW" }
        assertEquals(listOf("" to "HomeDeck beep", "Libre low.mp3" to "Libre low"), field.options.map { it.value to it.label })
        val chosen = apply("alarmSoundLOW" to "Libre low.mp3").getOrThrow()
        assertEquals(mapOf(AlarmType.LOW to "Libre low.mp3"), chosen.alarmSounds)
        // A file that has gone stays selected, and says so.
        val gone = remoteFields(chosen, emptyMap()).first { it.key == "alarmSoundLOW" }
        assertEquals("Libre low (missing, beeps)", gone.options.first { it.value == gone.value }.label)
        assertEquals(base, applyRemoteEdits(chosen, mapOf("alarmSoundLOW" to "")).getOrThrow())
        for (bad in listOf("../secret.mp3", "a/b.mp3", "a\\b.mp3", ".hidden")) assertTrue(bad, apply("alarmSoundLOW" to bad).isFailure)
    }

    @Test
    fun turningGlucoseOnWithoutALoginGoesBackToSetup() {
        val skipped = base.copy(onboardingComplete = true, glucoseEnabled = false, lluEmailPresent = false)
        fun on(s: Settings) = applyRemoteEdits(s, mapOf("glucoseEnabled" to "true")).getOrThrow()
        assertEquals(false, on(skipped).onboardingComplete)
        assertEquals(true, on(skipped.copy(lluEmailPresent = true)).onboardingComplete)
        // Already on (login deleted, say): saving other settings must not reopen setup.
        assertEquals(true, on(skipped.copy(glucoseEnabled = true)).onboardingComplete)
        // Never carried between devices: an imported file can't switch someone's alarms off.
        assertEquals(false, "glucoseEnabled" in exportSettings(skipped))
    }

    @Test
    fun numbersCarryTheLimitsTheyAreCheckedAgainst() {
        val on = base.copy(alarmPhoneBluetooth = "")
        val numbers = remoteFields(on, emptyMap()).filter { it.type == "number" }
        fun ok(key: String, value: Int) = applyRemoteEdits(on, mapOf(key to value.toString())).isSuccess
        for (f in numbers) {
            assertFalse(f.key, ok(f.key, f.min!! - 1) || ok(f.key, f.max!! + 1))
            // The two light levels also limit each other.
            if (f.key != "darkLux" && f.key != "fullLux") assertTrue(f.key, ok(f.key, f.min!!) && ok(f.key, f.max!!))
        }
        assertEquals(18, numbers.size)
    }

    @Test
    fun highAndNoDataAlarmsSwitchOffAloneAndNeverTravelInAFile() {
        val high = apply("alarmHigh" to "false").getOrThrow()
        assertEquals(base.copy(alarmHigh = false), high)
        assertEquals(base.copy(alarmNoData = false), apply("alarmNoData" to "false").getOrThrow())
        assertTrue(exportSettings(high).keys.none { it == "alarmHigh" || it == "alarmNoData" })
    }

    @Test
    fun secretsAreNeverExposed() {
        val keys = remoteFields(base, emptyMap()).map { it.key }
        assertFalse(keys.any { it.contains("token", ignoreCase = true) || it.contains("password", ignoreCase = true) })
    }

    @Test
    fun editsAreParsedAndValidated() {
        assertEquals(false, apply("clock24h" to "false").getOrThrow().clock24h)
        assertEquals(false, apply("alarmStartFull" to "false").getOrThrow().alarmStartFull)
        assertEquals(ThemeMode.NIGHT, apply("themeMode" to "NIGHT").getOrThrow().themeMode)
        assertEquals(null, apply("clockColorRgb" to "").getOrThrow().clockColorRgb)
        assertEquals(0xFF0000, apply("clockColorRgb" to "#ff0000").getOrThrow().clockColorRgb)
        assertEquals(Panel.GLUCOSE, apply("defaultPanel" to "GLUCOSE").getOrThrow().defaultPanel)
        assertEquals(0b0011111, apply("quietDays" to "1111100").getOrThrow().quietDays)
        assertTrue(apply("quietDays" to "11").isFailure)
        assertEquals(true, apply("alarmHoursMode" to "OUTSIDE_QUIET").getOrThrow().alarmQuietHours)
        // Units change first, so a threshold in the same batch is read in the new unit.
        val mgdl = apply("units" to "MG_DL", "lowMgDl" to "80").getOrThrow()
        assertEquals(80, mgdl.lowMgDl)
        assertEquals(72, apply("lowMgDl" to "4.0").getOrThrow().lowMgDl)

        for (bad in listOf(
            "nope" to "1",
            "clock24h" to "yes",
            "themeMode" to "PURPLE",
            "dayBrightnessPercent" to "0",
            "dayBrightnessPercent" to "ten",
            "lowMgDl" to "1.0",
            "highMgDl" to "2.0",
            "clockColorRgb" to "red",
            "nightDimStartHour" to "24",
            "panelClock" to "false",
            "defaultPanel" to "DECK",
            "alarmPhoneBluetooth" to "phone",
        )) assertTrue("$bad should be rejected", apply(bad).isFailure)
        assertNull(apply().exceptionOrNull())
    }
}
