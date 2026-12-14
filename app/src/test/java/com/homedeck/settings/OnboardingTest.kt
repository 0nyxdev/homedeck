package com.homedeck.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingTest {
    @Test
    fun onlyAPassingLoginTestUnlocksNext() {
        assertTrue(loginWorks("LibreLinkUp: connected, no readings yet\nHome Assistant: not configured"))
        assertTrue(loginWorks("LibreLinkUp: demo mode is on, real connection not tested"))
        assertFalse(loginWorks(null))
        assertFalse(loginWorks("Testing..."))
        assertFalse(loginWorks("LibreLinkUp: HTTP 401\nHome Assistant: not configured"))
    }
}
