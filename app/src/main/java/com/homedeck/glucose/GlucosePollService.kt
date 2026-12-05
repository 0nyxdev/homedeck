package com.homedeck.glucose

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.random.Random

/**
 * Foreground service that polls LibreLinkUp every [POLL_INTERVAL_MS]. Failures back off
 * exponentially (jittered, capped at [MAX_BACKOFF_MS]); a Retry-After wins. Invalid or
 * missing credentials stop the service rather than retry.
 *
 * Wiring: set [credentialsProvider] early (e.g. Application.onCreate) so boot restore works,
 * then call [start]. Use [repository] for the UI state.
 */
class GlucosePollService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loop: Job? = null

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
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // One loop at a time; a repeated start is a no-op.
        if (loop?.isActive != true) loop = scope.launch { pollLoop() }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun pollLoop() {
        val repo = repository(this)
        var failures = 0
        while (true) {
            val waitMs = try {
                repo.poll()
                failures = 0
                POLL_INTERVAL_MS
            } catch (e: CancellationException) {
                throw e
            } catch (e: LibreLinkUpException.NotConfigured) {
                stopSelf()
                return
            } catch (e: LibreLinkUpException.InvalidCredentials) {
                // Do not retry a rejected login; the user must reconfigure.
                stopSelf()
                return
            } catch (e: LibreLinkUpException.RateLimited) {
                failures++
                e.retryAfterSeconds?.times(1000) ?: backoffMs(failures)
            } catch (e: Exception) {
                failures++
                backoffMs(failures)
            }
            delay(waitMs)
        }
    }

    companion object {
        const val POLL_INTERVAL_MS = 60_000L
        const val MAX_BACKOFF_MS = 300_000L
        private const val BASE_BACKOFF_MS = 15_000L
        private const val CHANNEL_ID = "glucose_monitor"
        private const val NOTIFICATION_ID = 4102

        /** Set by the app to supply credentials; null means not configured. */
        @Volatile
        var credentialsProvider: (suspend () -> LibreLinkUpCredentials?)? = null

        @Volatile
        private var repo: GlucoseRepository? = null

        fun repository(context: Context): GlucoseRepository =
            repo ?: synchronized(this) {
                repo ?: GlucoseRepository(
                    client = LibreLinkUpClient(),
                    dao = HomeDeckDatabase.create(context.applicationContext).glucoseDao(),
                    credentials = { credentialsProvider?.invoke() },
                ).also { repo = it }
            }

        fun start(context: Context) {
            context.startForegroundService(Intent(context, GlucosePollService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, GlucosePollService::class.java))
        }

        internal fun backoffMs(failures: Int): Long {
            val base = BASE_BACKOFF_MS shl (failures - 1).coerceIn(0, 5)
            return (base * Random.nextDouble(0.8, 1.2)).toLong().coerceAtMost(MAX_BACKOFF_MS)
        }
    }
}
