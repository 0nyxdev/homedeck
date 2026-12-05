package com.homedeck.glucose

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

const val STALE_AFTER_MINUTES = 15L
private const val FUTURE_TOLERANCE_MINUTES = 5L
private const val RETENTION_MILLIS = 30L * 24 * 60 * 60 * 1000
private const val RENEW_MARGIN_MILLIS = 60_000L

data class GlucoseState(
    val latest: GlucoseReading? = null,
    /** Last time an API request succeeded. Not the same as a fresh reading. */
    val lastSuccessMillis: Long? = null,
    /** Safe, user-facing message; never contains credentials or tokens. */
    val error: String? = null,
    val authRequired: Boolean = false,
) {
    /** Minutes since the measurement (not the fetch). Null when there is no reading. */
    fun ageMinutes(nowMillis: Long): Long? =
        latest?.let { (nowMillis - it.timestampMillis) / 60_000 }

    fun isStale(nowMillis: Long, thresholdMinutes: Long = STALE_AFTER_MINUTES): Boolean {
        val age = ageMinutes(nowMillis) ?: return true
        return age > thresholdMinutes || age < -FUTURE_TOLERANCE_MINUTES
    }
}

/**
 * Owns the LibreLinkUp session and the Room history. [credentials] is read on each
 * poll, so the user can change or clear it without restarting. Calls are serialised.
 */
class GlucoseRepository(
    private val client: LibreLinkUpClient,
    private val dao: GlucoseDao,
    private val credentials: suspend () -> LibreLinkUpCredentials?,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(GlucoseState())
    val state: StateFlow<GlucoseState> = _state.asStateFlow()

    private val mutex = Mutex()
    private var session: LibreLinkUpSession? = null

    fun history(fromMillis: Long, toMillis: Long): Flow<List<GlucoseEntity>> =
        dao.range(fromMillis, toMillis)

    /** Fetches the graph, stores it, and returns the newest reading received (null if none). */
    suspend fun poll(): GlucoseReading? = mutex.withLock {
        try {
            val readings = fetch()
            val now = clock()
            dao.upsert(readings.map { it.toEntity() })
            dao.pruneOlderThan(now - RETENTION_MILLIS)
            val newest = readings.maxByOrNull { it.timestampMillis }
            _state.value = _state.value.copy(
                latest = listOfNotNull(_state.value.latest, newest).maxByOrNull { it.timestampMillis },
                lastSuccessMillis = now,
                error = null,
                authRequired = false,
            )
            newest
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.value = _state.value.copy(
                error = (e as? LibreLinkUpException)?.message ?: "Connection problem, will retry",
                authRequired = e is LibreLinkUpException.InvalidCredentials ||
                    e is LibreLinkUpException.NotConfigured,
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
            ?: client.patientIds(current).firstOrNull()
            ?: throw LibreLinkUpException.NoConnections()
        session = current.copy(patientId = patientId)
        return client.graph(current, patientId)
    }
}
