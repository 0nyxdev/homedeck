package com.homedeck.deck

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ActionRunnerTest {
    private lateinit var server: MockWebServer
    private lateinit var base: String
    private lateinit var runner: ActionRunner

    @Before fun start() {
        server = MockWebServer().also { it.start() }
        base = server.url("/").toString()
        runner = ActionRunner(haConfig = { base to "tok" }, http = OkHttpClient())
    }

    @After fun stop() { runCatching { server.shutdown() } }

    @Test
    fun toggleReadsStateThenTurnsOff() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"state":"on"}"""))
        server.enqueue(MockResponse().setBody("[]"))
        assertTrue(runner.run(DeckAction.HaToggle("switch.fan")).isSuccess)
        assertEquals("GET", server.takeRequest().method)
        val call = server.takeRequest()
        assertEquals("/api/services/switch/turn_off", call.requestUrl!!.encodedPath)
        assertEquals("""{"entity_id":"switch.fan"}""", call.body.readUtf8())
    }

    @Test
    fun toggleOfUnavailableEntityFailsWithoutCalling() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"state":"unavailable"}"""))
        assertTrue(runner.run(DeckAction.HaToggle("light.x")).isFailure)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun httpPutSendsHeadersAndBodyAndChecksExpectedStatus() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200))
        val action = DeckAction.Http(base + "x", HttpMethod.PUT, mapOf("X-Key" to "s"), "hi", 5, expectStatus = 201)
        assertTrue(runner.run(action).isFailure)
        val req = server.takeRequest()
        assertEquals("PUT", req.method)
        assertEquals("s", req.getHeader("X-Key"))
        assertEquals("hi", req.body.readUtf8())
    }

    @Test
    fun webhookFailureIsNotRetried() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500))
        val result = runner.run(DeckAction.Webhook(base + "hook"))
        assertTrue(result.isFailure)
        assertFalse(result.exceptionOrNull()!!.isOffline)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun unreachableTargetIsReportedOffline() = runBlocking {
        val url = base + "x"
        server.shutdown()
        val result = runner.run(DeckAction.Http(url))
        assertTrue(result.exceptionOrNull()!!.isOffline)
    }

    @Test
    fun nonHttpSchemeIsRejected() = runBlocking {
        assertTrue(runner.run(DeckAction.Http("file:///etc/passwd")).isFailure)
    }

    @Test
    fun deviceActionsGoToLocalHandler() = runBlocking {
        var seen: DeckAction? = null
        val r = ActionRunner(haConfig = { null }, local = { seen = it; Result.success(Unit) })
        assertTrue(r.run(DeckAction.NightMode(true)).isSuccess)
        assertEquals(DeckAction.NightMode(true), seen)
    }

    @Test
    fun haActionWithoutConfigFails() = runBlocking {
        val r = ActionRunner(haConfig = { null })
        assertTrue(r.run(DeckAction.HaToggle("light.x")).isFailure)
    }
}
