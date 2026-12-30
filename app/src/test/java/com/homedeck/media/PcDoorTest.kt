package com.homedeck.media

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Socket

class PcDoorTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var time = 0L
    private val door = PcDoor { time }
    private val port = runBlocking { CompletableDeferred<Int>().also { p -> door.open(scope, 0) { p.complete(it) } }.await() }

    @After fun close() = scope.cancel()

    /** Connects as the companion does; null when turned away. */
    private fun call(token: String?): Socket? {
        val s = Socket("127.0.0.1", port).apply { soTimeout = 5_000 }
        val hello = s.getInputStream().readNBytes(25)
        s.getOutputStream().write(if (token == null) byteArrayOf('S'.code.toByte()) + ByteArray(32) else byteArrayOf('L'.code.toByte()) + PcDoor.proof(token, hello))
        return s.takeIf { it.getInputStream().read() == 'Y'.code }
    }

    private fun take(from: String = PcDoor.PAIRED) = door.socketsFrom(from).createSocket()

    @Test fun onlyThePairedPcGetsIn() {
        assertEquals(null, call("t"))
        door.pairedWith("t")
        assertEquals(null, call("other"))
        val pc = call("t")!!
        val link = take()
        assertTrue(link.isConnected)
        link.connect(null) // as OkHttp does
        link.getOutputStream().write(42)
        assertEquals(42, pc.getInputStream().read())
        pc.getOutputStream().write(43)
        assertEquals(43, link.getInputStream().read())
    }

    @Test fun othersOnlyWhileLookingForAPc() = runBlocking {
        assertEquals(null, call(null))
        door.welcomeAnyone()
        val caller = async(Dispatchers.Default) { withTimeout(5_000) { door.callers.first() } }
        while (door.callers.subscriptionCount.value == 0) kotlinx.coroutines.delay(5)
        call(null)!!
        assertEquals("127.0.0.1", caller.await())
        assertFalse("not the paired PC", take().isConnected)
        assertTrue(take("127.0.0.1").isConnected)
        time += 200_000
        assertEquals(null, call(null))
    }

    @Test fun closedOldAndUnpairedConnectionsAreNotUsed() {
        door.pairedWith("t")
        val kept = call("t")!!
        call("t")!!.close()
        Thread.sleep(50)
        val link = take()
        link.getOutputStream().write(1)
        assertEquals("the closed one was skipped", 1, kept.getInputStream().read())
        call("t")!!
        time += 60_000
        assertFalse(take().isConnected)
        call("t")!!
        door.pairedWith("new")
        assertFalse(take().isConnected)
    }

    /** The same values as dial.rs. */
    @Test fun matchesTheCompanionsProof() =
        assertEquals("f802a8a56cad90255dce46c7787e736228922b1b3f0bd4a899981b0dd940ed4a", PcDoor.proof("token", "HomeDeck1".toByteArray()).joinToString("") { "%02x".format(it) })
}
