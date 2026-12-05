package com.homedeck.deck

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class WakeOnLanTest {
    @Test
    fun magicPacketIsSixFfThenMacRepeatedSixteenTimes() {
        val packet = WakeOnLan.magicPacket("aa-bb:cc:dd:ee:ff")
        assertEquals(102, packet.size)
        assertArrayEquals(ByteArray(6) { 0xFF.toByte() }, packet.copyOfRange(0, 6))
        assertArrayEquals(WakeOnLan.parseMac("AA:BB:CC:DD:EE:FF"), packet.copyOfRange(6, 12))
        assertArrayEquals(WakeOnLan.parseMac("AA:BB:CC:DD:EE:FF"), packet.copyOfRange(96, 102))
    }

    @Test
    fun invalidMacIsRejected() {
        assertThrows(IllegalArgumentException::class.java) { WakeOnLan.parseMac("AA:BB:CC:DD:EE") }
        assertThrows(IllegalArgumentException::class.java) { WakeOnLan.parseMac("AA:BB:CC:DD:EE:GG") }
    }
}
