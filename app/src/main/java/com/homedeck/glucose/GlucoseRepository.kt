package com.homedeck.glucose

import com.homedeck.diagnostics.DiagLog
import com.homedeck.ui.glucose.ratePerMinute
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

const val STALE_AFTER_MINUTES = 15L
const val DELAYED_AFTER_MINUTES = 5L
internal const val FUTURE_TOLERANCE_MILLIS = 5 * 60_000L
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
    val failure: MonitoringIssue? = null,
    val failureSinceElapsedMillis: Long? = null,
    val lastNewReadingMillis: Long? = null,
) {
    /** Minutes since the measurement (not the fetch). Null when there is no reading. */
    fun ageMinutes(nowMillis: Long): Long? =
        latest?.let { (nowMillis - it.timestampMillis) / 60_000 }

    fun isStale(nowMillis: Long, thresholdMinutes: Long = STALE_AFTER_MINUTES): Boolean {
        val timestamp = latest?.timestampMillis ?: return true
        return nowMillis - timestamp !in -FUTURE_TOLERANCE_MILLIS..thresholdMinutes * 60_000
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
    private val elapsedClock: () -> Long = { System.nanoTime() / 1_000_000 },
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
    /** The selected person [session] was opened for; null is the account's first connection. */
    private var sessionPreferred: String? = null
    private var hydrated = false

    private fun currentSource() = if (demoMode) ReadingSource.DEMO else ReadingSource.LIBRE_LINK_UP

    /** Stored readings for the current mode (real or demo) between the two times. */
    fun history(fromMillis: Long, toMillis: Long): Flow<List<GlucoseEntity>> =
        dao.range(fromMillis, toMillis, currentSource().name).catch { e ->
            storageFailed(e) // thrown on, it would take down the screen that shows it, alarms included
            emit(emptyList())
        }

    /**
     * Fetches the graph, stores it, and returns the newest reading received (null if none).
     * Does nothing while demo mode is on, so real polling never mixes with simulated data.
     */
    suspend fun poll(): GlucoseReading? = mutex.withLock {
        if (demoMode) return null
        try {
            val preferred = preferredPatientId()
            if (!hydrated) hydrate(preferred)
            val current = _state.value
            if (preferred != null && current.latest?.connectionId != null && current.latest.connectionId != preferred) {
                _state.value = GlucoseState()
            }
            // Also when the choice is cleared: the session remembers the old person, and would keep reporting them.
            if (preferred != sessionPreferred || (preferred != null && session?.patientId != preferred)) session = null
            sessionPreferred = preferred
            val readings = fetch(preferred)
            if (preferred != preferredPatientId()) return null
            val newest = store(readings, ReadingSource.LIBRE_LINK_UP, clock())
            _state.value = _state.value.copy(
                lastSuccessMillis = clock(),
                error = null,
                authRequired = false,
                notConfigured = false,
                failure = null,
                failureSinceElapsedMillis = null,
            )
            newest
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.value = _state.value.copy(
                error = (e as? LibreLinkUpException)?.message ?: "Connection problem, will retry",
                authRequired = e is LibreLinkUpException.InvalidCredentials,
                notConfigured = e is LibreLinkUpException.NotConfigured,
                failure = when (e) {
                    is LibreLinkUpException.NotConfigured -> null
                    is LibreLinkUpException.InvalidCredentials, is LibreLinkUpException.TermsNotAccepted,
                    is LibreLinkUpException.SessionExpired -> MonitoringIssue.AUTHENTICATION
                    is LibreLinkUpException.NoConnections -> MonitoringIssue.NO_SHARED_SOURCE
                    is LibreLinkUpException.RateLimited -> MonitoringIssue.RATE_LIMITED
                    else -> MonitoringIssue.REQUEST_FAILED
                },
                failureSinceElapsedMillis = _state.value.failureSinceElapsedMillis ?: elapsedClock(),
            )
            throw e
        }
    }

    /** Deletes all stored history and the cached session. False when the history couldn't be deleted. */
    suspend fun deleteAll(): Boolean = mutex.withLock {
        val deleted = storage { dao.deleteAll() } != null
        session = null
        _state.value = GlucoseState(demo = demoMode)
        deleted
    }

    /** Drop the session and any live reading when changing the account or selected person. */
    suspend fun forgetSession() = mutex.withLock {
        session = null
        if (!demoMode) _state.value = GlucoseState()
    }

    /** Switches to demo mode: clears old demo rows and the real state. Real polls become no-ops. */
    suspend fun enterDemo() = mutex.withLock {
        demoMode = true
        session = null
        hydrated = false
        storage { dao.deleteSource(ReadingSource.DEMO.name) }
        _state.value = GlucoseState(demo = true)
    }

    /** Leaves demo mode, deletes demo rows and resets state so real polling starts clean. */
    suspend fun exitDemo() = mutex.withLock {
        demoMode = false
        storage { dao.deleteSource(ReadingSource.DEMO.name) }
        hydrated = false
        _state.value = GlucoseState()
    }

    /** Stores simulated readings. Ignored unless demo mode is on. */
    internal suspend fun ingestDemo(readings: List<GlucoseReading>) = mutex.withLock {
        if (demoMode) store(readings, ReadingSource.DEMO, clock())
    }

    /** Seeds the state from the newest stored real reading, so the UI is not empty after a restart. */
    private suspend fun hydrate(preferred: String?) {
        hydrated = true
        val recent = storage { dao.recent(ReadingSource.LIBRE_LINK_UP.name, 2, preferred).map { it.toReading() } }.orEmpty()
        if (recent.isNotEmpty()) _state.value = merge(_state.value, recent)
    }

    /** Upserts, prunes, and folds the readings into state. Returns the newest of [readings]. */
    private suspend fun store(readings: List<GlucoseReading>, source: ReadingSource, now: Long): GlucoseReading? {
        val current = _state.value
        val rows = readings
            .filter { it.timestampMillis <= now + FUTURE_TOLERANCE_MILLIS }
            .associateBy { it.timestampMillis }.values
            .map { it.copy(source = source, receivedAt = it.receivedAt ?: now) }
            .let { if (source == ReadingSource.LIBRE_LINK_UP) withMeasuredTrend(it) else it }
        storage {
            dao.upsert(rows.map { it.toEntity() })
            dao.pruneOlderThan(now - historyRetentionDays * DAY_MILLIS)
        }
        val merged = merge(current, rows)
        val newest = merged.latest
        _state.value = if (newest != null && (current.latest == null ||
                newest.connectionId != current.latest.connectionId || newest.timestampMillis > current.latest.timestampMillis)
        ) merged.copy(lastNewReadingMillis = now) else merged
        return rows.maxByOrNull { it.timestampMillis }
    }

    /**
     * Runs a history read or write; null when it fails. A full disk or damaged database costs the chart its history,
     * but must never keep a reading that was fetched from the screen and the alarms.
     */
    private suspend fun <T> storage(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        storageFailed(e)
        null
    }

    private fun storageFailed(e: Throwable) = DiagLog.log("storage", "glucose history failed: ${e.javaClass.simpleName}")

    /**
     * LibreLinkUp's arrow can say steady through a fast rise, so the arrow comes from the readings: the same
     * 15-minute fitted rate the screen shows, in Abbott's bands. Without that much history the provider's arrow stays.
     */
    private suspend fun withMeasuredTrend(rows: List<GlucoseReading>): List<GlucoseReading> {
        // Of the incoming rows only the live (newest) one joins; ratePerMinute skips stored history beside live readings.
        // Only this person's: after switching person, the other's readings would bend the arrow.
        val stored = storage { dao.recent(ReadingSource.LIBRE_LINK_UP.name, 30, rows.firstOrNull()?.connectionId) }.orEmpty()
        val history = stored + listOfNotNull(rows.maxByOrNull { it.timestampMillis }?.toEntity())
        return rows.map { r -> ratePerMinute(history, r.timestampMillis, r.mgdl)?.let { r.copy(trend = Trend.forRate(it)) } ?: r }
    }

    /** Keeps the two newest distinct readings. Incoming corrections win on a timestamp tie. */
    private fun merge(current: GlucoseState, incoming: List<GlucoseReading>): GlucoseState {
        val connection = incoming.firstOrNull()?.connectionId ?: current.latest?.connectionId
        val newest = (incoming + listOfNotNull(current.latest, current.previous))
            .filter { it.connectionId == connection }
            .distinctBy { it.timestampMillis }
            .sortedByDescending { it.timestampMillis }
        return current.copy(latest = newest.getOrNull(0), previous = newest.getOrNull(1))
    }

    private suspend fun fetch(preferred: String?): List<GlucoseReading> {
        val creds = credentials() ?: throw LibreLinkUpException.NotConfigured()
        return try {
            graphFor(activeSession(creds), preferred)
        } catch (e: LibreLinkUpException.SessionExpired) {
            session = null
            graphFor(activeSession(creds), preferred)
        }
    }

    private suspend fun activeSession(creds: LibreLinkUpCredentials): LibreLinkUpSession {
        session?.takeIf { it.expiresAtMillis - clock() > RENEW_MARGIN_MILLIS }?.let { return it }
        return client.login(creds).also { session = it }
    }

    private suspend fun graphFor(current: LibreLinkUpSession, preferred: String?): List<GlucoseReading> {
        val patientId = current.patientId
            ?: chooseConnection(client.connections(current), preferred)?.patientId
            ?: throw LibreLinkUpException.NoConnections()
        session = current.copy(patientId = patientId)
        if (_state.value.latest?.connectionId?.let { it != patientId } == true) {
            _state.value = GlucoseState()
        }
        return client.graph(current, patientId).map { it.copy(connectionId = patientId) }
    }
}
