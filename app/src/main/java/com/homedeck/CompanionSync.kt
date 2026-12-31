package com.homedeck

import android.os.SystemClock
import com.homedeck.admin.RemoteSupport
import com.homedeck.alarm.AlarmController
import com.homedeck.alarm.AlarmType
import com.homedeck.alarm.alarmSoundFiles
import com.homedeck.alarm.pairedDevices
import com.homedeck.glucose.formatGlucose
import com.homedeck.glucose.unitLabel
import com.homedeck.home.HomeAssistantException
import com.homedeck.link.ShowStatus
import com.homedeck.media.HaEntities
import com.homedeck.media.PcAudio
import com.homedeck.media.PcClient
import com.homedeck.media.PcDiscovery
import com.homedeck.media.PcDoor
import com.homedeck.media.PcPairing
import com.homedeck.media.SettingsReport
import com.homedeck.media.isUnreachable
import com.homedeck.media.localIpv4
import com.homedeck.settings.Settings
import com.homedeck.settings.alarmsQuietUntil
import com.homedeck.settings.remoteFields
import com.homedeck.ui.trendArrow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.LocalDateTime
import kotlin.math.roundToInt

private const val SETTINGS_SYNC_MS = 2_000L
private const val PC_SEARCH_MIN_MS = 60_000L
private const val PC_SEARCH_MAX_MS = 15 * 60_000L

/**
 * While a PC companion is paired, reports the editable settings to it every few seconds and applies
 * any edits made there.
 */
internal fun HomeDeckApp.syncCompanionSettings(scope: CoroutineScope) {
    PcDoor.shared.open(scope)
    scope.launch {
        settingsRepo.pcPairing.distinctUntilChanged().collectLatest { code ->
            val pairing = code?.let(PcPairing::parse)
            if (pairing == null) pcScreen.value = false
            PcDoor.shared.pairedWith(pairing?.token)
            val client = PcClient(pairing ?: return@collectLatest)
            var applied = 0L
            var error: String? = null
            var entityRequest: Long? = null
            var entityLookup: Deferred<HaEntities>? = null
            var failures = 0
            var searchGap = PC_SEARCH_MIN_MS
            var nextSearch = 0L
            val audio = PcAudio(scope, client)
            currentCoroutineContext().job.invokeOnCompletion { audio.stop() } // unpaired, or paired with another PC
            while (true) {
                var unreachable = false
                val reply = try {
                    val fields = remoteFields(settingsRepo.settings.first(), pairedDevices(this@syncCompanionSettings), RemoteSupport.available(this@syncCompanionSettings), alarmSoundFiles(this@syncCompanionSettings), pcScreen.value)
                    val entities = entityLookup?.takeIf { it.isCompleted }?.await()
                    client.syncSettings(SettingsReport(fields, applied, error, showStatus(), entities))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    unreachable = isUnreachable(e)
                    null
                }
                // Only a PC that can't be reached at all is searched for; one that answers with an error is there.
                if (!unreachable) {
                    failures = 0
                    searchGap = PC_SEARCH_MIN_MS
                } else if (++failures >= 3 && SystemClock.elapsedRealtime() >= nextSearch) {
                    // Gone quiet: DHCP may have moved the PC. Look for its certificate elsewhere, backing off
                    // while it stays away (switched off overnight, say). Saving the new address restarts this loop.
                    PcDiscovery.relocate(code, localIpv4(this@syncCompanionSettings))?.let {
                        settingsRepo.setPcPairing(it)
                        return@collectLatest
                    }
                    nextSearch = SystemClock.elapsedRealtime() + searchGap
                    searchGap = (searchGap * 2).coerceAtMost(PC_SEARCH_MAX_MS)
                }
                reply?.macs?.let { if (it != settingsRepo.pcMacs.first()) settingsRepo.setPcMacs(it) }
                reply?.wallpaper?.let { hash ->
                    try {
                        wallpaper.update(hash) { client.wallpaper() }
                    } catch (_: IOException) {
                        // Asked for again on the next round.
                    }
                }
                // The companion keeps asking until the status it gets back matches.
                reply?.mute?.let { if (it != muteButton.value) setMute(it) }
                reply?.let { pcScreen.value = it.screen; pcScreenKeep.value = it.screenKeep }
                reply?.audio?.let { if (it) audio.start() else audio.stop() }
                // "STOP" ends a held test early; stopTest never touches a real alarm.
                reply?.testAlarm?.let { name ->
                    if (name == "STOP") AlarmController.stopTest()
                    else AlarmType.entries.firstOrNull { it.name == name }?.let { AlarmController.test(it, reply.testVolume, sound = reply.testSound) }
                }
                if (reply != null && reply.haEntities != entityRequest) {
                    entityRequest = reply.haEntities
                    entityLookup?.cancel()
                    entityLookup = reply.haEntities?.let { request ->
                        CoroutineScope(currentCoroutineContext()).async { fetchHomeEntities(request) }
                    }
                }
                reply?.haSignIn?.let { signInToHa(it) }
                if (reply != null && reply.id != 0L && reply.id != applied) {
                    val result = settingsRepo.applyEdits(reply.edits)
                    applied = reply.id
                    error = result.exceptionOrNull()?.message ?: ""
                    continue // report the outcome straight away
                }
                delay(SETTINGS_SYNC_MS)
            }
        }
    }
}

private suspend fun HomeDeckApp.fetchHomeEntities(request: Long): HaEntities {
    val (base, token) = haConfig()
        ?: return HaEntities(request, error = "Sign in to Home Assistant on this Echo Show first.")
    return ha.entities(base, token).fold(
        onSuccess = { HaEntities(request, devices = it) },
        onFailure = {
            HaEntities(request, error = (it as? HomeAssistantException)?.message ?: "Could not read Home Assistant devices.")
        },
    )
}

/** What the Show is doing, for the companion's status card and tray icon, and the phone. */
internal suspend fun HomeDeckApp.showStatus(): ShowStatus {
    val s = settingsRepo.settings.first()
    val now = System.currentTimeMillis()
    val g = glucose.state.value
    val r = g.latest?.takeUnless { !s.glucoseEnabled || g.isStale(now, s.staleMinutes.toLong()) }
    val until = mutedUntil.value
    val paused = settingsRepo.alarmsPausedUntil.first()
    val alarms = when {
        !s.glucoseEnabled -> "Glucose off"
        !s.alarmEnabled -> "Alarms off"
        until > now -> "Alarms paused · urgent low still sounds"
        paused > now -> "Paused until ${mutedUntilText(paused)} · urgent low still sounds"
        phone.away.value -> "Phone away · urgent low still sounds"
        else -> s.alarmsQuietUntil(LocalDateTime.now())?.let { "Quiet until $it · urgent low still sounds" } ?: alarmsOnText(s)
    }
    return ShowStatus(
        glucose = r?.let { formatGlucose(it.mgdl, s.units) } ?: "",
        unit = unitLabel(s.units),
        trend = r?.let { trendArrow(it.trend) } ?: "",
        level = if (r == null) "stale" else statusLevel(r.mgdl, s),
        muted = until > now,
        mute = if (until <= now) "" else mutedUntilText(until)?.let { "Muted until $it" } ?: "Muted",
        alarms = alarms,
        brightness = if (screenBrightness < 0) -1 else (screenBrightness * 100).roundToInt(),
        lux = roomLux.value,
        ha = haSignInStatus.first(),
    )
}

/** "Alarms on", naming any that are switched off on their own. */
internal fun alarmsOnText(s: Settings): String = when {
    s.alarmHigh && s.alarmNoData -> "Alarms on"
    s.alarmNoData -> "Alarms on, except high"
    s.alarmHigh -> "Alarms on, except no data"
    else -> "Alarms on, except high and no data"
}

/** Judged like the alarms: whole mg/dL, and a reading exactly on a threshold has crossed it. */
internal fun statusLevel(mgdl: Double, s: Settings): String = when (val v = mgdl.roundToInt()) {
    in Int.MIN_VALUE..s.urgentLowMgDl -> "urgent"
    in Int.MIN_VALUE..s.lowMgDl -> "low"
    in s.highMgDl..Int.MAX_VALUE -> "high"
    else -> "ok"
}
