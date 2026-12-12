package com.homedeck.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
