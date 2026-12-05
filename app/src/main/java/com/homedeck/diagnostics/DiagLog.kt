package com.homedeck.diagnostics

import java.text.SimpleDateFormat
import java.util.Locale

/**
 * In-memory ring buffer of recent app events. Nothing is written to disk. Every message is
 * redacted before it is stored, so [lines] is safe to copy into a report.
 */
object DiagLog {
    const val CAPACITY = 200

    private val lock = Any()
    private val entries = ArrayDeque<String>(CAPACITY)
    private val clock = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun log(tag: String, message: String, nowMillis: Long = System.currentTimeMillis()) {
        val line = synchronized(lock) { "${clock.format(nowMillis)} $tag: ${redact(message)}" }
        synchronized(lock) {
            if (entries.size == CAPACITY) entries.removeFirst()
            entries.addLast(line)
        }
    }

    fun lines(): List<String> = synchronized(lock) { entries.toList() }

    fun clear() = synchronized(lock) { entries.clear() }

    private val keyValue = Regex(
        """(?i)(password|passwd|pwd|token|secret|api[_-]?key|authorization|cookie|session)(["']?\s*[:=]\s*["']?)(?:(?:Basic|Bearer)\s+)?[^\s"'&,;]+""",
    )
    private val bearer = Regex("""(?i)\bbearer\s+[A-Za-z0-9._~+/=-]+""")
    private val email = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val opaque = Regex("""[A-Za-z0-9_-]{32,}""")

    /** Removes passwords, tokens, auth headers, email addresses and long opaque strings. */
    internal fun redact(text: String): String = text
        .replace(keyValue) { "${it.groupValues[1]}${it.groupValues[2]}[redacted]" }
        .replace(bearer, "Bearer [redacted]")
        .replace(email, "[email]")
        .replace(opaque, "[redacted]")
}
