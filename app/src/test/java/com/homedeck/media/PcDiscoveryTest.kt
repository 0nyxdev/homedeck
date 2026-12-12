package com.homedeck.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PcDiscoveryTest {
    @Test
    fun searchesOwnSubnetFirstThenTheUsualHomeRanges() {
        val hosts = PcDiscovery.candidates("192.168.30.136")
        assertEquals("192.168.30.1", hosts.first())
        assertFalse("never itself", "192.168.30.136" in hosts)
        assertEquals(254 * 3 - 1, hosts.size)
        assertEquals("192.168.1.1", hosts[253])
        // Already on a usual range: no duplicates.
        assertEquals(254 * 2 - 1, PcDiscovery.candidates("192.168.1.20").size)
        assertEquals(254 * 2, PcDiscovery.candidates(null).size)
    }

    @Test
    fun aMovedPcIsLookedForWhereItLastWasFirst() {
        val hosts = PcDiscovery.candidates("192.168.30.136", near = "10.0.5.7")
        assertEquals("10.0.5.1", hosts.first())
        assertEquals("192.168.30.1", hosts[254])
        assertEquals(254 * 4 - 1, hosts.size)
        // A hostname has no /24 to search.
        assertEquals(PcDiscovery.candidates("192.168.30.136"), PcDiscovery.candidates("192.168.30.136", near = "my-pc"))
    }

    @Test
    fun onlyAPcThatCantBeReachedIsSearchedFor() {
        assertTrue(isUnreachable(java.net.ConnectException("refused")))
        assertTrue(isUnreachable(java.net.SocketTimeoutException()))
        assertTrue("someone else at its address", isUnreachable(javax.net.ssl.SSLHandshakeException("PC certificate changed")))
        assertFalse("it answered: it's there", isUnreachable(PcRefused("PC did not accept the request")))
        assertFalse(isUnreachable(IllegalStateException()))
    }
}
