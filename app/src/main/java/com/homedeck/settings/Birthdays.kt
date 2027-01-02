package com.homedeck.settings

import java.time.MonthDay

private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
private val BIRTHDAY = Regex("""(.+?)\s+(\d{1,2})(?:\s*/\s*(\d{1,2})|\s+([A-Za-z]{3,9}))""")

/** "Alex 14 Mar, Sam 2/11", or null when a part of it isn't a name and a day. */
internal fun parseBirthdays(text: String): List<Pair<String, MonthDay>>? = text.split(',', ';', '\n').map(String::trim).filter(String::isNotEmpty).map { part ->
    val (name, day, number, word) = BIRTHDAY.matchEntire(part)?.destructured ?: return null
    val month = number.toIntOrNull() ?: (MONTHS.indexOf(word.take(3).lowercase()) + 1)
    name to (runCatching { MonthDay.of(month, day.toInt()) }.getOrNull() ?: return null)
}
