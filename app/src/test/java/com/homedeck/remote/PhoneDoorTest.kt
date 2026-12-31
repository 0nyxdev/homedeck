package com.homedeck.remote

import com.homedeck.link.PhoneAsk
import com.homedeck.link.PhoneLink
import com.homedeck.link.PhoneReply
import com.homedeck.link.sha256
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Collections
import javax.net.ssl.SSLException

/** The phone's real side of the link against the Show's real side, over TLS. */
class PhoneDoorTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val phones = Collections.synchronizedMap(LinkedHashMap<String, String>())
    private val asked = Collections.synchronizedList(ArrayList<PhoneAsk>())
    private var time = 0L

    private fun identity(): PhoneIdentity {
        val cert = HeldCertificate.Builder().commonName("test").build()
        return PhoneIdentity(HandshakeCertificates.Builder().heldCertificate(cert).build().sslContext(), sha256(cert.certificate.encoded))
    }

    private fun door() = identity().let { id ->
        PhoneDoor({ id }, object : PhoneBook {
            override suspend fun knows(tokenHash: String) = tokenHash in phones
            override suspend fun add(tokenHash: String, name: String) { phones[tokenHash] = name }
        }, { asked += it; PhoneReply(page = it.page ?: "CLOCK") }) { time }
    }

    private fun PhoneDoor.port() = runBlocking { CompletableDeferred<Int>().also { p -> scope.launch { open(0) { p.complete(it) } } }.await() }

    private val door = door()
    private val port = door.port()

    private fun pair(code: String, port: Int = this.port) = PhoneLink.pair("127.0.0.1", code, "My phone", port)
    private fun code() = door.startPairing().let { door.code.value!! }

    @After fun close() = scope.cancel()

    @Test fun pairsThenAsks() {
        val show = pair(PhoneDoor.spaced(code()).lowercase())
        assertNull("used up", door.code.value)
        assertEquals("only the hash is kept", mapOf(sha256(show.token.toByteArray()) to "My phone"), phones)
        PhoneLink(show.host, port, show.fingerprint).use { link ->
            assertEquals("CLOCK", link.ask(PhoneAsk(token = show.token)).page)
            assertEquals("GAMES", link.ask(PhoneAsk(page = "GAMES", edits = mapOf("clock24h" to "true"))).page)
        }
        assertEquals(mapOf("clock24h" to "true"), asked.last().edits)
    }

    @Test fun strangersGetNothing() {
        for (ask in listOf(PhoneAsk(), PhoneAsk(token = "guess", edits = mapOf("alarmEnabled" to "false")), PhoneAsk(token = "guess", page = "GAMES"))) {
            val reply = PhoneLink("127.0.0.1", port).use { it.ask(ask) }
            assertEquals(PhoneReply(error = reply.error, unpaired = true), reply)
        }
        assertThrows(IOException::class.java) { pair("ABCDEFGH") } // not pairing
        assertTrue(asked.isEmpty() && phones.isEmpty())
    }

    @Test fun aCodeWorksOnceForAWhileAndForAFewTries() {
        val used = code()
        pair(used)
        assertThrows(IOException::class.java) { pair(used) }
        val old = code()
        time += PhoneDoor.CODE_MS
        assertThrows(IOException::class.java) { pair(old) }
        val guessed = code()
        repeat(PhoneDoor.MAX_TRIES) { assertThrows(IOException::class.java) { pair("AAAAAAAA") } }
        assertThrows(IOException::class.java) { pair(guessed) }
        assertEquals(1, phones.size)
    }

    @Test fun aPhoneThatWasRemovedIsPutOut() {
        val show = pair(code())
        PhoneLink(show.host, port, show.fingerprint).use { link ->
            link.ask(PhoneAsk(token = show.token))
            phones.clear()
            assertTrue(link.ask(PhoneAsk(page = "GAMES")).unpaired)
        }
        assertEquals(1, asked.size)
    }

    @Test fun anotherShowIsNotTrusted() {
        val show = pair(code())
        val other = door().port()
        assertThrows(SSLException::class.java) { PhoneLink(show.host, other, show.fingerprint) }
    }

    /** Someone in between, who passes the phone's proof on to the real Show. */
    @Test fun aProofIsForOneCertificateOnly() {
        val code = code()
        val between = com.homedeck.link.pairProof(code, sha256(byteArrayOf(1)), "phone")
        assertNull(PhoneLink("127.0.0.1", port).use { it.ask(PhoneAsk(pair = between, name = "x")) }.token)
        assertTrue(phones.isEmpty())
    }
}
