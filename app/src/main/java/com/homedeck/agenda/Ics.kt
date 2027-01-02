package com.homedeck.agenda

import android.icu.util.TimeZone as IcuZone
import org.dmfs.rfc5545.DateTime
import org.dmfs.rfc5545.recur.RecurrenceRule
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.TimeZone

/** One thing in the calendar. An all-day one runs from midnight to midnight here. */
internal data class CalendarEvent(val title: String, val start: Long, val end: Long, val allDay: Boolean = false, val busy: Boolean = true)

private class Line(val name: String, val params: Map<String, String>, val value: String)
private class Entry(val uid: String, val replaces: Long?, val start: Long, val length: Long, val zone: ZoneId, val event: CalendarEvent, val rule: String?, val skipped: Set<Long>)

/** What happens between [from] and [until] in an iCalendar file, repeats included, first things first. An event that can't be read is left out. */
internal fun readCalendar(text: String, from: Long, until: Long, home: ZoneId = ZoneId.systemDefault()): List<CalendarEvent> {
    require("BEGIN:VCALENDAR" in text.take(200)) { "Not a calendar" }
    val entries = mutableListOf<Entry>()
    var lines: MutableList<Line>? = null
    var inside = 0 // an alarm within an event has fields of its own
    // A line that starts with a space carries on the one before.
    for (raw in text.replace("\r\n", "\n").replace("\n ", "").replace("\n\t", "").lineSequence()) when {
        raw == "BEGIN:VEVENT" -> { lines = mutableListOf(); inside = 0 }
        raw == "END:VEVENT" -> { lines?.let { l -> runCatching { entry(l, home) }.getOrNull() }?.let(entries::add); lines = null }
        raw.startsWith("BEGIN:") -> inside++
        raw.startsWith("END:") -> inside--
        inside == 0 -> lines?.let { l -> line(raw)?.let(l::add) }
    }
    // One of a series that was moved or changed stands in for the one it was.
    val replaced = entries.filter { it.replaces != null }.groupBy({ it.uid }, { it.replaces })
    return entries.flatMap { e ->
        val gone = e.skipped + if (e.replaces == null) replaced[e.uid].orEmpty().filterNotNull() else emptyList()
        starts(e, from, until).filter { it !in gone && it < until && it + e.length > from }.map { e.event.copy(start = it, end = it + e.length) }
    }.filter { it.title.isNotEmpty() }.sortedWith(compareBy({ it.start }, { it.title }))
}

private fun line(raw: String): Line? {
    var quoted = false
    val colon = raw.indices.firstOrNull { i -> if (raw[i] == '"') quoted = !quoted; raw[i] == ':' && !quoted } ?: return null
    val head = raw.take(colon).split(';')
    return Line(head[0].uppercase(), head.drop(1).associate { it.substringBefore('=').uppercase() to it.substringAfter('=').trim('"') }, raw.substring(colon + 1))
}

private fun entry(lines: List<Line>, home: ZoneId): Entry? {
    fun one(name: String) = lines.firstOrNull { it.name == name }
    if (one("STATUS")?.value == "CANCELLED") return null
    val from = one("DTSTART") ?: return null
    val allDay = 'T' !in from.value
    val zone = zoneOf(from, home)
    val start = time(from, from.value, home)
    val length = one("DTEND")?.let { time(it, it.value, home) - start }
        ?: one("DURATION")?.let { Duration.parse(it.value).toMillis() }
        ?: if (allDay) Duration.ofDays(1).toMillis() else 0
    val title = one("SUMMARY")?.value.orEmpty().replace(Regex("""\\(.)""")) { if (it.groupValues[1].equals("n", true)) " " else it.groupValues[1] }.trim()
    return Entry(
        one("UID")?.value.orEmpty(), one("RECURRENCE-ID")?.let { time(it, it.value, home) }, start, length.coerceAtLeast(0), zone,
        CalendarEvent(title, start, start + length, allDay, one("TRANSP")?.value != "TRANSPARENT"),
        one("RRULE")?.value, lines.filter { it.name == "EXDATE" }.flatMap { l -> l.value.split(',').map { time(l, it, home) } }.toSet(),
    )
}

private fun zoneOf(line: Line, home: ZoneId): ZoneId {
    val name = line.params["TZID"] ?: return if (line.value.endsWith("Z")) ZoneOffset.UTC else home
    // Outlook writes Windows' names, such as "GMT Standard Time".
    return runCatching { ZoneId.of(name) }.getOrNull() ?: runCatching { ZoneId.of(IcuZone.getIDForWindowsID(name, null)) }.getOrDefault(home)
}

private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")

private fun time(line: Line, value: String, home: ZoneId): Long = when {
    'T' !in value -> LocalDate.parse(value, DateTimeFormatter.BASIC_ISO_DATE).atStartOfDay(home)
    value.endsWith("Z") -> LocalDateTime.parse(value.dropLast(1), STAMP).atZone(ZoneOffset.UTC)
    else -> LocalDateTime.parse(value, STAMP).atZone(zoneOf(line, home))
}.toInstant().toEpochMilli()

/** When it starts, each time it does. Counted in its own time zone, so a weekly one keeps its hour when the clocks change. */
private fun starts(e: Entry, from: Long, until: Long): List<Long> {
    if (e.rule == null) return listOf(e.start)
    return runCatching {
        val at = Instant.ofEpochMilli(e.start).atZone(e.zone)
        val zone = TimeZone.getTimeZone(e.zone)
        val first = if (e.event.allDay) DateTime(at.year, at.monthValue - 1, at.dayOfMonth) else DateTime(zone, e.start)
        val all = RecurrenceRule(e.rule, RecurrenceRule.RfcMode.RFC2445_LAX).iterator(first)
        fun millis(t: DateTime) = if (e.event.allDay) LocalDate.of(t.year, t.month + 1, t.dayOfMonth).atStartOfDay(e.zone).toInstant().toEpochMilli() else t.timestamp
        buildList {
            var tries = 0
            // A daily one for 50 years is 18,000.
            while (all.hasNext() && tries++ < 20_000) {
                val t = millis(all.nextDateTime())
                if (t >= until) break
                if (t + e.length > from) add(t)
            }
        }
    }.getOrDefault(listOf(e.start))
}
