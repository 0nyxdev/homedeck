package com.homedeck.deck

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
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
}
