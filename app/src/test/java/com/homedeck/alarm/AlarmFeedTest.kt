package com.homedeck.alarm

import com.homedeck.glucose.GlucoseState
import com.homedeck.glucose.MonitoringIssue
import com.homedeck.glucose.Trend
import com.homedeck.settings.GlucoseUnit
import com.homedeck.settings.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import com.homedeck.glucose.GlucoseReading as StoredReading

/** From glucose state and settings to what sounds: the feed and the real evaluator together, on a clock the test moves. */
class AlarmFeedTest {
    private val watching = Settings(onboardingComplete = true, lluEmailPresent = true)
    private val noon = LocalDateTime.of(2026, 12, 9, 12, 0) // a Wednesday

    private var feed = AlarmFeed()
    private var alarms = AlarmState()
    private var now = 1_800_000_000_000L
    private var elapsed = 5_000_000L

    private fun wait(minutes: Number) {
        val millis = (minutes.toDouble() * MINUTE_MILLIS).toLong()
        now += millis
        elapsed += millis
    }

    private fun reading(mgdl: Double, person: String? = "a", ageMinutes: Int = 0, trend: Trend? = null) =
        GlucoseState(latest = StoredReading(now - ageMinutes * MINUTE_MILLIS, mgdl, trend, connectionId = person), lastSuccessMillis = now)

    private fun decide(
        state: GlucoseState,
        settings: Settings = watching,
        held: Boolean = false,
        pausedUntil: Long = 0L,
        startRefused: Boolean = false,
        online: Boolean = true,
        at: LocalDateTime = noon,
    ) = feed.decide(state, settings, held, pausedUntil, startRefused, online, now, elapsed, at)

    /** What the evaluator would sound for this decision, keeping its state as [AlarmController] does. */
    private fun sound(decision: AlarmFeed.Decision): AlarmType? {
        val update = decision.update ?: return null
        val result = AlarmEvaluator.evaluate(update.reading, now, update.settings, if (update.newEpisode) AlarmState() else alarms)
        alarms = result.state
        return result.sound
    }

    @Test
    fun onlyUrgentLowSoundsWhileAlarmsAreHeldBack() {
        val nightOnly = watching.copy(alarmHoursLimited = true, alarmFromHour = 22, alarmToHour = 7)
        val ways = mapOf<String, (GlucoseState) -> AlarmFeed.Decision>(
            "switched off" to { decide(it, watching.copy(alarmEnabled = false)) },
            "phone away or muted" to { decide(it, held = true) },
            "paused" to { decide(it, pausedUntil = now + 1) },
            "outside alarm hours" to { decide(it, nightOnly) },
            "quiet hours" to { decide(it, watching.copy(alarmQuietHours = true), at = noon.withHour(23)) },
        )
        for ((why, decideWith) in ways) {
            for ((mgdl, expected) in listOf(50.0 to AlarmType.URGENT_LOW, 65.0 to null, 300.0 to null)) {
                feed = AlarmFeed()
                alarms = AlarmState()
                assertEquals("$why, $mgdl mg/dL", expected, sound(decideWith(reading(mgdl))))
            }
        }
        for ((mgdl, expected) in listOf(65.0 to AlarmType.LOW, 300.0 to AlarmType.HIGH)) {
            alarms = AlarmState()
            assertEquals("a pause that ended", expected, sound(decide(reading(mgdl), pausedUntil = now)))
            assertEquals("inside alarm hours", expected, sound(decide(reading(mgdl), nightOnly, at = noon.withHour(23))))
        }
    }

    @Test
    fun urgentLowSoundsWhateverElseIsWrong() {
        val low = reading(50.0)
        val troubles = mapOf<String, () -> AlarmFeed.Decision>(
            "offline" to { decide(low, online = false) },
            "service refused" to { decide(low, startRefused = true) },
            "sign-in rejected" to { decide(low.copy(failure = MonitoringIssue.AUTHENTICATION)) },
            "no login read" to { decide(low.copy(notConfigured = true)) },
        )
        for ((what, decision) in troubles) {
            feed = AlarmFeed()
            alarms = AlarmState()
            assertEquals(what, AlarmType.URGENT_LOW, sound(decision()))
        }
    }

    @Test
    fun highAndNoDataSwitchOffOnTheirOwn() {
        val noHigh = watching.copy(alarmHigh = false)
        assertNull(sound(decide(reading(300.0), noHigh)))
        assertEquals(AlarmType.LOW, sound(decide(reading(65.0), noHigh)))
        assertEquals(AlarmType.STALE, sound(decide(reading(120.0, ageMinutes = 60), noHigh)))

        feed = AlarmFeed()
        alarms = AlarmState()
        val noData = watching.copy(alarmNoData = false)
        val old = decide(reading(120.0, ageMinutes = 60), noData)
        assertNull(sound(old))
        assertNotNull("the screen still warns", old.update!!.display.monitoringIssue)
        assertEquals(AlarmType.HIGH, sound(decide(reading(300.0), noData)))
        alarms = AlarmState()
        assertEquals(AlarmType.URGENT_LOW, sound(decide(reading(50.0), noData.copy(alarmHigh = false), startRefused = true)))
    }

    /** Settings refuse such levels, but a damaged or older file can hold them. */
    @Test
    fun levelsThatMakeNoSenseFallBackToTheDefaults() {
        for ((what, settings, mgdl, expected) in listOf(
            Case("low below urgent low would miss a low", watching.copy(lowMgDl = 20), 65.0, AlarmType.LOW),
            Case("high below low would sound for 110", watching.copy(highMgDl = 60), 110.0, null),
            Case("urgent low above low would overstate it", watching.copy(urgentLowMgDl = 80), 65.0, AlarmType.LOW),
        )) {
            alarms = AlarmState()
            assertEquals(what, expected, sound(decide(reading(mgdl), settings)))
        }
    }

    private data class Case(val what: String, val settings: Settings, val mgdl: Double, val expected: AlarmType?)

    @Test
    fun nothingSoundsUntilGlucoseIsSetUpAndOn() {
        for (settings in listOf(
            watching.copy(glucoseEnabled = false),
            watching.copy(onboardingComplete = false),
            watching.copy(lluEmailPresent = false),
        )) {
            feed = AlarmFeed()
            val decision = decide(reading(50.0), settings, online = false, startRefused = true)
            assertNull(sound(decision))
            assertFalse(decision.configured)
        }
        val demo = decide(reading(50.0).copy(demo = true), watching.copy(lluEmailPresent = false), online = false)
        assertEquals("demo mode needs no login or network", AlarmType.URGENT_LOW, sound(demo))
    }

    @Test
    fun onlyTheSelectedPersonsReadingsCount() {
        val watchingB = watching.copy(lluPatientId = "b")
        assertNull(sound(decide(reading(50.0, person = "a"), watchingB)))
        assertEquals(AlarmType.URGENT_LOW, sound(decide(reading(50.0, person = "b"), watchingB)))
        feed = AlarmFeed()
        alarms = AlarmState()
        assertEquals("nobody selected: whoever the account shares", AlarmType.URGENT_LOW, sound(decide(reading(50.0, person = "a"))))
    }

    @Test
    fun anotherPersonStartsAfresh() {
        assertEquals(AlarmType.LOW, sound(decide(reading(65.0, person = "a"))))
        alarms = alarms.acknowledge(AlarmType.LOW)
        assertNull("dismissed", sound(decide(reading(64.0, person = "a"))))
        assertEquals("a dismissal is not passed on", AlarmType.LOW, sound(decide(reading(64.0, person = "b"))))
    }

    @Test
    fun missingDataSoundsAtItsDeadlineAndNotBefore() {
        val none = GlucoseState()
        assertNull(sound(decide(none)))
        wait(19.9)
        assertNull(sound(decide(none)))
        wait(0.1)
        val decision = decide(none)
        assertEquals(AlarmType.STALE, sound(decision))
        assertEquals(MonitoringIssue.MISSING_DATA, decision.update?.display?.monitoringIssue)
        assertNull("a reading ends it", sound(decide(reading(110.0))))
    }

    @Test
    fun aReadingThatStopsComingSoundsEvenWhilePollsSucceed() {
        val last = reading(110.0)
        assertNull(sound(decide(last)))
        wait(20)
        assertNull(sound(decide(last.copy(lastSuccessMillis = now))))
        wait(0.1)
        assertEquals(AlarmType.STALE, sound(decide(last.copy(lastSuccessMillis = now))))
    }

    /** Choosing someone else, or clearing history, leaves nothing to show for a moment. That is not missing data. */
    @Test
    fun switchingPersonOrRestartingGivesTheFirstReadingItsTime() {
        val none = GlucoseState()
        val changes = mapOf<String, () -> Settings>(
            "another person" to { watching.copy(lluPatientId = "b") },
            "restarted" to { feed.restartMonitoring(); watching },
        )
        for ((what, change) in changes) {
            feed = AlarmFeed()
            alarms = AlarmState()
            sound(decide(reading(110.0)))
            wait(300)
            val settings = change()
            assertNull(what, sound(decide(none, settings)))
            wait(19.9)
            assertNull(what, sound(decide(none, settings)))
            wait(0.1)
            assertEquals("$what, but not for ever", AlarmType.STALE, sound(decide(none, settings)))
        }
    }

    @Test
    fun beingOfflineSoundsAfterTwoMinutesInARow() {
        val fine = { reading(110.0) }
        assertNull(sound(decide(fine(), online = false)))
        wait(1.9)
        assertNull(sound(decide(fine(), online = false)))
        assertNull("back for a moment", sound(decide(fine())))
        wait(1.9)
        assertNull("counts from the start again", sound(decide(fine(), online = false)))
        wait(2)
        val decision = decide(fine(), online = false)
        assertEquals(AlarmType.STALE, sound(decision))
        assertEquals(MonitoringIssue.OFFLINE, decision.issue)
    }

    /** The Show boots with a clock weeks behind, which then jumps. */
    @Test
    fun aClockThatJumpsIsNotMissingData() {
        val none = GlucoseState()
        sound(decide(reading(110.0))) // past the wait for the first reading
        feed.restartMonitoring()
        assertNull(sound(decide(none)))
        now += 21 * 24 * 60 * MINUTE_MILLIS
        assertNull(sound(decide(none)))
        wait(20)
        assertEquals("the wait itself still ends", AlarmType.STALE, sound(decide(none)))
    }

    @Test
    fun alarmsFromBeforeARestartWaitForTheFirstReading() {
        assertNull("nothing known yet: leave the restored alarms alone", decide(GlucoseState()).update)
        assertNotNull(decide(reading(110.0)).update)
        assertNotNull("only the first time", decide(GlucoseState()).update)

        feed = AlarmFeed()
        assertEquals("a known problem doesn't wait", AlarmType.STALE, sound(decide(GlucoseState(failure = MonitoringIssue.AUTHENTICATION))))
        feed = AlarmFeed()
        assertNotNull("nor does switching glucose off", decide(GlucoseState(), watching.copy(glucoseEnabled = false)).update)
    }

    @Test
    fun theScreenGetsWhatTheSettingsSay() {
        val settings = watching.copy(units = GlucoseUnit.MMOL, alarmBrightnessPercent = 40, alarmSnoozeMinutes = 7, staleMinutes = 9)
        val update = decide(reading(54.6, trend = Trend.FALLING_QUICKLY), settings).update!!
        assertEquals("rounded as shown", 55, update.reading!!.mgdl)
        assertEquals(AlarmController.Display(GlucoseUnit.MMOL, .4f, "Falling fast", Trend.FALLING_QUICKLY, null, 7), update.display)
        assertEquals(9, update.settings.staleMinutes)
        assertEquals(7, update.settings.snoozeMinutes)
        assertEquals(GlucoseUnit.MG_DL, decide(reading(110.0), settings.copy(units = GlucoseUnit.MG_DL)).update!!.display.units)
    }
}
