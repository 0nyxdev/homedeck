package com.homedeck.web

import com.homedeck.diagnostics.DiagLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.Semaphore

/** A parsed HTTP request. Header names are lower-case. */
data class Request(
    val method: String,
    val path: String,
    val query: Map<String, String>,
    val headers: Map<String, String>,
    val body: String,
)

class Response(val status: Int, val contentType: String, val body: ByteArray, val headers: Map<String, String> = emptyMap()) {
    companion object {
        fun json(status: Int, json: String) = Response(status, "application/json; charset=utf-8", json.toByteArray())
        fun error(status: Int, message: String) = json(status, """{"error":${quote(message)}}""")
    }
}

/** JSON string literal. */
fun quote(s: String): String = buildString {
    append('"')
    for (c in s) when (c) {
        '"' -> append("\\\""); '\\' -> append("\\\\"); '\n' -> append("\\n"); '\r' -> append("\\r"); '\t' -> append("\\t")
        else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
    }
    append('"')
}

const val MAX_BODY_BYTES = 64 * 1024
private const val MAX_HEADER_BYTES = 16 * 1024

/** Reads one HTTP/1.x request, or null if it is malformed or too large. */
fun readRequest(input: InputStream): Request? {
    val head = StringBuilder()
    var total = 0
    // Read header bytes up to the blank line.
    while (true) {
        val b = input.read()
        if (b < 0) return null
        head.append(b.toChar())
        if (++total > MAX_HEADER_BYTES) return null
        if (head.endsWith("\r\n\r\n")) break
    }
    val lines = head.trimEnd().split("\r\n")
    val parts = lines.first().split(" ")
    if (parts.size < 2) return null
    val headers = lines.drop(1).mapNotNull { line ->
        val i = line.indexOf(':')
        if (i <= 0) null else line.substring(0, i).trim().lowercase() to line.substring(i + 1).trim()
    }.toMap()
    val length = headers["content-length"]?.toIntOrNull() ?: 0
    if (length < 0 || length > MAX_BODY_BYTES) return null
    val body = ByteArray(length)
    var read = 0
    while (read < length) {
        val n = input.read(body, read, length - read)
        if (n < 0) return null
        read += n
    }
    val target = parts[1]
    val q = target.indexOf('?')
    val path = if (q < 0) target else target.substring(0, q)
    val query = if (q < 0) emptyMap() else target.substring(q + 1).split('&').filter { it.isNotEmpty() }.associate {
        val e = it.indexOf('=')
        if (e < 0) decode(it) to "" else decode(it.substring(0, e)) to decode(it.substring(e + 1))
    }
    return Request(parts[0].uppercase(), path, query, headers, String(body, Charsets.UTF_8))
}

private fun decode(s: String): String = try { java.net.URLDecoder.decode(s, "UTF-8") } catch (e: IllegalArgumentException) { s }

fun writeResponse(out: OutputStream, r: Response) {
    val reason = when (r.status) {
        200 -> "OK"; 204 -> "No Content"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 404 -> "Not Found"
        405 -> "Method Not Allowed"; 409 -> "Conflict"; 429 -> "Too Many Requests"; else -> "Error"
    }
    val head = buildString {
        append("HTTP/1.1 ${r.status} $reason\r\n")
        append("Content-Type: ${r.contentType}\r\n")
        append("Content-Length: ${r.body.size}\r\n")
        append("Cache-Control: no-store\r\n")
        append("X-Content-Type-Options: nosniff\r\n")
        append("Referrer-Policy: no-referrer\r\n")
        append("Connection: close\r\n")
        r.headers.forEach { (k, v) -> append("$k: $v\r\n") }
        append("\r\n")
    }
    out.write(head.toByteArray())
    out.write(r.body)
    out.flush()
}

/** Constant-time comparison so the access code can't be guessed byte by byte from timing. */
fun tokenMatches(given: String?, expected: String): Boolean =
    expected.isNotEmpty() && given != null &&
        MessageDigest.isEqual(given.toByteArray(), expected.toByteArray())

/**
 * Locks out after repeated wrong codes: [maxFailures] failures lock everyone out for
 * [lockMillis]. ponytail: global (not per-IP) lock; fine for a single-household LAN device.
 */
class FailureLimiter(private val maxFailures: Int = 10, private val lockMillis: Long = 60_000L) {
    private var failures = 0
    private var lockedUntil = 0L

    @Synchronized fun locked(now: Long): Boolean = now < lockedUntil

    @Synchronized fun fail(now: Long) {
        if (++failures >= maxFailures) {
            lockedUntil = now + lockMillis
            failures = 0
        }
    }

    @Synchronized fun succeed() { failures = 0 }
}

/**
 * Minimal blocking HTTP server for the LAN dashboard: one coroutine accepts, each connection is
 * handled on the IO dispatcher and closed after one response. ponytail: no keep-alive or TLS;
 * add them only if the dashboard ever leaves the home network (it should not).
 */
class WebServer(private val port: Int, private val requestMillis: Long = 10_000L, private val handler: suspend (Request) -> Response) {
    private var socket: ServerSocket? = null
    private var job: Job? = null

    // Its own few threads: a burst of slow or stalled browsers must never tie up the app's shared IO threads.
    private val connections = Dispatchers.IO.limitedParallelism(8)

    // Being served or waiting for one of those threads; any more are turned away.
    private val open = Semaphore(MAX_OPEN)

    /** The port in use: [port], or the one the system picked when that is 0. */
    internal val localPort get() = socket?.localPort ?: -1

    fun start(scope: CoroutineScope) {
        val server = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(port))
        }
        socket = server
        job = scope.launch(Dispatchers.IO) {
            while (isActive && !server.isClosed) {
                val client = try {
                    server.accept()
                } catch (e: IOException) {
                    // Closed by stop(), or a passing failure (out of file handles, a client gone already).
                    if (!server.isClosed) delay(ACCEPT_RETRY_MILLIS)
                    continue
                }
                if (!open.tryAcquire()) {
                    client.closeQuietly()
                    continue
                }
                launch(connections) { serve(client) }.invokeOnCompletion {
                    client.closeQuietly() // also when stop() came before this connection's turn
                    open.release()
                }
            }
        }
        DiagLog.log("web", "listening on port $localPort")
    }

    fun stop() {
        job?.cancel()
        try { socket?.close() } catch (_: IOException) {}
        socket = null
    }

    private suspend fun serve(client: Socket) = coroutineScope {
        client.use { s ->
            try {
                s.soTimeout = 5_000
                // The read timeout restarts with every byte, so a client sending one now and then needs its own limit.
                val limit = launch(Dispatchers.Default) { delay(requestMillis); s.closeQuietly() }
                val request = try { readRequest(BufferedInputStream(s.getInputStream())) } finally { limit.cancel() }
                val response = if (request == null) Response.error(400, "Bad request") else handler(request)
                writeResponse(s.getOutputStream(), response)
            } catch (e: Exception) {
                DiagLog.log("web", "request failed: ${e.javaClass.simpleName}")
            }
        }
    }

    /** Thrown on from here, a failed close would end the whole app. */
    private fun Socket.closeQuietly() {
        try { close() } catch (_: IOException) {}
    }

    private companion object {
        const val MAX_OPEN = 32
        const val ACCEPT_RETRY_MILLIS = 500L
    }
}

