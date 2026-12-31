package com.homedeck.alarm

import android.content.Context
import android.os.SystemClock
import androidx.core.content.edit
import com.homedeck.settings.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** This many checks in a row without an answer and the phone counts as away; one can be missed while it is there. */
private const val AWAY_AFTER_CHECKS = 2

/** Follows whether the phone chosen in Settings is in range. While it is away only urgent low sounds. */
class PhoneWatch(
    context: Context,
    private val settings: Flow<Settings>,
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
    private val bluetoothReady: () -> Boolean = { bluetoothReady(context) },
    /** Whether the phone with this address answers. Replaced in tests. */
    internal var check: suspend (String) -> Boolean = { phoneInRange(context, it) },
) {
    private val _away = MutableStateFlow(false)
    private val _answered = MutableStateFlow(false)
    private val _lastSeen = MutableStateFlow(elapsed())

    /** True while the phone has missed its last [AWAY_AFTER_CHECKS] checks. */
    val away: StateFlow<Boolean> get() = _away

    /** Whether the phone answered the latest check; false until the first one finishes. */
    val answered: StateFlow<Boolean> get() = _answered

    /**
     * When the phone was last in range (or monitoring start), in [SystemClock.elapsedRealtime] time. Not wall-clock:
     * the Show boots with a clock weeks behind, and the jump once it syncs would count as weeks away and pause alarms.
     */
    val lastSeen: StateFlow<Long> get() = _lastSeen

    /**
     * Address of the phone that is away, kept over a restart: an update or power cut must not sound an alarm that
     * was paused. SharedPreferences, because it has to be known before the first alarm evaluation.
     */
    private val stored by lazy { context.getSharedPreferences("phone_presence", Context.MODE_PRIVATE) }

    /** Call before the first alarm evaluation: [away] is what it was before a restart by the time this returns. */
    fun start(scope: CoroutineScope) {
        _away.value = stored.contains("away")
        scope.launch {
            // Restarts at once when another phone is chosen, so the new phone starts afresh.
            settings.map { if (it.glucoseEnabled) it.alarmPhoneBluetooth.trim() else "" }.distinctUntilChanged().collectLatest(::watch)
        }
    }

    private suspend fun watch(phone: String) {
        val wasAway = phone.isNotEmpty() && stored.getString("away", null) == phone
        _lastSeen.value = elapsed()
        var missed = if (wasAway) AWAY_AFTER_CHECKS else 0
        if (!wasAway) stored.edit { remove("away") }
        _away.value = wasAway
        _answered.value = false
        if (phone.isEmpty()) return
        // A phone that can't be checked counts as here, so give Bluetooth a minute to start before asking.
        if (wasAway) withTimeoutOrNull(60_000L) { while (!bluetoothReady()) delay(1_000L) }
        var lastCheck: Long? = null
        while (true) {
            // Wake often so a new interval applies quickly, but only page the phone on its interval.
            val interval = settings.first().alarmPhoneCheckSeconds * 1_000L
            val now = elapsed()
            if (lastCheck == null || now - lastCheck >= interval) {
                lastCheck = now
                _answered.value = check(phone)
                if (_answered.value) _lastSeen.value = elapsed()
                missed = if (_answered.value) 0 else missed + 1
                setAway(phone, missed >= AWAY_AFTER_CHECKS)
            }
            delay(10_000L)
        }
    }

    private fun setAway(phone: String, away: Boolean) {
        _away.value = away
        if (away != (stored.getString("away", null) == phone)) stored.edit { if (away) putString("away", phone) else remove("away") }
    }
}
