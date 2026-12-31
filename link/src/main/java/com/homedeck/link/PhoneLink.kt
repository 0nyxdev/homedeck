package com.homedeck.link

import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket

/** A Show this phone is paired with. */
data class PairedShow(val host: String, val fingerprint: String, val token: String)

/** The phone's side of one connection. Everything here blocks. [fingerprint] is null only while pairing. */
class PhoneLink(host: String, port: Int = PHONE_PORT, fingerprint: String? = null, connectMs: Int = 4_000) : Closeable {
    private val trust = PinningTrustManager(fingerprint)
    private val plain = Socket()
    private val input: DataInputStream
    private val output: DataOutputStream

    init {
        try {
            plain.connect(InetSocketAddress(host, port), connectMs)
            plain.soTimeout = 10_000
            plain.tcpNoDelay = true
            val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
            val socket = tls.socketFactory.createSocket(plain, host, port, true) as SSLSocket
            socket.startHandshake()
            input = DataInputStream(socket.inputStream.buffered())
            output = DataOutputStream(socket.outputStream.buffered())
        } catch (e: Exception) {
            plain.close()
            throw e
        }
    }

    @Synchronized
    fun ask(ask: PhoneAsk): PhoneReply {
        output.send(ask)
        return input.receive(FRIEND_BYTES)
    }

    /** Without a TLS goodbye, which would be network use on whichever thread this is. Every message has its length, so none is missed. */
    override fun close() = plain.close()

    companion object {
        /** Pairs with the Show at [host] using the code on its screen. */
        fun pair(host: String, code: String, name: String, port: Int = PHONE_PORT): PairedShow = PhoneLink(host, port).use { link ->
            val seen = link.trust.seen ?: throw IOException("The Echo Show sent no certificate.")
            val reply = link.ask(PhoneAsk(pair = pairProof(code, seen, "phone"), name = name))
            val token = reply.token ?: throw IOException(reply.error ?: "The Echo Show didn't accept the code.")
            // Only the Show with the code on its screen can answer this.
            if (!sameProof(reply.proof.orEmpty(), pairProof(code, seen, "show"))) throw IOException("That isn't the Echo Show with this code.")
            PairedShow(host, seen, token)
        }
    }
}
