package com.homedeck.diagnostics

import com.homedeck.alarm.AlarmController
import com.homedeck.glucose.GlucoseReading
import com.homedeck.glucose.GlucoseState
import com.homedeck.glucose.PollHealth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsTest {
    @Test fun redactsSecretsAndEmails() {
        val out = DiagLog.redact(
            "password=hunter2 user john@example.com " +
                """{"token":"abc123"} Authorization: Basic dXNlcjpwYXNz Bearer eyJhbGciOi.payload""",
        )
        assertFalse(out.contains("hunter2"))
        assertFalse(out.contains("abc123"))
        assertFalse(out.contains("dXNlcjpwYXNz"))
        assertFalse(out.contains("eyJhbGciOi"))
        assertFalse(out.contains("john@example.com"))
        assertTrue(out.contains("password=[redacted]"))
    }

    @Test fun ringBufferKeepsNewestLines() {
        DiagLog.clear()
        repeat(DiagLog.CAPACITY + 50) { DiagLog.log("T", "msg$it", nowMillis = 0L) }
        val lines = DiagLog.lines()
        assertEquals(DiagLog.CAPACITY, lines.size)
        assertTrue(lines.last().endsWith("msg249"))
        assertTrue(lines.first().endsWith("msg50"))
    }

    @Test fun reportNeverShowsGlucoseValueOrRawError() {
        val glucose = GlucoseState(
            latest = GlucoseReading(timestampMillis = 1_000_000L, mgdl = 987.0, trend = null),
            lastSuccessMillis = 1_000_000L,
            error = "login failed password=hunter2",
        )
        val rows = diagnosticRows(
            DeviceFacts(), glucose, PollHealth(), AlarmController.Status(), 0L, 1_060_000L,
        )
        val report = diagnosticsReport(rows, listOf("ok"))
        assertFalse(report.contains("987"))
        assertFalse(report.contains("hunter2"))
        assertTrue(report.contains("Reading age: 1 min"))
    }

    @Test fun durationTextUsesCoarseUnits() {
        assertEquals("30s", durationText(30_000))
        assertEquals("5m", durationText(5 * 60_000))
        assertEquals("3h", durationText(3 * 3_600_000))
        assertEquals("2d", durationText(2 * 86_400_000L))
    }
}
