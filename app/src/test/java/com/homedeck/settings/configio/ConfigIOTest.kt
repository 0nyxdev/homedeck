package com.homedeck.settings.configio

import com.homedeck.deck.DeckAction
import com.homedeck.deck.DeckButton
import com.homedeck.settings.ClockFont
import com.homedeck.settings.GlucoseUnit
import com.homedeck.settings.Panel
import com.homedeck.settings.Settings
import com.homedeck.settings.exportJson
import com.homedeck.settings.importJson
import com.homedeck.settings.withHeadersFrom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigIOTest {
    private val button = DeckButton(id = "lamp", label = "Lamp", entityId = "light.lamp", service = "light.toggle")
    private val httpButton = DeckButton(
        id = "hook",
        label = "Hook",
        entityId = "",
        service = "x.y",
        action = DeckAction.Http(
            url = "https://example.com/hook",
            headers = mapOf("Authorization" to "Bearer SECRET-TOKEN-123"),
        ),
    )

    @Test fun roundTripKeepsSettingsAndButtons() {
        val s = Settings(
            units = GlucoseUnit.MG_DL,
            clockFont = ClockFont.SERIF,
            clockColorRgb = 0x33AAFF,
            haBaseUrl = "http://ha.local:8123",
            defaultPanel = Panel.GLUCOSE,
        )
        val out = importJson(exportJson(s, listOf(button)), Settings()).getOrThrow()
        assertEquals(s.copy(lluPatientId = "", onboardingComplete = false), out.settings)
        assertEquals(listOf(button), out.deckButtons)
    }

    @Test fun exportNeverContainsCredentialsOrTokens() {
        val s = Settings(lluPatientId = "PATIENT-XYZ", lluEmailPresent = true, onboardingComplete = true)
        val json = exportJson(s, listOf(httpButton)).lowercase()
        assertFalse(json.contains("secret-token"))
        assertFalse(json.contains("authorization"))
        assertFalse(json.contains("patient-xyz"))
        assertFalse(json.contains("patientid"))
        assertFalse(json.contains("onboarding"))
        assertFalse(json.contains("urgentlow"))
    }

    @Test fun importKeepsLocalCredentialsAndThresholds() {
        val current = Settings(lluPatientId = "LOCAL-PATIENT", urgentLowMgDl = 60, onboardingComplete = true)
        val out = importJson(exportJson(Settings(clock24h = false), emptyList()), current).getOrThrow()
        assertEquals("LOCAL-PATIENT", out.settings.lluPatientId)
        assertEquals(60, out.settings.urgentLowMgDl)
        assertTrue(out.settings.onboardingComplete)
        assertFalse(out.settings.clock24h)
    }

    @Test fun aFileNeverChangesThePhoneThatPausesAlarms() {
        val json = exportJson(Settings(alarmPhoneBluetooth = "11:22:33:44:55:66"), emptyList())
        assertFalse(json.contains("11:22:33:44:55:66"))
        val older = json.replace("\"units\"", "\"alarmPhoneBluetooth\": \"11:22:33:44:55:66\", \"units\"")
        val mine = Settings(alarmPhoneBluetooth = "AA:BB:CC:DD:EE:FF", alarmPhoneCheckSeconds = 300)
        for (file in listOf(json, older)) {
            val out = importJson(file, mine).getOrThrow().settings
            assertEquals("AA:BB:CC:DD:EE:FF" to 300, out.alarmPhoneBluetooth to out.alarmPhoneCheckSeconds)
        }
    }

    @Test fun headersComeBackOnlyForTheSameAddress() {
        val sent = importJson(exportJson(Settings(), listOf(httpButton, button)), Settings()).getOrThrow().deckButtons
        assertEquals(listOf(httpButton, button), sent.withHeadersFrom(listOf(httpButton, button)))
        val moved = sent.map { b -> (b.action as? DeckAction.Http)?.let { b.copy(action = it.copy(url = "https://elsewhere.example/hook")) } ?: b }
        assertEquals("secrets never follow a changed address", moved, moved.withHeadersFrom(listOf(httpButton, button)))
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

    @Test fun rejectsDuplicateButtonIds() {
        val json = exportJson(Settings(), listOf(button, button))
        assertTrue(importJson(json).isFailure)
    }
}
