package com.homedeck.glucose

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

const val STALE_AFTER_MINUTES = 15L
const val DELAYED_AFTER_MINUTES = 5L
private const val FUTURE_TOLERANCE_MINUTES = 5L
private const val DAY_MILLIS = 24L * 60 * 60 * 1000
private const val RENEW_MARGIN_MILLIS = 60_000L

enum class FreshnessState { NotConfigured, Connecting, Live, Delayed, Stale, Disconnected, AuthRequired, Error }

data class GlucoseState(
    val latest: GlucoseReading? = null,
    /** The reading before [latest], used for the calculated delta. */
    val previous: GlucoseReading? = null,
    /** Last time an API request succeeded. Not the same as a fresh reading. */
    val lastSuccessMillis: Long? = null,
    /** Safe, user-facing message; never contains credentials or tokens. */
    val error: String? = null,
    val authRequired: Boolean = false,
    val notConfigured: Boolean = false,
    /** True while demo mode is on. UI must label every value shown from this state as simulated. */
    val demo: Boolean = false,
) {
    /** Minutes since the measurement (not the fetch). Null when there is no reading. */
    fun ageMinutes(nowMillis: Long): Long? =
        latest?.let { (nowMillis - it.timestampMillis) / 60_000 }

    fun isStale(nowMillis: Long, thresholdMinutes: Long = STALE_AFTER_MINUTES): Boolean {
        val age = ageMinutes(nowMillis) ?: return true
        return age > thresholdMinutes || age < -FUTURE_TOLERANCE_MINUTES
    }

    /** Calculated mg/dL per minute from the last two readings. Null when unknown or the gap is over 15 min. */
    fun deltaPerMinute(): Double? {
        val a = latest ?: return null
        val b = previous ?: return null
        val minutes = (a.timestampMillis - b.timestampMillis) / 60_000.0
        return if (minutes <= 0 || minutes > STALE_AFTER_MINUTES) null else (a.mgdl - b.mgdl) / minutes
    }

    fun freshness(nowMillis: Long, thresholdMinutes: Long = STALE_AFTER_MINUTES): FreshnessState {
        return when {
            notConfigured -> FreshnessState.NotConfigured
            authRequired -> FreshnessState.AuthRequired
            latest == null -> if (error != null) FreshnessState.Error else FreshnessState.Connecting
            isStale(nowMillis, thresholdMinutes) -> if (error != null) FreshnessState.Disconnected else FreshnessState.Stale
            ageMinutes(nowMillis)!! > DELAYED_AFTER_MINUTES -> FreshnessState.Delayed
            else -> FreshnessState.Live
        }
    }
}

/**
 * Owns the LibreLinkUp session and the Room history. [credentials] is read on each
 * poll, so the user can change or clear it without restarting. Calls are serialised.
 *
 * Real polls and demo readings both go through [store], so the UI and alarms see one state.
 */
class GlucoseRepository(
    private val client: LibreLinkUpClient,
    private val dao: GlucoseDao,
    private val credentials: suspend () -> LibreLinkUpCredentials?,
    /** Selected person (LibreLinkUp patientId), or null for the first connection. */
    private val preferredPatientId: suspend () -> String? = { null },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Retention for real and demo history, set from settings. */
    @Volatile
    var historyRetentionDays: Int = 30

    private val _state = MutableStateFlow(GlucoseState())
    val state: StateFlow<GlucoseState> = _state.asStateFlow()

    /** Demo mode is session-only (not persisted): a restart always returns to real monitoring. */
    var demoMode: Boolean = false
        internal set

    private val mutex = Mutex()
    private var session: LibreLinkUpSession? = null
    private var hydrated = false

    private fun currentSource() = if (demoMode) ReadingSource.DEMO else ReadingSource.LIBRE_LINK_UP

    /** Stored readings for the current mode (real or demo) between the two times. */
    fun history(fromMillis: Long, toMillis: Long): Flow<List<GlucoseEntity>> =
        dao.range(fromMillis, toMillis, currentSource().name)

    /**
     * Fetches the graph, stores it, and returns the newest reading received (null if none).
     * Does nothing while demo mode is on, so real polling never mixes with simulated data.
     */
    suspend fun poll(): GlucoseReading? = mutex.withLock {
        if (demoMode) return null
        try {
            if (!hydrated) hydrate()
            val readings = fetch()
            val newest = store(readings, ReadingSource.LIBRE_LINK_UP, clock())
            _state.value = _state.value.copy(
                lastSuccessMillis = clock(),
                error = null,
                authRequired = false,
                notConfigured = false,
            )
            newest
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.value = _state.value.copy(
                error = (e as? LibreLinkUpException)?.message ?: "Connection problem, will retry",
                authRequired = e is LibreLinkUpException.InvalidCredentials,
                notConfigured = e is LibreLinkUpException.NotConfigured,
            )
            throw e
        }
    }

    /** Deletes all stored history and the cached session. */
    suspend fun deleteAll() = mutex.withLock {
        dao.deleteAll()
        session = null
    }

    /** Drop the cached session, e.g. after the credentials were changed. */
    suspend fun forgetSession() = mutex.withLock { session = null }

    /** Switches to demo mode: clears old demo rows and the real state. Real polls become no-ops. */
    suspend fun enterDemo() = mutex.withLock {
        demoMode = true
        session = null
        hydrated = false
        dao.deleteSource(ReadingSource.DEMO.name)
        _state.value = GlucoseState(demo = true)
    }

    /** Leaves demo mode, deletes demo rows and resets state so real polling starts clean. */
    suspend fun exitDemo() = mutex.withLock {
        demoMode = false
        dao.deleteSource(ReadingSource.DEMO.name)
        hydrated = false
        _state.value = GlucoseState()
    }

    /** Stores simulated readings. Ignored unless demo mode is on. */
    internal suspend fun ingestDemo(readings: List<GlucoseReading>) = mutex.withLock {
        if (demoMode) store(readings, ReadingSource.DEMO, clock())
    }

    /** Seeds the state from the newest stored real reading, so the UI is not empty after a restart. */
    private suspend fun hydrate() {
        hydrated = true
        val recent = dao.recent(ReadingSource.LIBRE_LINK_UP.name, 2).map { it.toReading() }
        if (recent.isNotEmpty()) _state.value = merge(_state.value, recent)
    }

    /** Upserts, prunes, and folds the readings into state. Returns the newest of [readings]. */
    private suspend fun store(readings: List<GlucoseReading>, source: ReadingSource, now: Long): GlucoseReading? {
        val rows = readings.map { it.copy(source = source, receivedAt = it.receivedAt ?: now) }
        dao.upsert(rows.map { it.toEntity() })
        dao.pruneOlderThan(now - historyRetentionDays * DAY_MILLIS)
        _state.value = merge(_state.value, rows)
        return rows.maxByOrNull { it.timestampMillis }
    }

    /** Keeps the two newest distinct readings. Existing state wins on a timestamp tie. */
    private fun merge(current: GlucoseState, incoming: List<GlucoseReading>): GlucoseState {
        val newest = (listOfNotNull(current.latest, current.previous) + incoming)
            .distinctBy { it.timestampMillis }
            .sortedByDescending { it.timestampMillis }
        return current.copy(latest = newest.getOrNull(0), previous = newest.getOrNull(1))
    }

    private suspend fun fetch(): List<GlucoseReading> {
        val creds = credentials() ?: throw LibreLinkUpException.NotConfigured()
        return try {
            graphFor(activeSession(creds))
        } catch (e: LibreLinkUpException.SessionExpired) {
            session = null
            graphFor(activeSession(creds))
        }
    }

    private suspend fun activeSession(creds: LibreLinkUpCredentials): LibreLinkUpSession {
        session?.takeIf { it.expiresAtMillis - clock() > RENEW_MARGIN_MILLIS }?.let { return it }
        return client.login(creds).also { session = it }
    }

    private suspend fun graphFor(current: LibreLinkUpSession): List<GlucoseReading> {
        val patientId = current.patientId
            ?: chooseConnection(client.connections(current), preferredPatientId())?.patientId
            ?: throw LibreLinkUpException.NoConnections()
        session = current.copy(patientId = patientId)
        return client.graph(current, patientId).map { it.copy(connectionId = patientId) }
    }
}
