package com.homedeck.alarm

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.os.Looper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAudioTrack
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.ShadowPowerManager
import org.robolectric.shadows.util.DataSource
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.time.Duration

/**
 * The real controller on simulated Android 11, the Show's version: that an alarm sounds, keeps sounding, comes back and
 * cleans up. What a speaker does with it only the tests on a device can tell.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [30], shadows = [AlarmControllerTest.BreakableTrack::class])
class AlarmControllerTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val audio = context.getSystemService(AudioManager::class.java)
    private val notifications = shadowOf(context.getSystemService(NotificationManager::class.java))
    private val sounding get() = AlarmController.status.value.sounding
    private val track get() = field<AudioTrack>("track")
    private val player get() = field<MediaPlayer>("player")

    @Before
    fun setUp() {
        BreakableTrack.broken = false
        BreakableTrack.volume = -1f
        startProcess()
        audio.setStreamVolume(AudioManager.STREAM_ALARM, 3, 0)
    }

    @After
    fun tearDown() {
        feed(110)
        AlarmController.stopTest()
        soundFolder(context).deleteRecursively()
        context.getSharedPreferences("alarm_state", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun anAlarmTakesOverAndGivesEverythingBack() {
        feed(50)
        assertEquals(AlarmType.URGENT_LOW, sounding)
        assertEquals(AudioTrack.PLAYSTATE_PLAYING, track!!.playState)
        assertEquals("over and over, until it is dealt with", -1, BreakableTrack.loops)
        assertEquals("the stream is raised", audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), alarmVolume())
        assertEquals("our own volume is the setting", .8f, BreakableTrack.volume, .001f)
        assertTrue(ShadowPowerManager.getLatestWakeLock().isHeld)
        assertNotNull(shadowOf(audio).lastAudioFocusRequest)
        val shown = notifications.allNotifications.single()
        assertNotNull("opens over the lock screen", shown.fullScreenIntent)

        feed(110)
        assertNull(sounding)
        assertNull(track)
        assertEquals(3, alarmVolume())
        assertFalse(ShadowPowerManager.getLatestWakeLock().isHeld)
        assertNotNull(shadowOf(audio).lastAbandonedAudioFocusRequest)
        assertEquals(0, notifications.size())
    }

    @Test
    fun aPhoneSilencesOnlyTheAlarmItSaw() {
        feed(65)
        assertEquals(AlarmType.LOW, sounding)
        assertFalse(AlarmController.silence(AlarmType.HIGH, snooze = false))
        feed(50) // got worse while the finger was on its way
        assertFalse(AlarmController.silence(AlarmType.LOW, snooze = false))
        assertEquals(AlarmType.URGENT_LOW, sounding)
        assertTrue(AlarmController.silence(AlarmType.URGENT_LOW, snooze = false))
        assertNull(sounding)
        val state = AlarmController.status.value.state
        assertTrue("still comes back", AlarmType.URGENT_LOW in state.snoozedUntil)
    }

    @Test
    fun aPhoneEndsATestWithoutTouchingAlarms() {
        val before = AlarmController.status.value.state
        AlarmController.test(AlarmType.LOW)
        assertTrue(AlarmController.status.value.test)
        assertTrue(AlarmController.silence(AlarmType.LOW, snooze = false))
        assertNull(sounding)
        assertEquals(before, AlarmController.status.value.state)
    }

    @Test
    fun aVolumeChosenDuringTheAlarmIsKept() {
        feed(50)
        audio.setStreamVolume(AudioManager.STREAM_ALARM, 2, 0)
        feed(110)
        assertEquals(2, alarmVolume())
    }

    @Test
    fun repeatedUpdatesKeepTheSameSoundPlaying() {
        feed(50)
        val playing = track
        repeat(5) { pass(30); feed(50) }
        assertTrue(playing === track)
        assertEquals(AudioTrack.PLAYSTATE_PLAYING, playing!!.playState)
    }

    @Test
    fun aWorseAlarmReplacesTheSound() {
        feed(65)
        val low = track
        feed(50)
        assertEquals(AlarmType.URGENT_LOW, sounding)
        assertEquals(AudioTrack.PLAYSTATE_STOPPED, low!!.playState)
        assertEquals(AudioTrack.PLAYSTATE_PLAYING, track!!.playState)
        feed(110)
        assertEquals("the volume from before both", 3, alarmVolume())
    }

    @Test
    fun aSnoozedAlarmComesBack() {
        feed(65)
        AlarmController.snooze(AlarmType.LOW)
        assertNull(sounding)
        assertNull(track)
        pass(10 * 60 - 1)
        feed(65)
        assertNull(sounding)
        pass(1)
        feed(65)
        assertEquals(AlarmType.LOW, sounding)
        assertEquals(AudioTrack.PLAYSTATE_PLAYING, track!!.playState)
    }

    @Test
    fun aDismissedUrgentLowComesBackAfterFifteenMinutes() {
        feed(50)
        AlarmController.acknowledge(AlarmType.URGENT_LOW)
        assertNull(sounding)
        pass(15 * 60 - 1)
        feed(50)
        assertNull(sounding)
        pass(1)
        feed(50)
        assertEquals(AlarmType.URGENT_LOW, sounding)
    }

    @Test
    fun urgentLowSoundsThroughADismissedLow() {
        feed(65)
        AlarmController.acknowledge(AlarmType.LOW)
        assertNull(sounding)
        feed(50)
        assertEquals(AlarmType.URGENT_LOW, sounding)
    }

    @Test
    fun aRestartKeepsASnoozeButNotOneThatCannotBeRight() {
        feed(65)
        AlarmController.snooze(AlarmType.LOW)
        startProcess()
        feed(65)
        assertNull("still snoozed", sounding)
        pass(10 * 60)
        feed(65)
        assertEquals(AlarmType.LOW, sounding)

        // Saved while the clock was wrong: it would hold the alarm for a year.
        val state = AlarmState(setOf(AlarmType.URGENT_LOW), setOf(AlarmType.URGENT_LOW), mapOf(AlarmType.URGENT_LOW to System.currentTimeMillis() + 365 * 86_400_000L))
        feed(110)
        AlarmStateStore.save(context, AlarmStateStore.Snapshot(state, null))
        startProcess()
        feed(50)
        assertEquals(AlarmType.URGENT_LOW, sounding)
    }

    @Test
    fun aSoundThatFailsIsReportedAndTriedAgain() {
        BreakableTrack.broken = true
        feed(50)
        assertEquals("the screen still shows it", AlarmType.URGENT_LOW, sounding)
        assertTrue(AlarmController.status.value.playbackFailed)
        assertEquals(1, notifications.size())

        BreakableTrack.broken = false
        pass(29)
        feed(50)
        assertTrue("not on every update", AlarmController.status.value.playbackFailed)
        pass(1)
        feed(50)
        assertFalse(AlarmController.status.value.playbackFailed)
        assertEquals(AudioTrack.PLAYSTATE_PLAYING, track!!.playState)
        feed(110)
        assertEquals(3, alarmVolume())
    }

    @Test
    fun aMissingSoundFileFallsBackToTheTone() {
        feed(50, sound = "gone.mp3")
        assertNull(player)
        assertEquals(AudioTrack.PLAYSTATE_PLAYING, track!!.playState)
        assertFalse(AlarmController.status.value.playbackFailed)
    }

    @Test
    fun aSoundFileThatBreaksWhilePlayingFallsBackToTheTone() {
        addSound("chosen.mp3")
        feed(50, sound = "chosen.mp3")
        assertTrue(player!!.isPlaying)
        assertTrue(player!!.isLooping)
        assertNull(track)

        shadowOf(player!!).invokeErrorListener(MediaPlayer.MEDIA_ERROR_SERVER_DIED, 0)
        assertNull(player)
        assertEquals(AudioTrack.PLAYSTATE_PLAYING, track!!.playState)

        // And when the tone fails as well, the next updates try the whole alarm again.
        feed(110)
        feed(50, sound = "chosen.mp3")
        BreakableTrack.broken = true
        shadowOf(player!!).invokeErrorListener(MediaPlayer.MEDIA_ERROR_SERVER_DIED, 0)
        assertTrue(AlarmController.status.value.playbackFailed)
        BreakableTrack.broken = false
        pass(30)
        feed(50, sound = "chosen.mp3")
        assertTrue(player!!.isPlaying)
        assertNull("not both at once", track)
    }

    @Test
    fun aQuietStartReachesFullVolumeInAMinute() {
        feed(50, startFull = false)
        assertEquals(.16f, BreakableTrack.volume, .001f)
        pass(30)
        assertTrue(BreakableTrack.volume in .4f..<.8f)
        pass(30)
        assertEquals(.8f, BreakableTrack.volume, .001f)
    }

    @Test
    fun aMutedAlarmStreamIsShown() {
        feed(50, volume = 0)
        assertTrue(AlarmController.status.value.audioMuted)
        feed(110)
        feed(50)
        assertFalse(AlarmController.status.value.audioMuted)
    }

    @Test
    fun aTestEndsByItselfAndGivesWayToARealAlarm() {
        feed(110)
        AlarmController.test(AlarmType.HIGH, volumePercent = 10, showScreen = false)
        assertEquals(.1f, BreakableTrack.volume, .001f)
        feed(110)
        assertNotNull("an ordinary update leaves it playing", track)
        pass(10)
        assertNull(track)
        assertEquals(3, alarmVolume())

        AlarmController.test(AlarmType.HIGH, volumePercent = 10, showScreen = false)
        feed(50)
        assertEquals(AlarmType.URGENT_LOW, sounding)
        assertEquals("at the alarm's own volume", .8f, BreakableTrack.volume, .001f)
        pass(10)
        AlarmController.stopTest()
        AlarmController.test(AlarmType.HIGH)
        assertEquals("and no test touches it", AlarmType.URGENT_LOW, sounding)
        assertEquals(AudioTrack.PLAYSTATE_PLAYING, track!!.playState)
    }

    private fun feed(mgdl: Int, sound: String = BUILT_IN_SOUND, volume: Int = 80, startFull: Boolean = true) {
        val now = System.currentTimeMillis()
        AlarmController.update(
            GlucoseReading(now, mgdl), AlarmSettings(snoozeMinutes = 10), volume, now,
            sounds = AlarmType.entries.associateWith { sound }, startFull = startFull,
        )
    }

    /** Moves the monotonic clock and runs what falls due. */
    private fun pass(seconds: Int) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds.toLong()))

    private fun alarmVolume() = audio.getStreamVolume(AudioManager.STREAM_ALARM)

    private fun addSound(name: String) {
        val file = File(soundFolder(context).apply { mkdirs() }, name).apply { writeText("audio") }
        ShadowMediaPlayer.addMediaInfo(DataSource.toDataSource(file.path), ShadowMediaPlayer.MediaInfo(2_000, 0))
    }

    /** As after a restart: only what was saved is known. The controller is one object per process, so it is wiped by hand. */
    private fun startProcess() {
        AlarmController.stopTest()
        for ((name, value) in mapOf("appContext" to null, "state" to AlarmState(), "lastReading" to null, "playingType" to null, "restoredDeadlinesPending" to true)) {
            ReflectionHelpers.setStaticField(AlarmController::class.java, name, value)
        }
        AlarmController.init(context)
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> field(name: String): T? = ReflectionHelpers.getStaticField(AlarmController::class.java, name) as T?

    /** Robolectric's track, which can also refuse to play, and tells the volume it was given. */
    @Implements(AudioTrack::class)
    class BreakableTrack : ShadowAudioTrack() {
        @Implementation
        fun setVolume(gain: Float): Int {
            volume = gain
            return AudioTrack.SUCCESS
        }

        /** Robolectric takes no 16-bit samples: unanswered, every tone would look cut short. */
        @Implementation
        fun native_write_short(samples: ShortArray, offset: Int, size: Int, format: Int, blocking: Boolean): Int = size

        @Implementation
        fun setLoopPoints(start: Int, end: Int, count: Int): Int {
            loops = count
            return if (broken) AudioTrack.ERROR_INVALID_OPERATION else AudioTrack.SUCCESS
        }

        companion object {
            var broken = false
            var volume = -1f
            var loops = 0
        }
    }
}
