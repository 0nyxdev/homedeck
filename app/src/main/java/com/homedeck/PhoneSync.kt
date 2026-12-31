package com.homedeck

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.core.graphics.createBitmap
import com.homedeck.admin.RemoteSupport
import com.homedeck.alarm.AlarmController
import com.homedeck.alarm.AlarmType
import com.homedeck.alarm.alarmSoundFiles
import com.homedeck.alarm.pairedDevices
import com.homedeck.glucose.formatGlucose
import com.homedeck.glucose.unitLabel
import com.homedeck.link.PICTURE_BYTES
import com.homedeck.link.PhoneAsk
import com.homedeck.link.PhoneReply
import com.homedeck.link.RemoteOption
import com.homedeck.link.SCREEN_HEIGHT
import com.homedeck.link.SCREEN_WIDTH
import com.homedeck.link.ShowAlarm
import com.homedeck.link.ShowPicture
import com.homedeck.link.sha256
import com.homedeck.remote.PhoneBook
import com.homedeck.remote.PhoneDoor
import com.homedeck.settings.ClockBackdrop
import com.homedeck.settings.Page
import com.homedeck.settings.label
import com.homedeck.settings.pagesShown
import com.homedeck.settings.remoteFields
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlin.coroutines.resume

internal fun HomeDeckApp.phoneDoor() = PhoneDoor(
    PhoneDoor::keystoreIdentity,
    object : PhoneBook {
        override suspend fun knows(tokenHash: String) = settingsRepo.phones.first().any { it.tokenHash == tokenHash }
        override suspend fun add(tokenHash: String, name: String) = settingsRepo.addPhone(tokenHash, name)
    },
    ::answerPhone,
)

/** Listens for the phone app, but only while a phone is paired or being paired. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun HomeDeckApp.listenForPhones(scope: CoroutineScope) = scope.launch {
    combine(settingsRepo.phones, phoneDoor.code) { phones, code -> phones.isNotEmpty() || code != null }
        // Pairing ends just before the first phone is on the list; its connection has to outlast that.
        .transformLatest { on ->
            if (!on) delay(5_000)
            emit(on)
        }
        .distinctUntilChanged()
        .collectLatest { if (it) phoneDoor.open() }
}

/** Does what a paired phone asks, and tells it how things are after that. */
private suspend fun HomeDeckApp.answerPhone(ask: PhoneAsk): PhoneReply {
    val error = obey(ask)
    val settings = settingsRepo.settings.first()
    val pages = pagesShown(settings, pcScreen.value)
    val target = pages.firstOrNull { it.name == ask.page }
    if (target != null) {
        if (ask.offset == null) screenOn.tryEmit(Unit)
        pageMoves.tryEmit(PageMove(target, ask.offset?.takeIf { it.isFinite() }?.coerceIn(-.5f, .5f)))
    }
    val page = (target ?: pageShown.value)?.name.orEmpty()
    val alarm = showAlarm(AlarmController.status.value, System.currentTimeMillis())
    val picture = ask.look?.let { screenPicture(it) }
    if (ask.brief) return PhoneReply(error = error, brief = true, page = page, alarm = alarm, picture = picture)
    val paused = settingsRepo.alarmsPausedUntil.first()
    return PhoneReply(
        error = error,
        fields = remoteFields(settings, pairedDevices(this), RemoteSupport.available(this), alarmSoundFiles(this), pcScreen.value),
        status = showStatus(),
        pages = pages.map { RemoteOption(it.name, it.label) },
        page = page,
        alarm = alarm,
        picture = picture,
        pausedUntil = if (paused > System.currentTimeMillis()) mutedUntilText(paused).orEmpty() else "",
        brightnessKey = if (night.value) "nightBrightness" else "dayBrightnessPercent",
    )
}

/** A swipe on the phone: to [page], or with an [offset] from it while the finger is down. */
internal data class PageMove(val page: Page, val offset: Float?)

/** What is on the screen, unless it is what the phone [has]. Not the PC's screen: that is more than this Show's own. */
private suspend fun HomeDeckApp.screenPicture(has: String): ShowPicture? {
    val page = pageStill.value?.takeIf { it != Page.SCREEN } ?: return null
    val window = window ?: return null
    val bitmap = createBitmap(SCREEN_WIDTH, SCREEN_HEIGHT)
    val copied = suspendCancellableCoroutine { done ->
        try {
            PixelCopy.request(window, bitmap, { done.resume(it == PixelCopy.SUCCESS) }, Handler(Looper.getMainLooper()))
        } catch (_: IllegalArgumentException) {
            done.resume(false) // nothing drawn yet, or not any more
        }
    }
    if (!copied || pageStill.value != page) return null
    return withContext(Dispatchers.Default) {
        val jpeg = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
        val hash = sha256(jpeg)
        if (hash == has) null else ShowPicture(page.name, hash, Base64.getEncoder().encodeToString(jpeg))
    }
}

/** Null when all of it was done, or else why not. */
private suspend fun HomeDeckApp.obey(ask: PhoneAsk): String? {
    // First, so nothing else in the message can hold it up.
    (ask.dismiss ?: ask.snooze)?.let { name ->
        val type = AlarmType.entries.firstOrNull { it.name == name }
        if (type == null || !AlarmController.silence(type, snooze = ask.dismiss == null)) return "That alarm isn't sounding any more."
    }
    if (ask.edits.isNotEmpty()) settingsRepo.applyEdits(ask.edits).onFailure { return it.message ?: "The change wasn't saved." }
    ask.pauseMinutes?.let { settingsRepo.pauseAlarmsUntil(if (it <= 0) 0L else System.currentTimeMillis() + it.coerceAtMost(MAX_PAUSE_MINUTES) * 60_000L) }
    ask.screen?.let { (if (it) screenOn else screenOff).tryEmit(Unit) }
    ask.mute?.let { if (it != muteButton.value) setMute(it) }
    ask.testAlarm?.let { name ->
        if (AlarmController.status.value.run { sounding != null && !test }) return "An alarm is sounding now."
        AlarmType.entries.firstOrNull { it.name == name }?.let { AlarmController.test(it) }
    }
    ask.picture?.let { text ->
        val picture = runCatching { Base64.getDecoder().decode(text) }.getOrNull()?.takeIf(::isScreenPicture) ?: return "The Echo Show can't use that picture."
        wallpaper.set(picture)
        settingsRepo.applyEdits(mapOf("clockBackdrop" to ClockBackdrop.PICTURE.name)).onFailure { return it.message }
    }
    return null
}

/** The longest the quick controls offer. */
private const val MAX_PAUSE_MINUTES = 120

/** A JPEG of the size of the screen: checked before it is kept, as every page would draw it. */
private fun isScreenPicture(bytes: ByteArray): Boolean {
    val found = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, found)
    return bytes.size <= PICTURE_BYTES && found.outMimeType == "image/jpeg" && found.outWidth == SCREEN_WIDTH && found.outHeight == SCREEN_HEIGHT
}

/** The alarm screen in words. */
internal fun showAlarm(status: AlarmController.Status, now: Long): ShowAlarm? {
    val type = status.sounding ?: return null
    val reading = status.reading
    val minutes = reading?.let { ((now - it.timestampMillis) / 60_000).coerceAtLeast(0) }
    val snooze = status.display.snoozeMinutes
    return ShowAlarm(
        type = type.name,
        title = AlarmController.titleFor(type, status.display.monitoringIssue.takeUnless { status.test }),
        detail = when {
            status.test -> "This is a test."
            reading == null -> "No glucose reading has arrived yet."
            type == AlarmType.STALE -> "$minutes min since the last glucose reading"
            else -> listOfNotNull(formatGlucose(reading.mgdl.toDouble(), status.display.units), unitLabel(status.display.units), status.display.trend, "$minutes min ago").joinToString(" ")
        },
        snoozeMinutes = AlarmController.snoozeMinutes(type, snooze),
        dismissed = AlarmController.dismissDetail(type, snooze),
        test = status.test,
    )
}
