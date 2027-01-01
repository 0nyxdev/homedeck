package com.homedeck.home

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class HomeAssistantClientTest {
    private fun request() =
        HomeAssistantClient.serviceRequest("https://ha.local:8123", "tok", "light.desk", "light.toggle", JsonObject(mapOf("brightness_pct" to JsonPrimitive(40))))

    @Test
    fun serviceRequestTargetsDomainAndService() {
        val req = request()
        assertEquals("https://ha.local:8123/api/services/light/toggle", req.url.toString())
        assertEquals("POST", req.method)
        assertEquals("Bearer tok", req.header("Authorization"))
    }

    @Test
    fun serviceBodyCarriesEntityAndData() {
        val req = request()
        assertEquals("""{"entity_id":"light.desk","brightness_pct":40}""", bodyOf(req))
    }

    @Test
    fun historyAsksForOneSensorSinceATime() {
        val url = HomeAssistantClient.historyRequest("http://ha.test:8123", "tok", "sensor.pc", 1_800_000_000_000).url
        assertEquals("/api/history/period/2027-01-15T08:00:00Z", url.encodedPath)
        assertEquals("sensor.pc", url.queryParameter("filter_entity_id"))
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
    fun autoWeatherIsTheFirstWeatherEntity() {
        val states = """[{"entity_id":"sun.sun","state":"up"},{"entity_id":"weather.b","state":"rainy"},{"entity_id":"weather.a","state":"sunny","attributes":{"temperature":4}}]"""
        assertEquals("4° Sunny", HomeAssistantClient.weatherText(HomeAssistantClient.firstWeather(states)))
        assertThrows(HomeAssistantException::class.java) { HomeAssistantClient.firstWeather("[]") }
    }

    @Test
    fun weatherReadsConditionAndTemperature() {
        assertEquals("12° Partly cloudy", HomeAssistantClient.weatherText("""{"state":"partlycloudy","attributes":{"temperature":11.6}}"""))
        assertEquals("Rain", HomeAssistantClient.weatherText("""{"state":"rainy","attributes":{}}"""))
        assertEquals("Smoky haze", HomeAssistantClient.weatherText("""{"state":"smoky-haze"}"""))
        assertThrows(HomeAssistantException::class.java) { HomeAssistantClient.weatherText("""{"state":"unavailable"}""") }
    }
}
