package com.homedeck.ui.deck

import com.homedeck.deck.ActionException
import com.homedeck.deck.DeckAction
import com.homedeck.deck.DeckButton
import com.homedeck.deck.HttpMethod
import com.homedeck.deck.HomeAssistantException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeckLogicTest {
    @Test fun colourArgbParsesHexAndRejectsOthers() {
        assertEquals(0xFFE53935L, colorArgb("#E53935"))
        assertNull(colorArgb(""))
        assertNull(colorArgb("E53935"))
        assertNull(colorArgb("#E5393"))
    }

    @Test fun pageCountIncludesAddTile() {
        assertEquals(1, pageCount(0, 8))
        assertEquals(1, pageCount(7, 8))
        assertEquals(2, pageCount(8, 8))
        assertEquals(3, pageCount(16, 8))
    }

    @Test fun movedSwapsAndIgnoresOutOfRange() {
        val list = listOf("a", "b", "c")
        assertEquals(listOf("b", "a", "c"), list.moved(1, -1))
        assertEquals(listOf("a", "c", "b"), list.moved(1, 1))
        assertEquals(list, list.moved(0, -1))
        assertEquals(list, list.moved(2, 1))
    }

    @Test fun tileStateUnavailableWins() {
        assertEquals(TileState.Unavailable, tileState(true, unavailable = true))
        assertEquals(TileState.On, tileState(true, unavailable = false))
        assertEquals(TileState.Off, tileState(false, unavailable = false))
        assertEquals(TileState.Unknown, tileState(null, unavailable = false))
    }

    @Test fun pressFeedbackMapsOfflineSeparately() {
        assertEquals(PressFeedback.OK, pressFeedbackOf(Result.success(Unit)))
        assertEquals(PressFeedback.FAILED, pressFeedbackOf(Result.failure(ActionException("bad"))))
        assertEquals(PressFeedback.OFFLINE, pressFeedbackOf(Result.failure(ActionException("down", offline = true))))
        assertEquals(PressFeedback.OFFLINE, pressFeedbackOf(Result.failure(HomeAssistantException("down", offline = true))))
    }

    @Test fun draftRoundTripsEveryActionKind() {
        val actions = listOf(
            DeckAction.HaService("light.desk", "light.turn_on", null),
            DeckAction.HaToggle("switch.fan"),
            DeckAction.Http("https://x.test/a", HttpMethod.PUT, mapOf("Auth" to "t"), "{}", 7, 204),
            DeckAction.Webhook("https://x.test/hook", "hi"),
            DeckAction.WakeOnLan("AA:BB:CC:DD:EE:FF", "pc", "192.168.1.255", 7),
            DeckAction.LaunchApp("com.example.app"),
            DeckAction.OpenUrl("https://example.com"),
            DeckAction.Brightness(40),
            DeckAction.MediaVolume(20),
            DeckAction.NightMode(true),
            DeckAction.OpenPanel("clock"),
            DeckAction.OpenPage(2),
        )
        for (a in actions) {
            assertEquals(a, ActionDraft.from(a).toAction())
        }
    }

    @Test fun invalidDraftsGiveNull() {
        assertNull(ActionDraft(kind = ActionKind.HA_SERVICE, entityId = "light.x", service = "lightturnon").toAction())
        assertNull(ActionDraft(kind = ActionKind.HA_SERVICE, entityId = "light.x", service = "light.on", data = "[1]").toAction())
        assertNull(ActionDraft(kind = ActionKind.HA_TOGGLE).toAction())
        assertNull(ActionDraft(kind = ActionKind.HTTP, url = "ftp://x", timeout = "5").toAction())
        assertNull(ActionDraft(kind = ActionKind.HTTP, url = "https://x", timeout = "61").toAction())
        assertNull(ActionDraft(kind = ActionKind.HTTP, url = "https://x", timeout = "5", headers = "NoColon").toAction())
        assertNull(ActionDraft(kind = ActionKind.WAKE_ON_LAN, mac = "nope", port = "9").toAction())
        assertNull(ActionDraft(kind = ActionKind.LAUNCH_APP, packageName = "single").toAction())
        assertNull(ActionDraft(kind = ActionKind.BRIGHTNESS, percent = "101").toAction())
        assertNull(ActionDraft(kind = ActionKind.OPEN_PAGE, page = "-1").toAction())
    }

    @Test fun parseHeadersSplitsOnFirstColon() {
        assertEquals(mapOf("Authorization" to "Bearer a:b"), parseHeaders("Authorization: Bearer a:b"))
        assertEquals(emptyMap<String, String>(), parseHeaders("  \n "))
        assertNull(parseHeaders(": value"))
    }

    @Test fun buttonWithActionKeepsStateBindingForToggles() {
        val base = DeckButton(id = "1", label = "Fan", entityId = "", service = "")
        val toggled = buttonWithAction(base, DeckAction.HaToggle("switch.fan"))
        assertEquals("switch.fan", toggled.entityId)
        assertEquals("", toggled.service)
        val web = buttonWithAction(toggled, DeckAction.OpenUrl("https://example.com"))
        assertEquals("", web.entityId)
        assertTrue(web.resolvedAction is DeckAction.OpenUrl)
    }

    @Test fun iconNamesAllResolve() {
        assertFalse(iconNames.any { iconFor(it) == null })
        assertNull(iconFor(""))
    }
}
