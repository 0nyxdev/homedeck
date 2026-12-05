package com.homedeck.glucose

import com.homedeck.alarm.AlarmEvaluator
import com.homedeck.alarm.AlarmSettings
import com.homedeck.alarm.AlarmState
import com.homedeck.alarm.AlarmType
import com.homedeck.alarm.GlucoseReading as AlarmReading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MonitoringIssueTest {
    private val now = 1_800_000_000_000L
    private val fresh = GlucoseState(latest = GlucoseReading(now, 109.0, Trend.STABLE))

    private fun issue(
        state: GlucoseState,
        elapsed: Long = 120_000,
        offlineSince: Long? = null,
        started: Long = now - 20 * 60_000,
    ) = state.monitoringIssue(now, elapsed, offlineSince, started, 20, false, false)

    @Test
    fun transientFailuresAreQuietAndSustainedFailuresHaveDistinctReasons() {
        assertNull(issue(fresh, 119_999, offlineSince = 0))
        assertEquals(MonitoringIssue.OFFLINE, issue(fresh, offlineSince = 0))
        val failed = fresh.copy(failure = MonitoringIssue.REQUEST_FAILED, failureSinceElapsedMillis = 0)
        assertNull(issue(failed, 119_999))
        assertEquals(MonitoringIssue.REQUEST_FAILED, issue(failed))
        assertEquals(MonitoringIssue.AUTHENTICATION, issue(failed.copy(failure = MonitoringIssue.AUTHENTICATION), 1))
        assertEquals(MonitoringIssue.RATE_LIMITED, issue(failed.copy(failure = MonitoringIssue.RATE_LIMITED)))
        assertNull(issue(fresh))
    }

    @Test
    fun successfulPollWithoutNewReadingsStillAlertsAtDeadline() {
        val old = GlucoseState(
            latest = GlucoseReading(now - 20 * 60_000 - 1, 52.0, Trend.STABLE),
            lastSuccessMillis = now,
        )
        assertEquals(MonitoringIssue.MISSING_DATA, issue(old))
        assertNull(issue(GlucoseState(), started = now - 1))
        assertEquals(MonitoringIssue.MISSING_DATA, issue(GlucoseState()))
        assertNull(issue(fresh.copy(demo = true), offlineSince = 0))
    }

    @Test
    fun thresholdAlarmsPreemptWarningAndStaleDismissalExpiresOnMonotonicTime() {
        val interrupted = AlarmSettings(monitoringInterrupted = true)
        val urgent = AlarmEvaluator.evaluate(AlarmReading(now, 52), now, interrupted, AlarmState())
        assertEquals(AlarmType.URGENT_LOW, urgent.sound)
        val high = AlarmEvaluator.evaluate(AlarmReading(now, 260), now, interrupted, AlarmState())
        assertEquals(AlarmType.HIGH, high.sound)

        val warning = AlarmEvaluator.evaluate(null, now, interrupted, AlarmState())
        assertEquals(AlarmType.STALE, warning.sound)
        val dismissed = AlarmEvaluator.evaluate(null, now, interrupted, warning.state.acknowledge(AlarmType.STALE))
        assertNull(dismissed.sound)
        val deadline = dismissed.state.snoozedUntil.getValue(AlarmType.STALE)
        val rolledBackWall = now - 60 * 60_000
        assertNull(AlarmEvaluator.evaluate(null, rolledBackWall, interrupted, dismissed.state, deadline - 1).sound)
        assertEquals(AlarmType.STALE, AlarmEvaluator.evaluate(null, rolledBackWall, interrupted, dismissed.state, deadline).sound)
        assertNull(AlarmEvaluator.evaluate(AlarmReading(now, 109), now, AlarmSettings(), warning.state).sound)
    }
}