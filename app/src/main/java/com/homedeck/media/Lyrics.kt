package com.homedeck.media

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** One line of a song, sung from [at] ms on. */
internal data class Line(val at: Long, val text: String)

/** Lines from "[01:02.50] words"; one sung more than once has a time for each. */
internal fun parseLyrics(synced: String): List<Line> = synced.lineSequence().flatMap { line ->
    val stamps = STAMP.findAll(line).toList()
    val text = line.substring(stamps.lastOrNull()?.range?.last?.plus(1) ?: 0).trim()
    stamps.map { m ->
        val (minutes, seconds, part) = m.destructured
        Line(minutes.toLong() * 60_000 + seconds.toLong() * 1_000 + part.padEnd(3, '0').toLong(), text)
    }
}.sortedBy { it.at }.toList()

private val STAMP = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")

/** The line being sung at [position], or -1 before the first. */
internal fun List<Line>.at(position: Long): Int = indexOfLast { it.at <= position }

/** Words with times from lrclib.net, a free public library. It is told the artist and title, and nothing else. */
internal class Lyrics(http: OkHttpClient = OkHttpClient(), private val base: HttpUrl = "https://lrclib.net/".toHttpUrl()) {
    private val http = http.newBuilder().callTimeout(10, TimeUnit.SECONDS).build()

    /** Empty when it doesn't know the song. */
    suspend fun find(artist: String, title: String, durationMs: Long?): List<Line> {
        // The exact length first: another version of the song has its words at other times.
        val exact = durationMs?.let { ask(artist, title, it / 1_000) }.orEmpty()
        return exact.ifEmpty { ask(artist, title, null) }
    }

    private suspend fun ask(artist: String, title: String, seconds: Long?): List<Line> = withContext(Dispatchers.IO) {
        val url = base.newBuilder().addPathSegments("api/get")
            .addQueryParameter("artist_name", artist.removeSuffix(" - Topic")).addQueryParameter("track_name", title)
            .apply { if (seconds != null) addQueryParameter("duration", "$seconds") }.build()
        http.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) return@use emptyList()
            val body = response.body.source().apply { request(MAX_BYTES + 1) }.buffer
            if (body.size > MAX_BYTES) emptyList() else parseLyrics(json.decodeFromString<Found>(body.readUtf8()).syncedLyrics.orEmpty())
        }
    }

    @Serializable
    private class Found(val syncedLyrics: String? = null)

    private companion object {
        const val MAX_BYTES = 200_000L
        val json = Json { ignoreUnknownKeys = true }
    }
}
