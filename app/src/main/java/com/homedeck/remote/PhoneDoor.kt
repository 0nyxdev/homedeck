package com.homedeck.remote

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.homedeck.diagnostics.DiagLog
import com.homedeck.link.CODE_LENGTH
import com.homedeck.link.FRIEND_BYTES
import com.homedeck.link.PHONE_PORT
import com.homedeck.link.PhoneAsk
import com.homedeck.link.PhoneReply
import com.homedeck.link.STRANGER_BYTES
import com.homedeck.link.newCode
import com.homedeck.link.newToken
import com.homedeck.link.pairProof
import com.homedeck.link.receive
import com.homedeck.link.sameProof
import com.homedeck.link.send
import com.homedeck.link.sha256
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.spec.ECGenParameterSpec
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.security.auth.x500.X500Principal

/** The Show's side of TLS, and the fingerprint phones pin. */
internal class PhoneIdentity(val tls: SSLContext, val fingerprint: String)

/** Paired phones, of which only the hash of each token is kept. */
internal interface PhoneBook {
    suspend fun knows(tokenHash: String): Boolean
    suspend fun add(tokenHash: String, name: String)
}

/**
 * Where the phone app connects to, see [com.homedeck.link.PhoneLink]. A phone gets in with its token, or once with the
 * code this Show has on its screen; nobody else is told anything. [answer] does what a paired phone asks.
 */
internal class PhoneDoor(
    private val identity: () -> PhoneIdentity,
    private val phones: PhoneBook,
    private val answer: suspend (PhoneAsk) -> PhoneReply,
    private val now: () -> Long = { TimeUnit.NANOSECONDS.toMillis(System.nanoTime()) },
) {
    private class Offer(val code: String, val until: Long, var tries: Int = 0)

    private var offer: Offer? = null

    /** The code to type on the phone, while there is one. */
    val code = MutableStateFlow<String?>(null)

    private val inside = ConcurrentHashMap<Socket, String>()

    /** Shows a new code, for one phone. */
    fun startPairing() = synchronized(this) {
        val fresh = Offer(newCode(), now() + CODE_MS)
        offer = fresh
        code.value = fresh.code
    }

    fun stopPairing() = synchronized(this) {
        offer = null
        code.value = null
    }

    /** Closes the connections of a phone that was removed. */
    fun forget(tokenHash: String) = inside.filterValues { it == tokenHash }.keys.forEach { it.close() }

    /** Listens until cancelled. */
    suspend fun open(port: Int = PHONE_PORT, listening: (Int) -> Unit = {}): Unit = coroutineScope {
        val workers = Dispatchers.IO.limitedParallelism(MAX_PHONES)
        while (isActive) {
            try {
                val identity = identity()
                ServerSocket().use { server ->
                    server.reuseAddress = true
                    server.bind(InetSocketAddress(port))
                    // Accepting blocks and doesn't notice being cancelled; closing the sockets ends it.
                    val closer = launch(Dispatchers.IO) { try { awaitCancellation() } finally { server.close(); inside.keys.forEach { it.close() } } }
                    try {
                        listening(server.localPort)
                        while (isActive) {
                            val socket = withContext(Dispatchers.IO) { server.accept() }
                            if (inside.size >= MAX_PHONES) {
                                socket.close()
                                continue
                            }
                            inside[socket] = ""
                            // However slowly it talks, someone unknown doesn't get to keep a place.
                            val stranger = launch {
                                delay(GREETING_MS.toLong())
                                if (inside[socket] == "") socket.close()
                            }
                            launch(workers) { serve(socket, identity) }.invokeOnCompletion {
                                stranger.cancel()
                                inside.remove(socket)
                                socket.close()
                            }
                        }
                    } finally {
                        closer.cancel()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isActive) break
                DiagLog.log("PhoneDoor", "Can't listen (${e.javaClass.simpleName})")
                delay(RETRY_MS)
            }
        }
    }

    private suspend fun CoroutineScope.serve(plain: Socket, identity: PhoneIdentity) {
        try {
            plain.soTimeout = GREETING_MS
            plain.tcpNoDelay = true
            val socket = identity.tls.socketFactory.createSocket(plain, null, plain.port, true) as SSLSocket
            socket.useClientMode = false
            val input = DataInputStream(socket.inputStream.buffered())
            val output = DataOutputStream(socket.outputStream.buffered())
            val first = input.receive<PhoneAsk>(STRANGER_BYTES)
            if (first.pair != null) return output.send(pair(first, identity.fingerprint))
            val hash = first.token?.let { sha256(it.toByteArray()) }
            if (hash == null || !phones.knows(hash)) return output.send(PhoneReply(error = "This phone isn't paired.", unpaired = true))
            inside[plain] = hash
            socket.soTimeout = IDLE_MS
            var ask = first
            while (isActive) {
                output.send(answer(ask))
                ask = input.receive(FRIEND_BYTES)
                if (!phones.knows(hash)) return output.send(PhoneReply(error = "This phone isn't paired.", unpaired = true))
            }
        } catch (_: IOException) {
            // Gone, silent, or not a phone.
        }
    }

    private suspend fun pair(ask: PhoneAsk, fingerprint: String): PhoneReply {
        val open = synchronized(this) { offer?.takeIf { now() < it.until && ++it.tries <= MAX_TRIES } }
            ?: return PhoneReply(error = "On the Echo Show, open Settings, Connections, and tap Pair a phone.")
        if (!sameProof(ask.pair.orEmpty(), pairProof(open.code, fingerprint, "phone"))) return PhoneReply(error = "That code isn't right.")
        // Used up, also when two phones send it at the same moment.
        synchronized(this) {
            if (offer !== open) return PhoneReply(error = "That code has been used.")
            stopPairing()
        }
        val token = newToken()
        phones.add(sha256(token.toByteArray()), ask.name.filterNot(Char::isISOControl).trim().take(40).ifEmpty { "Phone" })
        return PhoneReply(token = token, proof = pairProof(open.code, fingerprint, "show"))
    }

    companion object {
        const val CODE_MS = 3 * 60_000L
        const val MAX_TRIES = 5
        private const val MAX_PHONES = 6
        private const val GREETING_MS = 8_000
        /** The phone asks twice a second while its app is open. */
        private const val IDLE_MS = 30_000
        private const val RETRY_MS = 30_000L
        private const val ALIAS = "homedeck_phone_door"

        /** "ABCD-EFGH". */
        fun spaced(code: String) = code.chunked(CODE_LENGTH / 2).joinToString("-")

        /** This Show's own key and self-signed certificate, made once and kept in AndroidKeyStore. */
        fun keystoreIdentity(): PhoneIdentity {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (!store.containsAlias(ALIAS)) {
                KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
                    initialize(
                        KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                            // TLS hashes by itself and asks for a bare signature.
                            .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                            .setCertificateSubject(X500Principal("CN=HomeDeck"))
                            .setCertificateSerialNumber(BigInteger.ONE)
                            .build(),
                    )
                }.generateKeyPair()
            }
            val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, null) }
            return PhoneIdentity(
                SSLContext.getInstance("TLS").apply { init(keys.keyManagers, null, null) },
                sha256(store.getCertificate(ALIAS).encoded),
            )
        }
    }
}
