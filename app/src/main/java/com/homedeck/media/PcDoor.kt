package com.homedeck.media

import com.homedeck.diagnostics.DiagLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import okhttp3.OkHttpClient
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.net.SocketFactory
import kotlin.concurrent.withLock

/**
 * Where the companion connects to. Windows blocks connections into a PC but not out of it, so the PC opens a few
 * spare ones to here, and [PcClient] sends its requests down those: the same pinned TLS and token as when the Show
 * calls the PC itself, which stays the fallback.
 *
 * Whoever connects gets "HomeDeck1" and 16 random bytes, and answers 'L' and their HMAC with the pairing token.
 * An unpaired companion answers 'S' and 32 zeros, and is only let in while this Show looks for a PC to pair with.
 * 'Y' means it is in; it then says nothing until the Show does.
 */
internal class PcDoor(private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    /** Already connected when OkHttp gets it, so connecting it does nothing. */
    private class Link : Socket() {
        override fun connect(endpoint: SocketAddress?) = Unit
        override fun connect(endpoint: SocketAddress?, timeout: Int) = Unit
    }

    /** One not in use yet; [from] is [PAIRED], or the address of a companion that isn't. */
    private class Spare(val from: String, val at: Long, val socket: Socket)

    private class Listener : ServerSocket() {
        fun acceptInto(s: Socket) = implAccept(s)
    }

    private val lock = ReentrantLock()
    private val arrived = lock.newCondition()
    private val waiting = ArrayDeque<Spare>()
    private val lastCall = HashMap<String, Long>()
    private var welcomeUntil = Long.MIN_VALUE
    private var token: String? = null
    private val random = SecureRandom()

    /** Addresses of companions that aren't paired, as they connect. */
    val callers = MutableSharedFlow<String>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    fun pairedWith(token: String?) = lock.withLock {
        if (token == this.token) return@withLock
        this.token = token
        waiting.filter { it.from == PAIRED }.forEach { drop(it) }
        lastCall.remove(PAIRED)
    }

    /** Lets companions that aren't paired connect for as long as pairing can take. */
    fun welcomeAnyone() = lock.withLock { welcomeUntil = now() + WELCOME_MS }

    /** Listens for as long as [scope] lives. */
    fun open(scope: CoroutineScope, port: Int = PORT, listening: (Int) -> Unit = {}) {
        val greeters = Dispatchers.IO.limitedParallelism(4)
        val open = Semaphore(MAX_GREETING)
        scope.launch(Dispatchers.IO) {
            while (isActive) {
                try {
                    Listener().use { server ->
                        server.reuseAddress = true
                        server.bind(InetSocketAddress(port))
                        // Accepting blocks and doesn't notice being cancelled; closing the socket ends it.
                        val closer = launch { try { awaitCancellation() } finally { server.close() } }
                        try {
                            listening(server.localPort)
                            while (isActive) {
                                val link = Link()
                                server.acceptInto(link)
                                if (!open.tryAcquire()) {
                                    link.closeQuietly()
                                    continue
                                }
                                launch(greeters) { greet(link) }.invokeOnCompletion { open.release() }
                            }
                        } finally {
                            closer.cancel()
                        }
                    }
                } catch (e: IOException) {
                    DiagLog.log("pc", "not listening for the PC: ${e.javaClass.simpleName}")
                    delay(RETRY_MS)
                }
            }
        }
    }

    private fun greet(socket: Socket) {
        val from = try {
            welcome(socket)
        } catch (_: IOException) {
            null
        }
        if (from == null) return socket.closeQuietly()
        if (from != PAIRED) callers.tryEmit(from)
    }

    /** Who connected, now waiting to be used; null when they may not. */
    private fun welcome(socket: Socket): String? {
        socket.tcpNoDelay = true
        socket.keepAlive = true
        val hello = HELLO + ByteArray(16).also(random::nextBytes)
        socket.getOutputStream().write(hello)
        val answer = ByteArray(33)
        val until = now() + GREETING_MS
        var got = 0
        while (got < answer.size) {
            socket.soTimeout = (until - now()).toInt().coerceAtLeast(1)
            val n = socket.getInputStream().read(answer, got, answer.size - got)
            if (n < 0 || now() >= until) return null
            got += n
        }
        lock.withLock {
            val key = token
            val from = when (answer[0].toInt().toChar()) {
                'L' -> PAIRED.takeIf { key != null && MessageDigest.isEqual(proof(key, hello), answer.copyOfRange(1, 33)) }
                'S' -> socket.inetAddress.hostAddress?.takeIf { now() < welcomeUntil }
                else -> null
            } ?: return null
            waiting.filter { it.from == from }.dropLast(MAX_WAITING - 1).forEach { drop(it) }
            waiting.addLast(Spare(from, now(), socket))
            lastCall[from] = now()
            socket.getOutputStream().write('Y'.code)
            arrived.signalAll()
            return from
        }
    }

    /** A connection from [from], waiting a moment for one if that PC was here lately; null when there is none. */
    private fun take(from: String): Socket? = lock.withLock {
        var left = TimeUnit.MILLISECONDS.toNanos(TAKE_MS)
        while (true) {
            waiting.filter { now() - it.at > SPARE_MS }.forEach { drop(it) }
            // The newest first: after the PC slept or restarted, the older ones lead nowhere.
            while (true) {
                val link = waiting.lastOrNull { it.from == from } ?: break
                waiting.remove(link)
                if (link.socket.isOpen()) return link.socket
                link.socket.closeQuietly()
            }
            val seen = lastCall[from] ?: return null
            if (left <= 0 || now() - seen > LATELY_MS) return null
            left = arrived.awaitNanos(left)
        }
        @Suppress("UNREACHABLE_CODE")
        null
    }

    private fun drop(spare: Spare) {
        waiting.remove(spare)
        spare.socket.closeQuietly()
    }

    /** The PC says nothing first, so anything but silence means it closed. */
    private fun Socket.isOpen(): Boolean = try {
        soTimeout = 1
        getInputStream().read()
        false
    } catch (_: SocketTimeoutException) {
        true
    } catch (_: IOException) {
        false
    }

    /** Connects by taking a connection from [from], or by calling out when there is none. */
    fun socketsFrom(from: String): SocketFactory = object : SocketFactory() {
        override fun createSocket(): Socket = take(from) ?: Socket()
        override fun createSocket(host: String?, port: Int) = throw UnsupportedOperationException()
        override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int) = throw UnsupportedOperationException()
        override fun createSocket(host: InetAddress?, port: Int) = throw UnsupportedOperationException()
        override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int) = throw UnsupportedOperationException()
    }

    companion object {
        const val PORT = 8766
        const val PAIRED = "paired"
        val HELLO = "HomeDeck1".toByteArray()
        private const val MAX_GREETING = 16
        private const val MAX_WAITING = 8
        private const val GREETING_MS = 3_000L
        /** Less than the companion holds one for (dial.rs), so none is taken as it closes. */
        private const val SPARE_MS = 15_000L
        private const val LATELY_MS = 30_000L
        private const val TAKE_MS = 1_500L
        private const val WELCOME_MS = 130_000L
        private const val RETRY_MS = 30_000L

        /** The app's one door. */
        val shared = PcDoor()

        fun proof(token: String, hello: ByteArray): ByteArray =
            Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(token.toByteArray(), "HmacSHA256")) }.doFinal(hello)

        private fun Socket.closeQuietly() {
            try { close() } catch (_: IOException) {}
        }
    }
}

internal fun OkHttpClient.Builder.through(door: PcDoor, from: String = PcDoor.PAIRED): OkHttpClient.Builder = socketFactory(door.socketsFrom(from))
