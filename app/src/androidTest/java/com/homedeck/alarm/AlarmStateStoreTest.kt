package com.homedeck.alarm

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AlarmStateStoreTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun clean() {
        context.getSharedPreferences("alarm_state", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() = clean()

    @Test
    fun saveThenLoadRestoresAcksSnoozesAndReading() {
        val snapshot = AlarmStateStore.Snapshot(
            state = AlarmState(
                active = setOf(AlarmType.LOW, AlarmType.STALE),
                acknowledged = setOf(AlarmType.LOW),
                snoozedUntil = mapOf(AlarmType.STALE to 1_765_000_900_000L),
            ),
            reading = GlucoseReading(timestampMillis = 1_765_000_000_000L, mgdl = 68),
        )
        AlarmStateStore.save(context, snapshot)

        // Fresh read from SharedPreferences, as after process death.
        assertEquals(snapshot, AlarmStateStore.load(context))
    }

    @Test
    fun nothingSavedLoadsAsNull() {
        assertNull(AlarmStateStore.load(context))
    }

    @Test
    fun corruptStoredJsonLoadsAsNullNotCrash() {
        context.getSharedPreferences("alarm_state", Context.MODE_PRIVATE).edit()
            .putString("snapshot", "{not json").commit()
        assertNull(AlarmStateStore.load(context))
    }
}
