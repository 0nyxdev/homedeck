package com.homedeck

import com.homedeck.admin.RemoteSupport
import com.homedeck.alarm.alarmSoundFiles
import com.homedeck.alarm.pairedDevices
import com.homedeck.link.PhoneAsk
import com.homedeck.link.PhoneReply
import com.homedeck.link.RemoteOption
import com.homedeck.remote.PhoneBook
import com.homedeck.remote.PhoneDoor
import com.homedeck.settings.label
import com.homedeck.settings.pagesShown
import com.homedeck.settings.remoteFields
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch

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
    val error = if (ask.edits.isEmpty()) null else settingsRepo.applyEdits(ask.edits).exceptionOrNull()?.let { it.message ?: "The change wasn't saved." }
    val settings = settingsRepo.settings.first()
    val pages = pagesShown(settings, pcScreen.value)
    val target = pages.firstOrNull { it.name == ask.page }
    if (target != null) {
        screenOn.tryEmit(Unit)
        pageMoves.tryEmit(target)
    }
    return PhoneReply(
        error = error,
        fields = remoteFields(settings, pairedDevices(this), RemoteSupport.available(this), alarmSoundFiles(this), pcScreen.value),
        status = showStatus(),
        pages = pages.map { RemoteOption(it.name, it.label) },
        page = (target ?: pageShown.value)?.name.orEmpty(),
    )
}
