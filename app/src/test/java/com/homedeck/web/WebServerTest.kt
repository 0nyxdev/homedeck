package com.homedeck.web

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.Socket
import kotlin.concurrent.thread

class WebServerTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val server = WebServer(port = 0, requestMillis = 600) { Response.json(200, quote(it.path)) }.also { it.start(scope) }

    @After fun stop() {
        server.stop()
        scope.cancel()
    }

    private fun connect() = Socket(InetAddress.getLoopbackAddress(), server.localPort).apply { soTimeout = 5_000 }

    private fun get(path: String): String = connect().use { s ->
        s.getOutputStream().write("GET $path HTTP/1.1\r\n\r\n".toByteArray())
        s.getInputStream().readBytes().decodeToString()
    }

    @Test fun answersARequest() {
        val reply = get("/hello")
        assertTrue(reply, reply.startsWith("HTTP/1.1 200 OK") && reply.endsWith("\"/hello\""))
    }

    @Test fun clientsThatTrickleBytesCannotHoldEveryThread() {
        val slow = List(8) { connect() }
        val feeder = thread(isDaemon = true) {
            // Each byte restarts the read timeout, so only the limit on the whole request ends these.
            while (slow.any { s -> runCatching { s.getOutputStream().write('G'.code) }.isSuccess }) Thread.sleep(50)
        }
        try {
            assertTrue(get("/").startsWith("HTTP/1.1 200"))
        } finally {
            slow.forEach { it.close() }
            feeder.join(2_000)
        }
    }

    @Test fun tooManyConnectionsAreTurnedAwayAndServiceRecovers() {
        val idle = List(32) { connect() }
        connect().use { extra -> assertEquals("turned away at once", -1, extra.getInputStream().read()) }
        idle.forEach { it.close() }
        val until = System.currentTimeMillis() + 5_000
        var reply = ""
        while (reply.isEmpty() && System.currentTimeMillis() < until) reply = runCatching { get("/") }.getOrDefault("")
        assertTrue(reply.startsWith("HTTP/1.1 200"))
    }
}
