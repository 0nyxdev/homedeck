package com.homedeck.web

import com.homedeck.glucose.GlucoseState
import com.homedeck.settings.ImportedConfig
import com.homedeck.settings.Settings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebApiTest {
    private var now = 1_000_000L
    private var saved: ImportedConfig? = null
    private val settings = Settings(webEnabled = true, webToken = "ABCDEFGHJK")
    private val api = WebApi(
        WebDeps(
            settings = { settings },
            glucose = { GlucoseState() },
            history = { emptyList() },
            buttons = { emptyList() },
            exportConfig = { "{}" },
            importConfig = { Result.failure(IllegalArgumentException("bad")) },
            saveConfig = { saved = it },
            press = { Result.success(Unit) },
            page = { "<html>".toByteArray() },
            now = { now },
        ),
    )

    private fun get(path: String, token: String? = null) = runBlocking {
        api.handle(Request("GET", path, emptyMap(), token?.let { mapOf("authorization" to "Bearer $it") } ?: emptyMap(), ""))
    }

    @Test fun pageNeedsNoCodeButHasNoData() = assertEquals(200, get("/").status)

    @Test fun apiRejectsMissingOrWrongCode() {
        assertEquals(401, get("/api/state").status)
        assertEquals(401, get("/api/state", "WRONG").status)
        assertEquals(200, get("/api/state", "ABCDEFGHJK").status)
    }

    @Test fun locksOutAfterRepeatedWrongCodes() {
        repeat(10) { get("/api/state", "NOPE") }
        assertEquals(429, get("/api/state", "ABCDEFGHJK").status)
        now += 61_000
        assertEquals(200, get("/api/state", "ABCDEFGHJK").status)
    }

    @Test fun invalidConfigIsRejectedAndNotSaved() {
        val r = runBlocking { api.handle(Request("PUT", "/api/config", emptyMap(), mapOf("authorization" to "Bearer ABCDEFGHJK"), "x")) }
        assertEquals(400, r.status)
        assertNull(saved)
    }

    @Test fun emptyTokenNeverMatches() {
        assertFalse(tokenMatches("", ""))
        assertFalse(tokenMatches(null, "X"))
        assertTrue(tokenMatches("X", "X"))
    }

    @Test fun parsesRequestWithQueryAndBody() {
        val raw = "PUT /api/config?hours=6&a=b%20c HTTP/1.1\r\nHost: x\r\nContent-Length: 4\r\n\r\nbody"
        val r = readRequest(raw.byteInputStream())!!
        assertEquals("PUT", r.method)
        assertEquals("/api/config", r.path)
        assertEquals("6", r.query["hours"])
        assertEquals("b c", r.query["a"])
        assertEquals("body", r.body)
    }

    @Test fun rejectsOversizedBody() {
        val raw = "POST / HTTP/1.1\r\nContent-Length: ${MAX_BODY_BYTES + 1}\r\n\r\n"
        assertNull(readRequest(raw.byteInputStream()))
    }

    @Test fun accessCodesAreUnambiguous() {
        val code = newAccessCode()
        assertEquals(10, code.length)
        assertTrue(code.none { it in "01OIL" })
    }
}
