package com.homedeck.diagnostics

import androidx.core.content.edit
import android.content.Context
import com.homedeck.glucose.MonitoringIssue
import java.time.Instant

/** A bounded, on-device history. Only fixed event names and timestamps are persisted. */
internal class MonitoringAudit(context: Context) {
    private val prefs = context.getSharedPreferences("monitoring_audit", Context.MODE_PRIVATE)

    @Synchronized
    fun record(issue: MonitoringIssue?, configured: Boolean, receiving: Boolean, now: Long) {
        val status = when {
            !configured -> "DISABLED"
            issue != null -> issue.name
            receiving -> "RECEIVING"
            else -> "AWAITING_READING"
        }
        val previous = prefs.getString("status", null)
        if (previous == status) return
        val line = "${Instant.ofEpochMilli(now)} monitoring: $status"
        val recent = (lines() + line).takeLast(100)
        prefs.edit { putString("status", status).putString("events", recent.joinToString("\n")) }
    }

    fun lines(): List<String> = prefs.getString("events", null)?.lines().orEmpty()
}
