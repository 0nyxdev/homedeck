package com.homedeck.agenda

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

private const val DAY = 24 * 3_600_000L
private const val LIMIT = 10_000_000L
/** As far as the days a game night can be proposed for. */
internal const val AGENDA_DAYS = 15

private val http by lazy { OkHttpClient.Builder().callTimeout(60, TimeUnit.SECONDS).followSslRedirects(false).build() }

/** The links in the setting: one or more, apart by spaces, commas or lines. */
internal fun calendarLinks(setting: String): List<String> =
    setting.split(Regex("[\\s,]+")).filter { it.isNotEmpty() }.map { it.replaceFirst(Regex("^webcals?://", RegexOption.IGNORE_CASE), "https://") }

/** Whether each is a link that can hold a calendar. Only https: the link itself is the key to it. */
internal fun calendarLinksSound(setting: String) = calendarLinks(setting).all { it.startsWith("https://", true) && it.length > 12 }

/** The next two weeks. Throws when it can't be fetched, or isn't a calendar. */
internal suspend fun fetchCalendar(link: String, now: Long = System.currentTimeMillis()): List<CalendarEvent> = withContext(Dispatchers.IO) {
    http.newCall(Request.Builder().url(link).build()).execute().use {
        if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
        val source = it.body.source()
        if (source.request(LIMIT + 1)) throw IOException("Too big")
        readCalendar(source.readUtf8(), now - DAY, now + AGENDA_DAYS * DAY)
    }
}
