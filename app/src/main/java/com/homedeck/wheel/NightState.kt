package com.homedeck.wheel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.homedeck.agenda.CalendarEvent
import com.homedeck.media.Night
import com.homedeck.media.NightView
import com.homedeck.media.PcClient
import com.homedeck.media.isUnreachable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

private const val MINUTE = 60_000L
private const val SOON = 30 * MINUTE
private const val OVER = 3 * 60 * MINUTE
/** When the reminder on the day comes. */
private const val MORNING = 9
internal const val NIGHT_TITLE = "Game night"
/** The wheel's button while there is none. */
internal const val PLAN_NIGHT = "Plan a game night"

private val DAY_NAME = DateTimeFormatter.ofPattern("EEE", Locale.UK)
private val DAY_AND_MONTH = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)

internal fun at(ms: Long, zone: ZoneId): ZonedDateTime = Instant.ofEpochMilli(ms).atZone(zone)

/** How far it has come. Each step is worth telling about once: an answer to all, the morning of the day, and half an hour before. */
internal fun Night.stage(now: Long, zone: ZoneId): String = when {
    state != "on" -> state
    now >= at - SOON -> "soon"
    at(now, zone).let { it.toLocalDate() == at(at, zone).toLocalDate() && it.hour >= MORNING } -> "today"
    else -> "on"
}

/** What the bell rings for, or null. [seen] is the last one looked at. */
internal fun NightView.news(now: Long, zone: ZoneId, seen: String?): String? {
    val n = night?.takeIf { now < it.at + OVER } ?: return null
    val stage = n.stage(now, zone)
    // A question is news to those who still have to answer it.
    if (stage == "asked" && (n.by == me || people.any { it.id == me && it.answer != null })) return null
    return "${n.id} $stage".takeIf { it != seen }
}

/** "Fri 20:00", or with the date once that could be more than one Friday. */
internal fun nightWhen(ms: Long, now: Long, zone: ZoneId, time: (LocalTime) -> String): String {
    val then = at(ms, zone)
    val days = ChronoUnit.DAYS.between(at(now, zone).toLocalDate(), then.toLocalDate())
    val day = when { days == 0L -> "today"; days == 1L -> "tomorrow"; days in 2..6 -> then.format(DAY_NAME); else -> then.format(DAY_AND_MONTH) }
    return "$day ${time(then.toLocalTime())}"
}

/** A game night that is on, for the line under the date. */
internal fun nightLine(view: NightView?, now: Long, zone: ZoneId, time: (LocalTime) -> String): String? {
    val n = view?.night?.takeIf { it.state == "on" && now < it.at + OVER } ?: return null
    return when {
        now >= n.at -> "$NIGHT_TITLE now"
        now >= n.at - SOON -> "$NIGHT_TITLE in ${(n.at - now + MINUTE - 1) / MINUTE} min"
        else -> "$NIGHT_TITLE ${nightWhen(n.at, now, zone, time)}"
    }
}

/** The next thing in the calendar within a day. One with a time goes before one that lasts all day; [night] has a line of its own. */
internal fun agendaLine(events: List<CalendarEvent>, night: Night?, now: Long, zone: ZoneId, time: (LocalTime) -> String): String? {
    val near = events.filter { it.start < now + 24 * 60 * MINUTE && it.end > now && !(it.title.equals(NIGHT_TITLE, true) && it.start == night?.at) }
    val next = near.firstOrNull { !it.allDay && it.start > now } ?: near.firstOrNull { it.allDay } ?: return null
    val tomorrow = at(next.start, zone).toLocalDate() > at(now, zone).toLocalDate()
    return if (next.allDay) next.title + (if (tomorrow) " tomorrow" else "")
    else next.title + (if (tomorrow) " tomorrow " else " ") + time(at(next.start, zone).toLocalTime())
}

/** What is in the way of a game night at [ms]. */
internal fun busyAt(events: List<CalendarEvent>, ms: Long): CalendarEvent? = events.firstOrNull { it.busy && !it.allDay && it.start < ms + OVER && it.end > ms && !it.title.equals(NIGHT_TITLE, true) }

/** Follows the companion's game night, kept so that its reminders come with the PC off too. */
internal class NightState(
    private val client: PcClient?,
    private val saved: File? = null,
    private val ask: suspend (String?) -> NightView = { if (it == null) client!!.night() else client!!.night(it) },
    private val propose: suspend (Long) -> NightView = { client!!.proposeNight(it) },
) {
    @Serializable
    private data class Kept(val view: NightView? = null, val seen: String? = null)

    private var kept = saved?.let { runCatching { LENIENT.decodeFromString<Kept>(it.readText()) }.getOrNull() } ?: Kept()
    var view by mutableStateOf(kept.view)
        private set
    var seen by mutableStateOf(kept.seen)
        private set
    /** Why a tap did nothing, or what it did. */
    var message by mutableStateOf("")
        private set

    suspend fun refresh() {
        try {
            view = ask(null)
            keep()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // What was planned still is. Tapping something says what is wrong.
        }
    }

    suspend fun look(news: String) {
        seen = news
        keep()
    }

    /** yes, no or cancel. */
    suspend fun act(action: String) = doing { view = ask(action); "" }

    suspend fun propose(at: Long): Boolean {
        doing { view = propose.invoke(at); "" }
        return message.isEmpty()
    }

    suspend fun addTo(calendar: String) = doing { client?.nightCalendar(calendar); "Opened on your PC. Press Save there." }

    fun clearMessage() { message = "" }

    private suspend fun doing(what: suspend () -> String) {
        message = try {
            what().also { keep() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isUnreachable(e)) "Your PC can't be reached. Check that it's on and HomeDeck Companion is running."
            else "That didn't work. Check that your PC has the latest HomeDeck Companion."
        }
    }

    private suspend fun keep() {
        val new = Kept(view, seen)
        if (saved == null || new == kept) return
        kept = new
        withContext(Dispatchers.IO) { runCatching { saved.writeText(Json.encodeToString(new)) } }
    }
}
