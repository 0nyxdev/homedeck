package com.homedeck.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WakePcTest {
    @Test
    fun aMagicPacketIsSixFfThenTheAddressSixteenTimes() {
        val hex = magicPacket("02:00:5e:10:00:fF")!!.joinToString("") { "%02x".format(it) }
        assertEquals("ff".repeat(6) + "02005e1000ff".repeat(16), hex)
    }

    @Test
    fun notAnAddress() = listOf("", "02:00:5e:10:00", "02-00-5e-10-00-ff", "02:00:5e:10:00:zz").forEach { assertNull(it, magicPacket(it)) }
}
