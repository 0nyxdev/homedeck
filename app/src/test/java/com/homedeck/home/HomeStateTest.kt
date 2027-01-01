package com.homedeck.home

import com.homedeck.settings.Settings
import com.homedeck.settings.EntityGroup
import com.homedeck.settings.entityGroups
import com.homedeck.settings.entityIds
import com.homedeck.settings.validationError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class HomeStateTest {
    private fun tile(id: String, json: String) = homeTile(id, Json.parseToJsonElement(json).jsonObject)

    private val thermostat = """{"state":"auto","attributes":{"name":"Home","current_temperature":18.6,"temperature":18.0,
        "target_temp_step":0.5,"min_temp":5,"max_temp":18.5,"hvac_action":"idle","is_boosted":false,
        "preset_modes":["Advance Schedule","Boost 30m","Boost 1h","Cancel Overrides"]}}"""

    @Test
    fun aRestartOpensWithTheLastAnswers() = MockWebServer().use { mock ->
        val server = Server()
        mock.dispatcher = server
        server.states["light.desk"] = """{"state":"on"}"""
        val base = mock.url("/").toString()
        val file = java.io.File.createTempFile("home", ".json").apply { delete(); deleteOnExit() }
        fun state() = HomeState(HomeAssistantClient(), { base to "made-up" }, CoroutineScope(Dispatchers.Unconfined), file)
        runBlocking { state().refresh(listOf("light.desk")) }
        val again = state()
        assertNull(again.message)
        assertEquals(listOf("On"), again.tiles.map { it.status })
    }

    @Test
    fun tilesSayWhatTheyAreAndDo() {
        assertEquals(HomeTile("light.desk", "Desk", "On", true, TileAction.Toggle, level = 0.2f),
            tile("light.desk", """{"state":"on","attributes":{"friendly_name":"Desk","brightness":51,"supported_color_modes":["color_temp","hs"]}}"""))
        assertNull("only on or off", tile("light.hall", """{"state":"on","attributes":{"supported_color_modes":["onoff"]}}""").level)
        assertEquals(0f, tile("light.desk", """{"state":"off","attributes":{"brightness":null,"supported_color_modes":["brightness"]}}""").level)
        assertEquals("Off", tile("light.desk", """{"state":"unknown"}""").status)
        assertEquals(HomeTile("switch.big_lamp", "Big lamp", "Unavailable"), tile("switch.big_lamp", """{"state":"unavailable","attributes":{}}"""))
        assertEquals("21.5 °C", tile("sensor.t", """{"state":"21.5","attributes":{"unit_of_measurement":"°C"}}""").status)
        assertTrue(tile("sensor.w", """{"state":"21.5","attributes":{"unit_of_measurement":"W"}}""").measured)
        assertFalse(tile("sensor.mode", """{"state":"idle"}""").measured)
        assertEquals("Open", tile("binary_sensor.d", """{"state":"on","attributes":{"device_class":"door"}}""").status)
        // Locks and covers are shown, never worked from here.
        assertEquals(TileAction.None, tile("lock.front", """{"state":"locked"}""").action)
        assertEquals(TileAction.None, tile("cover.garage", """{"state":"closed"}""").action)
        val c = tile("climate.home", thermostat)
        assertEquals("Idle", c.status)
        assertEquals("Boost 30m", c.climate!!.boost)
        assertEquals("Cancel Overrides", c.climate!!.cancel)
        assertEquals("Boost, 24 min", tile("climate.home", """{"state":"auto","attributes":{"is_boosted":true,"boost_time_remaining":24}}""").status)
        assertNull(tile("climate.home", """{"state":"off","attributes":{"temperature":18}}""").climate!!.target)
        assertEquals("18°", degrees(18.0))
        assertEquals("18.5°", degrees(18.5))
    }

    private class Server : Dispatcher() {
        val asked = java.util.concurrent.LinkedBlockingQueue<String>()
        val states = java.util.concurrent.ConcurrentHashMap<String, String>()
        var refuse = false
        var failCalls = false
        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.path!!
            asked += if (request.method == "POST") "$path ${request.body.readUtf8()}" else path
            return when {
                refuse -> MockResponse().setResponseCode(401)
                request.method == "POST" -> MockResponse().setResponseCode(if (failCalls) 500 else 200).setBody("[]")
                else -> states[path.substringAfterLast('/')]?.let { MockResponse().setBody(it) } ?: MockResponse().setResponseCode(404)
            }
        }
        fun posted(): String = generateSequence { asked.poll(5, TimeUnit.SECONDS) }.first { "/services/" in it }
    }

    private fun withHome(test: suspend (Server, HomeState, clock: LongArray) -> Unit) = MockWebServer().use { mock ->
        val server = Server()
        mock.dispatcher = server
        val clock = longArrayOf(1_000)
        val base = mock.url("/").toString()
        runBlocking { test(server, HomeState(HomeAssistantClient(), { base to "made-up" }, CoroutineScope(Dispatchers.Unconfined), now = { clock[0] }), clock) }
    }

    @Test
    fun aTapShowsAtOnceAndAnOldAnswerDoesNotUndoIt() = withHome { server, home, clock ->
        server.states["light.desk"] = """{"state":"off"}"""
        val ids = listOf("light.desk", "light.gone")
        home.refresh(ids)
        assertNull(home.message)
        assertEquals(listOf("Off", "Not found"), home.tiles.map { it.status })
        home.tap(home.tiles[0])
        assertTrue(home.tiles[0].on)
        assertEquals("""/api/services/light/turn_on {"entity_id":"light.desk"}""", server.posted())
        home.refresh(ids)
        assertTrue(home.tiles[0].on)
        clock[0] += 3_000
        home.refresh(ids)
        assertFalse(home.tiles[0].on)
    }

    @Test
    fun draggingSetsTheLevelAndTheBottomIsOff() = withHome { server, home, _ ->
        server.states["light.desk"] = """{"state":"off","attributes":{"supported_color_modes":["brightness"]}}"""
        home.refresh(listOf("light.desk"))
        home.setLevel(home.tiles[0], 0f)
        assertFalse("already off", home.tiles[0].on)
        home.setLevel(home.tiles[0], 0.4f)
        assertEquals("""/api/services/light/turn_on {"entity_id":"light.desk","brightness_pct":40}""", server.posted())
        home.setLevel(home.tiles[0], 0.002f)
        assertEquals("""/api/services/light/turn_off {"entity_id":"light.desk"}""", server.posted())
        home.tap(home.tiles[0])
        assertEquals("comes back as it was", 0.4f, home.tiles[0].level)
    }

    @Test
    fun wideTilesStartANewRowWhenTheyDoNotFit() {
        fun of(id: String, wide: Boolean = false) = HomeTile(id, id, "", climate = if (wide) Climate(null, null, 1.0, 0.0, 1.0, false, false, null, null) else null)
        val rows = rows(listOf(of("a"), of("b"), of("c"), of("heat", wide = true), of("d"), of("e"), of("f"))).map { row -> row.flatMap { it.tiles } }
        assertEquals(listOf(listOf("a", "b", "c"), listOf("heat", "d", "e"), listOf("f")), rows.map { r -> r.map { it.id } })
    }

    @Test
    fun choicesAreNamedAndSorted() {
        val states = Json.parseToJsonElement("""[{"entity_id":"switch.b","state":"on","attributes":{"friendly_name":"Zed"}},
            {"entity_id":"light.a_b","state":"on"},{"entity_id":"person.x","state":"home"},{"no":"id"}]""").jsonArray
        assertEquals(listOf(HomeEntity("light.a_b", "A b"), HomeEntity("switch.b", "Zed")), homeEntities(states))
    }

    @Test
    fun aFailedTapSaysSo() = withHome { server, home, _ ->
        server.states["script.x"] = """{"state":"off"}"""
        server.failCalls = true
        home.refresh(listOf("script.x"))
        home.tap(home.tiles[0])
        server.posted()
        val until = System.currentTimeMillis() + 5_000
        while (!home.tiles[0].failed && System.currentTimeMillis() < until) Thread.sleep(10)
        assertEquals("Home Assistant returned HTTP 500", home.tiles[0].status)
    }

    @Test
    fun quickTemperatureTapsAreSentOnceAndStayInRange() = withHome { server, home, _ ->
        server.states["climate.home"] = thermostat
        home.refresh(listOf("climate.home"))
        repeat(3) { home.adjust(home.tiles[0], 1) }
        assertEquals(18.5, home.tiles[0].climate!!.target!!, 0.0)
        assertEquals("""/api/services/climate/set_temperature {"entity_id":"climate.home","temperature":18.5}""", server.posted())
        home.boost(home.tiles[0])
        assertEquals("""/api/services/climate/set_preset_mode {"entity_id":"climate.home","preset_mode":"Boost 30m"}""", server.posted())
    }

    @Test
    fun aRefusedTokenIsTriedOnce() = withHome { server, home, _ ->
        server.refuse = true
        repeat(3) { home.refresh(listOf("light.a", "light.b", "light.c")) }
        assertEquals(1, server.asked.size)
        assertTrue(home.message!!.contains("token"))
    }

    @Test
    fun signingInMakesATokenOfItsOwn() = MockWebServer().use { mock ->
        val posts = java.util.concurrent.LinkedBlockingQueue<String>()
        mock.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/websocket" -> MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send("""{"type":"auth_required"}""") }
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        posts += text
                        webSocket.send(if ("lifespan" in text) """{"id":1,"type":"result","success":true,"result":"long"}""" else """{"type":"auth_ok"}""")
                    }
                })
                else -> {
                    val body = request.body.readUtf8()
                    posts += "${request.path} $body"
                    if ("code=bad" in body) MockResponse().setResponseCode(400)
                    else MockResponse().setBody("""{"access_token":"short","refresh_token":"once"}""")
                }
            }
        }
        val base = mock.url("/").toString()
        runBlocking {
            assertEquals("long", HomeAssistantClient().enrol(base, "c0de", "HomeDeck").getOrThrow())
            assertTrue(posts.poll()!!.startsWith("/auth/token grant_type=authorization_code&code=c0de&client_id=http"))
            assertEquals("""{"type":"auth","access_token":"short"}""", posts.poll())
            assertEquals("""{"id":1,"type":"auth/long_lived_access_token","client_name":"HomeDeck","lifespan":3650}""", posts.poll())
            assertEquals("/auth/revoke token=once", posts.poll())
            assertTrue(HomeAssistantClient().enrol(base, "bad", "HomeDeck").isFailure)
        }
    }

    @Test
    fun kumaPageIsSummedUp() {
        val (page, beats) = kumaApi("http://kuma.test:3001/status/main/")!!
        assertEquals("http://kuma.test:3001/api/status-page/main", page.toString())
        assertEquals("http://kuma.test:3001/api/status-page/heartbeat/main", beats.toString())
        assertEquals("https://x.test/kuma/api/status-page/a", kumaApi("https://x.test/kuma/status/a")!!.first.toString())
        listOf("", "kuma", "http://kuma.test:3001", "http://kuma.test:3001/dashboard").forEach { assertNull(kumaApi(it)) }

        val monitors = """{"publicGroupList":[{"monitorList":[{"id":1,"name":"Web"},{"id":2,"name":"DNS"}]}]}"""
        fun of(web: String, dns: String) = kumaStatus(monitors, """{"heartbeatList":{"1":[$web],"2":[$dns]}}""")
        assertEquals(KumaStatus("All 2 up", KumaStatus.Level.Up), of("""{"status":0},{"status":1}""", """{"status":1}"""))
        assertEquals(KumaStatus("1 of 2 down: DNS", KumaStatus.Level.Down), of("""{"status":1}""", """{"status":1},{"status":0}"""))
        assertEquals(KumaStatus("1 of 2 not confirmed: DNS", KumaStatus.Level.Waiting), of("""{"status":1}""", ""))
        assertEquals(KumaStatus("1 up, 1 in maintenance", KumaStatus.Level.Up), of("""{"status":1}""", """{"status":3}"""))
    }

    @Test
    fun groupsShareRowsAndKeepTheirNames() {
        fun tile(id: String) = HomeTile(id, id, "Off")
        val tiles = listOf("a", "b", "c", "d", "e", "f", "g", "h").map(::tile)
        val groups = listOf(EntityGroup("Two", listOf("b", "gone", "a")), EntityGroup("Empty", listOf("gone")), EntityGroup("Five", listOf("c", "d", "e", "f", "g", "a")))
        fun shape(rows: List<List<RowPart>>) = rows.map { row -> row.map { p -> p.name to p.tiles.joinToString("") { it.id } } }
        assertEquals(
            listOf(listOf("Two" to "ba"), listOf("Five" to "cdef"), listOf("Five" to "g", "Other" to "h")),
            shape(rows(tiles, groups)),
        )
        assertEquals(listOf(listOf(null to "abcd"), listOf(null to "efgh")), shape(rows(tiles)))
        assertEquals(emptyList<Any>(), rows(emptyList()))
    }

    @Test
    fun groupsAreChecked() {
        assertEquals(
            listOf(EntityGroup("My office", listOf("light.a", "light.b")), EntityGroup("Bed", listOf("switch.c"))),
            entityGroups(" My office: light.a, light.b ;\nBed:switch.c;"),
        )
        assertNull(Settings(homeGroups = "My office: light.a; Bed: switch.c").validationError())
        for (bad in listOf("light.a", ": light.a", "Bed: Lamp", "x".repeat(31) + ": light.a")) assertNotNull(bad, Settings(homeGroups = bad).validationError())
    }

    @Test
    fun settingsAreChecked() {
        assertFalse(Settings().homePage)
        assertEquals(listOf("light.a", "climate.b"), entityIds(" light.a, climate.b\nlight.a "))
        assertNull(Settings(homeEntities = "light.a, climate.b", kumaUrl = "http://kuma.test:3001/status/main").validationError())
        assertNotNull(Settings(homeEntities = "../config").validationError())
        assertNotNull(Settings(homeEntities = (1..25).joinToString { "light.l$it" }).validationError())
        assertNotNull(Settings(kumaUrl = "http://kuma.test:3001").validationError())
    }
}
