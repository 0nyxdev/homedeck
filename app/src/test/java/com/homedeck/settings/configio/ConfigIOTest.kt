package com.homedeck.settings.configio

import com.homedeck.settings.ClockFont
import com.homedeck.settings.GlucoseUnit
import com.homedeck.settings.Panel
import com.homedeck.settings.Settings
import com.homedeck.settings.exportJson
import com.homedeck.settings.importJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigIOTest {
    @Test fun roundTripKeepsSettings() {
        val s = Settings(
            units = GlucoseUnit.MG_DL,
            clockFont = ClockFont.SERIF,
            clockColorRgb = 0x33AAFF,
            haBaseUrl = "http://ha.local:8123",
            defaultPanel = Panel.GLUCOSE,
        )
        val out = importJson(exportJson(s), Settings()).getOrThrow()
        assertEquals(s.copy(lluPatientId = "", onboardingComplete = false), out)
    }

    @Test fun exportNeverContainsCredentialsOrTokens() {
        val s = Settings(lluPatientId = "PATIENT-XYZ", lluEmailPresent = true, onboardingComplete = true)
        val json = exportJson(s).lowercase()
        assertFalse(json.contains("patient-xyz"))
        assertFalse(json.contains("patientid"))
        assertFalse(json.contains("onboarding"))
        assertFalse(json.contains("urgentlow"))
    }

    @Test fun importKeepsLocalCredentialsAndThresholds() {
        val current = Settings(lluPatientId = "LOCAL-PATIENT", urgentLowMgDl = 60, onboardingComplete = true)
        val out = importJson(exportJson(Settings(clock24h = false)), current).getOrThrow()
        assertEquals("LOCAL-PATIENT", out.lluPatientId)
        assertEquals(60, out.urgentLowMgDl)
        assertTrue(out.onboardingComplete)
        assertFalse(out.clock24h)
    }

    @Test fun aFileNeverChangesThePhoneThatPausesAlarms() {
        val json = exportJson(Settings(alarmPhoneBluetooth = "11:22:33:44:55:66"))
        assertFalse(json.contains("11:22:33:44:55:66"))
        val older = json.replace("\"units\"", "\"alarmPhoneBluetooth\": \"11:22:33:44:55:66\", \"units\"")
        val mine = Settings(alarmPhoneBluetooth = "AA:BB:CC:DD:EE:FF", alarmPhoneCheckSeconds = 300)
        for (file in listOf(json, older)) {
            val out = importJson(file, mine).getOrThrow()
            assertEquals("AA:BB:CC:DD:EE:FF" to 300, out.alarmPhoneBluetooth to out.alarmPhoneCheckSeconds)
        }
    }

    @Test fun olderFilesWithDeckButtonsStillImport() {
        val older = """{"format":"homedeck-config","version":1,"settings":{"clock24h":false},"deckButtons":[{"id":"lamp","label":"Lamp"}]}"""
        assertFalse(importJson(older).getOrThrow().clock24h)
    }

    @Test fun rejectsMissingOrUnknownVersion() {
        assertTrue(importJson("""{"settings":{}}""").isFailure)
        assertTrue(importJson("""{"version":2,"settings":{}}""").isFailure)
        assertTrue(importJson("""{"version":0,"settings":{}}""").isFailure)
    }

    @Test fun rejectsNonJsonWithPlainMessage() {
        val error = importJson("not json at all").exceptionOrNull()
        assertEquals("Not a valid HomeDeck configuration file", error?.message)
    }

    @Test fun rejectsInvalidValuesWithoutPartialResult() {
        assertTrue(importJson("""{"version":1,"settings":{"defaultPanel":"NOPE"}}""").isFailure)
        assertTrue(importJson("""{"version":1,"settings":{"clockColorRgb":99999999}}""").isFailure)
    }
}
