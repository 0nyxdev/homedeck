package com.homedeck.settings

import java.time.DayOfWeek
import java.time.LocalDateTime

/** When quiet hours and alarm hours are, worked out from [Settings]. */

/** Quiet or alarm hours starting on one day, e.g. 22 to 7. The same hour twice means all day. */
data class HourWindow(val from: Int, val to: Int) {
    val allDay get() = from == to
    val wraps get() = from > to
}

/**
 * Whether [hour] on [day] is inside the hours, where [windowFor] gives the window starting on a day.
 * A window that wraps midnight belongs to the day it starts on, so 03:00 Saturday is in Friday's 22 to 7.
 */
private fun inHours(day: DayOfWeek, hour: Int, windowFor: (DayOfWeek) -> HourWindow): Boolean {
    val today = windowFor(day)
    val yesterday = windowFor(day.minus(1))
    return today.allDay ||
        (if (today.wraps) hour >= today.from else hour in today.from until today.to) ||
        (yesterday.wraps && hour < yesterday.to)
}

/** Overnight weekend hours run Friday and Saturday nights; daytime ones Saturday and Sunday. */
private fun isWeekend(day: DayOfWeek, w: HourWindow) =
    day in (if (w.wraps) setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY)
    else setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY))

fun Settings.alarmWindow(day: DayOfWeek): HourWindow {
    val week = HourWindow(alarmFromHour, alarmToHour)
    if (!alarmWeekendSeparate) return week
    val weekend = HourWindow(alarmWeekendFromHour, alarmWeekendToHour)
    return if (isWeekend(day, weekend)) weekend else week
}

const val ALL_DAYS = 0b111_1111

/** When low, high and no-data alarms may sound; one choice over [Settings.alarmQuietHours] and [Settings.alarmHoursLimited]. */
enum class AlarmHoursMode(val label: String) { ALL_DAY("All day"), OUTSIDE_QUIET("Outside quiet hours"), SET_HOURS("At set hours") }

val Settings.alarmHoursMode get() = when {
    alarmQuietHours -> AlarmHoursMode.OUTSIDE_QUIET
    alarmHoursLimited -> AlarmHoursMode.SET_HOURS
    else -> AlarmHoursMode.ALL_DAY
}

fun Settings.withAlarmHoursMode(m: AlarmHoursMode) =
    copy(alarmQuietHours = m == AlarmHoursMode.OUTSIDE_QUIET, alarmHoursLimited = m == AlarmHoursMode.SET_HOURS)

fun quietDayOn(days: Int, day: DayOfWeek) = days and (1 shl (day.value - 1)) != 0

/** The quiet hours starting on [day], or null when that day has none. Equal start and end means none. */
fun Settings.quietWindow(day: DayOfWeek): HourWindow? {
    if (!quietDayOn(quietDays, day)) return null
    val week = HourWindow(nightDimStartHour, nightDimEndHour)
    val weekend = HourWindow(quietWeekendStartHour, quietWeekendEndHour)
    val w = if (quietWeekendSeparate && isWeekend(day, weekend)) weekend else week
    return w.takeUnless { it.allDay }
}

/** Whether [at] is in quiet hours. A window past midnight belongs to the day it starts on. */
fun Settings.inQuietHours(at: LocalDateTime): Boolean {
    val today = quietWindow(at.dayOfWeek)
    val yesterday = quietWindow(at.dayOfWeek.minus(1))
    return (today != null && (if (today.wraps) at.hour >= today.from else at.hour in today.from until today.to)) ||
        (yesterday != null && yesterday.wraps && at.hour < yesterday.to)
}

/** Whether [at] is in hours the screen is fully off, before the room's light has its say. Equal start and end means none. */
fun Settings.screenOffHours(at: LocalDateTime): Boolean =
    (blankDuringQuietHours && inQuietHours(at)) ||
        (offHours && offStartHour != offEndHour && inHours(at.dayOfWeek, at.hour) { HourWindow(offStartHour, offEndHour) })

/** The hour the quiet hours in force at [at] end. Only meaningful inside quiet hours. */
private fun Settings.quietEndHour(at: LocalDateTime): Int {
    val yesterday = quietWindow(at.dayOfWeek.minus(1))
    if (yesterday != null && yesterday.wraps && at.hour < yesterday.to) return yesterday.to
    return quietWindow(at.dayOfWeek)?.to ?: 0
}

fun Settings.inAlarmHours(at: LocalDateTime): Boolean = when {
    alarmQuietHours -> !inQuietHours(at)
    else -> !alarmHoursLimited || inHours(at.dayOfWeek, at.hour, ::alarmWindow)
}

/** The alarm hours in force at [at], e.g. "22:00–07:00"; null when alarm hours aren't limited. */
fun Settings.alarmHoursText(at: LocalDateTime): String? {
    if (alarmQuietHours) return "outside quiet hours"
    if (!alarmHoursLimited) return null
    val yesterday = alarmWindow(at.dayOfWeek.minus(1))
    val w = if (yesterday.wraps && at.hour < yesterday.to) yesterday else alarmWindow(at.dayOfWeek)
    return if (w.allDay) "all day" else "%02d:00–%02d:00".format(w.from, w.to)
}

/** When alarms can next sound, e.g. "22:00", while outside the alarm hours; null inside them. */
fun Settings.alarmsQuietUntil(at: LocalDateTime): String? {
    if (inAlarmHours(at)) return null
    if (alarmQuietHours) return "%02d:00".format(quietEndHour(at))
    val today = alarmWindow(at.dayOfWeek)
    val from = if (!today.allDay && at.hour < today.from) today.from else alarmWindow(at.dayOfWeek.plus(1)).let { if (it.allDay) 0 else it.from }
    return "%02d:00".format(from)
}
