package com.homedeck.deck

import okio.Buffer
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class HomeAssistantClientTest {
    private val button = DeckButton(
        id = "1", label = "Desk", entityId = "light.desk", service = "light.toggle",
        data = JsonObject(mapOf("brightness_pct" to JsonPrimitive(40))),
    )

    @Test
    fun serviceRequestTargetsDomainAndService() {
        val req = HomeAssistantClient.serviceRequest("https://ha.local:8123", "tok", button)
        assertEquals("https://ha.local:8123/api/services/light/toggle", req.url.toString())
        assertEquals("POST", req.method)
        assertEquals("Bearer tok", req.header("Authorization"))
    }

    @Test
    fun serviceBodyCarriesEntityAndData() {
        val req = HomeAssistantClient.serviceRequest("https://ha.local:8123", "tok", button)
        assertEquals("""{"entity_id":"light.desk","brightness_pct":40}""", bodyOf(req))
    }

    @Test
    fun trailingSlashInBaseUrlIsNormalised() {
        val req = HomeAssistantClient.stateRequest("http://192.168.1.5:8123/", "tok", "light.desk")
        assertEquals("http://192.168.1.5:8123/api/states/light.desk", req.url.toString())
        assertEquals("GET", req.method)
        assertNull(req.body)
    }

    @Test
    fun invalidBaseUrlIsRejected() {
        assertThrows(HomeAssistantException::class.java) {
            HomeAssistantClient.stateRequest("not a url", "tok", "light.desk")
        }
    }

    private fun bodyOf(req: Request): String {
        val buf = Buffer()
        req.body!!.writeTo(buf)
        return buf.readUtf8()
    }

    @Test
    fun weatherReadsConditionAndTemperature() {
        assertEquals("12° Partly cloudy", HomeAssistantClient.weatherText("""{"state":"partlycloudy","attributes":{"temperature":11.6}}"""))
        assertEquals("Rain", HomeAssistantClient.weatherText("""{"state":"rainy","attributes":{}}"""))
        assertEquals("Smoky haze", HomeAssistantClient.weatherText("""{"state":"smoky-haze"}"""))
        assertThrows(HomeAssistantException::class.java) { HomeAssistantClient.weatherText("""{"state":"unavailable"}""") }
    }
}
