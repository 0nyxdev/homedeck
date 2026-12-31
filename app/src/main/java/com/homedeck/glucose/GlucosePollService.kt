package com.homedeck.glucose

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.SystemClock
import com.homedeck.diagnostics.DiagLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random

/**
 * Foreground service that polls LibreLinkUp every [pollIntervalMs]. Failures back off
 * exponentially (jittered, capped at [MAX_BACKOFF_MS]); a Retry-After wins. A network
 * becoming available cuts a failure backoff short (but never a Retry-After). Invalid or
 * missing credentials stop the service rather than retry.
 *
 * Wiring: set [credentialsProvider] early (e.g. Application.onCreate) so boot restore works,
 * then call [start]. Use [repository] for the UI state.
 */
class GlucosePollService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loop: Job? = null
    private var network: NetworkMonitor? = null
    @Volatile private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Glucose monitoring", NotificationManager.IMPORTANCE_LOW)
            )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("HomeDeck glucose")
            .setContentText("Monitoring LibreLinkUp")
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .build()
        startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        up = true
        // ponytail: a stale wake from registration may skip one backoff; bounded to one extra try.
        network = NetworkMonitor(this) { wake.trySend(Unit) }.also { it.start() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        // One loop at a time; a repeated start only keeps it from stopping, see pollLoop.
        if (loop?.isActive != true) loop = scope.launch { pollLoop() }
        return START_STICKY
    }

    override fun onDestroy() {
        up = false
        network?.stop()
        scope.cancel()
        _health.value = PollHealth()
        super.onDestroy()
    }

    private suspend fun pollLoop() {
        val repo = repository(this)
        var failures = 0
        var rateLimitedUntil = 0L
        while (true) {
            // Stopping names the start it answers: a login saved while the old one was being refused started this
            // again, and must get its own try rather than be stopped along with it.
            val startId = lastStartId
            // Boot starts this whatever the settings say.
            if (enabledProvider?.invoke() == false) {
                if (stopSelfResult(startId)) return
                continue
            }
            var waitMs = 0L
            pollNowAsked = false
            try {
                repo.poll()
                DiagLog.log("poll", "ok")
                failures = 0
                waitMs = pollIntervalMs
            } catch (e: CancellationException) {
                throw e
            } catch (e: LibreLinkUpException.NotConfigured) {
                if (stopSelfResult(startId)) return
                continue
            } catch (e: LibreLinkUpException.InvalidCredentials) {
                // Do not retry a rejected login; the user must reconfigure.
                if (stopSelfResult(startId)) return
                continue
            } catch (e: LibreLinkUpException.RateLimited) {
                failures++
                waitMs = rateLimitWaitMs(e.retryAfterSeconds, failures)
                rateLimitedUntil = SystemClock.elapsedRealtime() + waitMs
            } catch (e: Exception) {
                failures++
                waitMs = backoffMs(failures)
                DiagLog.log("poll", "failed (${failures}x): ${repo.state.value.failure?.name ?: "UNKNOWN"}")
            }
            _health.value = PollHealth(
                consecutiveFailures = failures,
                nextAttemptAtMillis = System.currentTimeMillis() + waitMs,
            )
            waitOrWake(waitMs, failures, rateLimitedUntil)
        }
    }

    /** Sleeps [waitMs], returning early only when a network wake or [pollNow] is allowed by [shouldPollEarly]. */
    private suspend fun waitOrWake(waitMs: Long, failures: Int, rateLimitedUntil: Long) {
        val deadline = SystemClock.elapsedRealtime() + waitMs
        while (true) {
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (remaining <= 0) return
            // withTimeoutOrNull yields null on timer expiry, Unit when a wake arrives.
            withTimeoutOrNull(remaining) { wake.receive() } ?: return
            if (shouldPollEarly(failures, SystemClock.elapsedRealtime(), rateLimitedUntil, pollNowAsked)) return
        }
    }

    companion object {
        const val POLL_INTERVAL_MS = 60_000L
        const val MIN_POLL_INTERVAL_MS = 30_000L
        const val MAX_POLL_INTERVAL_MS = 300_000L
        const val MAX_BACKOFF_MS = 300_000L
        private const val BASE_BACKOFF_MS = 15_000L
        private const val CHANNEL_ID = "glucose_monitor"
        private const val NOTIFICATION_ID = 4102

        private val wake = Channel<Unit>(Channel.CONFLATED)

        @Volatile
        private var pollNowAsked = false

        /** Polls now instead of at the next interval, if monitoring is running. Still waits out a Retry-After. */
        fun pollNow() {
            pollNowAsked = true
            wake.trySend(Unit)
        }

        /** Set by the app to supply credentials; null means not configured. */
        @Volatile
        var credentialsProvider: (suspend () -> LibreLinkUpCredentials?)? = null

        /** Set by the app: false while glucose is turned off. */
        @Volatile
        var enabledProvider: (suspend () -> Boolean)? = null

        /** Success-path interval. Clamped to [MIN_POLL_INTERVAL_MS]..[MAX_POLL_INTERVAL_MS]. */
        @Volatile
        var pollIntervalMs: Long = POLL_INTERVAL_MS
            private set

        fun setPollIntervalMs(ms: Long) {
            pollIntervalMs = clampPollIntervalMs(ms)
        }

        private val _health = MutableStateFlow(PollHealth())

        /** Snapshot for diagnostics: failure streak and when the next attempt is due. */
        val health: StateFlow<PollHealth> = _health.asStateFlow()

        /** Set by the app: the selected LibreLinkUp person, or null for the first connection. */
        @Volatile
        var preferredPatientIdProvider: (suspend () -> String?)? = null

        /** Set by the app, before [repository] is first asked for; tests have their own server. */
        @Volatile
        internal var createClient: () -> LibreLinkUpClient = ::LibreLinkUpClient

        @Volatile
        private var repo: GlucoseRepository? = null

        fun repository(context: Context): GlucoseRepository =
            repo ?: synchronized(this) {
                repo ?: GlucoseRepository(
                    client = createClient(),
                    dao = HomeDeckDatabase.create(context.applicationContext).glucoseDao(),
                    credentials = { credentialsProvider?.invoke() },
                    preferredPatientId = { preferredPatientIdProvider?.invoke() },
                    elapsedClock = SystemClock::elapsedRealtime,
                ).also { repo = it }
            }

        /**
         * Starts the service. Background starts are refused on API 31+ with
         * ForegroundServiceStartNotAllowedException (a subclass of IllegalStateException); monitoring
         * then resumes on the next app launch.
         */
        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, GlucosePollService::class.java))
            } catch (e: IllegalStateException) {
                _health.value = PollHealth(startRefused = true)
            }
        }

        /** In the foreground, so stopping it is safe. */
        @Volatile private var up = false

        /**
         * One still starting is left to stop itself, which it does with glucose off or no login: Android ends the whole
         * app if a service is stopped between startForegroundService and startForeground, as after every update.
         */
        fun stop(context: Context) {
            if (up) context.stopService(Intent(context, GlucosePollService::class.java))
        }

        internal fun backoffMs(failures: Int, jitter: Double = Random.nextDouble(0.8, 1.2)): Long {
            val base = BASE_BACKOFF_MS shl (failures - 1).coerceIn(0, 5)
            return (base * jitter).toLong().coerceAtMost(MAX_BACKOFF_MS)
        }

        /**
         * A Retry-After (or lockout) is honoured, but never below the usual backoff, so "0" can't make a
         * tight loop of refused requests, and never above an hour, so a bogus huge value can't stop polling.
         */
        internal fun rateLimitWaitMs(retryAfterSeconds: Long?, failures: Int): Long =
            maxOf(backoffMs(failures), (retryAfterSeconds ?: 0L).coerceIn(0L, MAX_RETRY_AFTER_S) * 1000L)

        private const val MAX_RETRY_AFTER_S = 3_600L

        internal fun clampPollIntervalMs(ms: Long): Long =
            ms.coerceIn(MIN_POLL_INTERVAL_MS, MAX_POLL_INTERVAL_MS)

        /** A network wake only retries a failing poll; [asked] ([pollNow]) always polls. Neither before a Retry-After has elapsed. */
        internal fun shouldPollEarly(failures: Int, nowMs: Long, rateLimitedUntilMs: Long, asked: Boolean = false): Boolean =
            (asked || failures > 0) && nowMs >= rateLimitedUntilMs
    }
}

/** Diagnostics snapshot; [startRefused] is set when the OS refused a background start. */
data class PollHealth(
    val consecutiveFailures: Int = 0,
    val nextAttemptAtMillis: Long? = null,
    val startRefused: Boolean = false,
)
