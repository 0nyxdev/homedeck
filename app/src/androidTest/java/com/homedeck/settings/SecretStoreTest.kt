package com.homedeck.settings

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SecretStoreTest {
    @Test
    fun roundTripsUnicodeAndHidesPlaintext() {
        val secret = "p@ss wörd ✓ 123"
        val enc = SecretStore.encrypt(secret)
        assertEquals(secret, SecretStore.decrypt(enc))
        assertEquals(false, enc.contains("wörd"))
    }

    @Test
    fun sameInputEncryptsDifferentlyEachTime() {
        // Fresh random IV per call; identical ciphertext would mean IV reuse.
        assertNotEquals(SecretStore.encrypt("token"), SecretStore.encrypt("token"))
    }

    @Test
    fun tamperedCiphertextIsRejected() {
        val enc = SecretStore.encrypt("token")
        val bytes = android.util.Base64.decode(enc, android.util.Base64.NO_WRAP)
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()
        val tampered = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        assertThrows(Exception::class.java) { SecretStore.decrypt(tampered) }
    }
}
