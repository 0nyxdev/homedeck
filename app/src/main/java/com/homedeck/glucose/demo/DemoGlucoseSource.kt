package com.homedeck.glucose.demo

import android.content.Context
import com.homedeck.glucose.GlucosePollService
import com.homedeck.glucose.GlucoseRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Feeds simulated readings into the same [GlucoseRepository] the real poll uses. Starts with a
 * 24 h backfill, then adds one reading per 5-minute slot as the clock reaches it (checked every [tickMillis]).
 * ponytail: no accelerated playback; add a speed factor if recordings need faster trends.
 */
class DemoGlucoseSource(
    private val repo: GlucoseRepository,
    private val scenario: DemoScenario,
    private val clock: () -> Long = System::currentTimeMillis,
    private val tickMillis: Long = 60_000L,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    fun start() {
        job = scope.launch {
            val now = clock()
            val curve = DemoCurve(scenario, now)
            repo.ingestDemo(curve.backfill())
            if (scenario == DemoScenario.STALE) return@launch
            var last = curve.slotOf(now)
            while (true) {
                delay(tickMillis)
                val slot = curve.slotOf(clock())
                if (slot > last) {
                    repo.ingestDemo(listOf(curve.readingAt(slot)))
                    last = slot
                }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }
}

private val controlLock = Mutex()
private var active: DemoGlucoseSource? = null

/** Switches the app to demo mode with [scenario]. Real polling stops feeding the store until [disableDemo]. */
suspend fun enableDemo(context: Context, scenario: DemoScenario) = controlLock.withLock {
    val repo = GlucosePollService.repository(context.applicationContext)
    active?.stop()
    repo.enterDemo()
    active = DemoGlucoseSource(repo, scenario).also { it.start() }
}

/** Stops the simulated source, deletes demo rows and returns to real monitoring. */
suspend fun disableDemo(context: Context) = controlLock.withLock {
    active?.stop()
    active = null
    GlucosePollService.repository(context.applicationContext).exitDemo()
}
