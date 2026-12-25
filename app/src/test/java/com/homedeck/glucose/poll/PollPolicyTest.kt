package com.homedeck.glucose.poll

import com.homedeck.glucose.GlucosePollService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PollPolicyTest {
    @Test
    fun backoffDoublesFromBaseAndCapsAtMax() {
        assertEquals(15_000L, GlucosePollService.backoffMs(1, jitter = 1.0))
        assertEquals(30_000L, GlucosePollService.backoffMs(2, jitter = 1.0))
        assertEquals(60_000L, GlucosePollService.backoffMs(3, jitter = 1.0))
        assertEquals(300_000L, GlucosePollService.backoffMs(10, jitter = 1.0))
    }

    @Test
    fun rateLimitWaitIsNeverATightLoopNorEndless() {
        // "Retry-After: 0" still backs off; a sane value wins; a huge one is capped (and can't overflow).
        assertTrue(GlucosePollService.rateLimitWaitMs(0, 1) >= 12_000L)
        assertEquals(600_000L, GlucosePollService.rateLimitWaitMs(600, 1))
        assertEquals(3_600_000L, GlucosePollService.rateLimitWaitMs(Long.MAX_VALUE, 1))
        assertTrue(GlucosePollService.rateLimitWaitMs(null, 1) >= 12_000L)
    }

    @Test
    fun backoffJitterIsWithinTwentyPercent() {
        assertEquals(12_000L, GlucosePollService.backoffMs(1, jitter = 0.8))
        assertEquals(18_000L, GlucosePollService.backoffMs(1, jitter = 1.2))
    }

    @Test
    fun clampKeepsIntervalInSafeRange() {
        assertEquals(30_000L, GlucosePollService.clampPollIntervalMs(1_000L))
        assertEquals(60_000L, GlucosePollService.clampPollIntervalMs(60_000L))
        assertEquals(300_000L, GlucosePollService.clampPollIntervalMs(600_000L))
    }

    @Test
    fun networkWakeRetriesOnlyFailingPollsOutsideRetryAfter() {
        assertTrue(GlucosePollService.shouldPollEarly(failures = 1, nowMs = 1_000, rateLimitedUntilMs = 0))
        assertFalse(GlucosePollService.shouldPollEarly(failures = 0, nowMs = 1_000, rateLimitedUntilMs = 0))
        assertFalse(GlucosePollService.shouldPollEarly(failures = 2, nowMs = 1_000, rateLimitedUntilMs = 2_000))
        assertTrue(GlucosePollService.shouldPollEarly(failures = 2, nowMs = 2_000, rateLimitedUntilMs = 2_000))
    }

    @Test
    fun askedPollRunsWithoutAFailureButStillWaitsOutRetryAfter() {
        assertTrue(GlucosePollService.shouldPollEarly(failures = 0, nowMs = 1_000, rateLimitedUntilMs = 0, asked = true))
        assertFalse(GlucosePollService.shouldPollEarly(failures = 1, nowMs = 1_000, rateLimitedUntilMs = 2_000, asked = true))
    }
}
