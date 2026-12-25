package com.homedeck.alarm

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A chosen file plays; anything wrong with it plays the built-in tone instead of silence. */
@RunWith(AndroidJUnit4::class)
class AlarmSoundTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = soundFolder(context).apply { mkdirs() }
    private val good = File(folder, "zz-test-good.wav")
    private val broken = File(folder, "zz-test-broken.mp3")
    private val empty = File(folder, "zz-test-empty.mp3")

    private fun playing(name: String): Any? =
        AlarmController::class.java.getDeclaredField(name).apply { isAccessible = true }.get(AlarmController)

    private fun play(sound: String) {
        AlarmController.stopTest()
        AlarmController.test(AlarmType.LOW, volumePercent = 5, showScreen = false, sound = sound)
    }

    @After
    fun cleanUp() {
        AlarmController.stopTest()
        listOf(good, broken, empty).forEach { it.delete() }
    }

    @Test
    fun playsTheFileOrFallsBackToTheTone() {
        good.writeBytes(wav(AlarmTones.samples(AlarmType.HIGH)))
        broken.writeText("not audio")
        empty.createNewFile()
        val listed = alarmSoundFiles(context)
        assertTrue(good.name in listed && broken.name in listed)
        assertFalse(empty.name in listed)

        play(good.name)
        assertNotNull(playing("player"))
        assertNull(playing("track"))
        assertTrue((playing("player") as android.media.MediaPlayer).isPlaying)

        for (bad in listOf(broken.name, empty.name, "zz-gone.mp3", "../zz-test-good.wav", BUILT_IN_SOUND)) {
            play(bad)
            assertNull(bad, playing("player"))
            assertNotNull(bad, playing("track"))
        }
        AlarmController.stopTest()
        assertEquals(null to null, playing("player") to playing("track"))
    }

    @Test
    fun onlyPlayableFilesAreAdded() {
        fun add(name: String, bytes: ByteArray) = runCatching { saveAlarmSound(context, name, bytes.inputStream()) }
        val audio = wav(AlarmTones.samples(AlarmType.LOW))
        assertTrue(add(good.name, audio).isSuccess)
        assertTrue(add(broken.name, "not audio".toByteArray()).isFailure)
        assertTrue(add("../zz-test-out.wav", audio).isFailure)
        assertTrue(add("zz-test.txt", audio).isFailure)
        val files = alarmSoundFiles(context)
        assertTrue(good.name in files)
        assertFalse(files.any { it.startsWith("zz-test") && it != good.name })
    }

    private fun wav(samples: ShortArray): ByteArray = ByteBuffer.allocate(44 + samples.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray()).putInt(36 + samples.size * 2).put("WAVEfmt ".toByteArray()).putInt(16)
        putShort(1).putShort(1).putInt(AlarmTones.RATE).putInt(AlarmTones.RATE * 2).putShort(2).putShort(16)
        put("data".toByteArray()).putInt(samples.size * 2)
        samples.forEach { putShort(it) }
    }.array()
}
