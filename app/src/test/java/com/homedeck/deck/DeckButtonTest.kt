package com.homedeck.deck

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class DeckButtonTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun jsonRoundTripKeepsAllFields() {
        val buttons = listOf(
            DeckButton("1", "Desk", "lamp", "light.desk", "light.toggle"),
            DeckButton(
                "2", "Warm", "", "light.bed", "light.turn_on",
                data = JsonObject(mapOf("brightness_pct" to JsonPrimitive(30)))
            ),
        )
        val text = json.encodeToString(ListSerializer(DeckButton.serializer()), buttons)
        val back = json.decodeFromString(ListSerializer(DeckButton.serializer()), text)
        assertEquals(buttons, back)
    }

    @Test
    fun colourDefaultsToThemeWhenMissingFromSavedJson() {
        // Buttons saved before the colour field existed must still decode, with the theme colour.
        val text = """[{"id":"1","label":"A","entityId":"switch.x","service":"switch.toggle"}]"""
        val back = json.decodeFromString(ListSerializer(DeckButton.serializer()), text)
        assertEquals("", back.single().color)
    }

    @Test
    fun colourRoundTrips() {
        val button = DeckButton("1", "A", entityId = "switch.x", service = "switch.toggle", color = "#E53935")
        val text = json.encodeToString(ListSerializer(DeckButton.serializer()), listOf(button))
        assertEquals("#E53935", json.decodeFromString(ListSerializer(DeckButton.serializer()), text).single().color)
    }

    @Test
    fun unknownFieldsAreIgnored() {
        val text = """[{"id":"1","label":"A","entityId":"switch.x","service":"switch.toggle","extra":true}]"""
        val back = json.decodeFromString(ListSerializer(DeckButton.serializer()), text)
        assertEquals("switch.toggle", back.single().service)
    }

    @Test
    fun splitServiceSplitsDomainAndName() {
        assertEquals("light" to "toggle", splitService("light.toggle"))
        assertEquals("script" to "turn_on", splitService("script.turn_on"))
    }

    @Test
    fun splitServiceRejectsMalformed() {
        assertThrows(IllegalArgumentException::class.java) { splitService("toggle") }
        assertThrows(IllegalArgumentException::class.java) { splitService("a.b.c") }
        assertThrows(IllegalArgumentException::class.java) { splitService(".toggle") }
    }

    @Test
    fun legacyButtonWithoutActionResolvesToHaService() {
        val text = """[{"id":"1","label":"A","entityId":"light.x","service":"light.toggle","data":{"brightness_pct":5}}]"""
        val back = json.decodeFromString(ListSerializer(DeckButton.serializer()), text).single()
        assertNull(back.action)
        assertFalse(back.confirm)
        assertEquals(
            DeckAction.HaService("light.x", "light.toggle", JsonObject(mapOf("brightness_pct" to JsonPrimitive(5)))),
            back.resolvedAction,
        )
    }

    @Test
    fun typedActionsRoundTrip() {
        val buttons = listOf(
            DeckButton("1", "Scene", entityId = "", service = "", action = DeckAction.HaService("scene.movie", "scene.turn_on")),
            DeckButton("2", "Toggle", entityId = "", service = "", action = DeckAction.HaToggle("switch.fan")),
            DeckButton(
                "3", "Hook", entityId = "", service = "", confirm = true,
                action = DeckAction.Http("https://x.local/hook", HttpMethod.PUT, mapOf("X-Key" to "s"), "{}", 3, 202),
            ),
            DeckButton("4", "Wake", entityId = "", service = "", action = DeckAction.WakeOnLan("AA:BB:CC:DD:EE:FF")),
            DeckButton("5", "Night", entityId = "", service = "", action = DeckAction.NightMode(true)),
        )
        val text = json.encodeToString(ListSerializer(DeckButton.serializer()), buttons)
        assertEquals(buttons, json.decodeFromString(ListSerializer(DeckButton.serializer()), text))
    }

    @Test
    fun httpActionToStringHidesHeaderValues() {
        val action = DeckAction.Http("https://x.local", headers = mapOf("Authorization" to "Bearer secret"))
        assertFalse(action.toString().contains("secret"))
        assertTrue(action.toString().contains("Authorization"))
    }
}
