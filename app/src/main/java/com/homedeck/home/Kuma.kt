package com.homedeck.home

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** What a public Uptime Kuma status page says, in one line. */
data class KumaStatus(val text: String, val level: Level) {
    enum class Level { Up, Waiting, Down }
}

/** The status page's two public addresses, its monitors and their heartbeats. Null unless [url] is .../status/name. */
internal fun kumaApi(url: String): Pair<HttpUrl, HttpUrl>? {
    val page = url.toHttpUrlOrNull() ?: return null
    val path = page.pathSegments.filter(String::isNotEmpty)
    if (path.size < 2 || path[path.size - 2] != "status") return null
    fun api(vararg end: String) = page.newBuilder().encodedPath("/").query(null).fragment(null)
        .apply { (path.dropLast(2) + listOf("api", "status-page") + end).forEach { addPathSegment(it) } }.build()
    return api(path.last()) to api("heartbeat", path.last())
}

internal fun kumaStatus(page: String, heartbeats: String): KumaStatus {
    val names = Json.parseToJsonElement(page).jsonObject.getValue("publicGroupList").jsonArray
        .flatMap { it.jsonObject.getValue("monitorList").jsonArray }
        .associate { it.jsonObject.getValue("id").jsonPrimitive.content to it.jsonObject.getValue("name").jsonPrimitive.content }
    val beats = Json.parseToJsonElement(heartbeats).jsonObject.getValue("heartbeatList").jsonObject
    // 0 down, 1 up, 2 pending, 3 maintenance. The newest is last.
    val status = names.mapValues { (id, _) -> beats[id]?.jsonArray?.lastOrNull()?.jsonObject?.get("status")?.jsonPrimitive?.int }
    fun named(match: (Int?) -> Boolean) = status.filterValues(match).keys.map(names::getValue)
    val down = named { it == 0 }
    val waiting = named { it == null || it == 2 }
    val maintenance = named { it == 3 }.size
    return when {
        names.isEmpty() -> KumaStatus("No services on the status page", KumaStatus.Level.Waiting)
        down.isNotEmpty() -> KumaStatus("${down.size} of ${names.size} down: ${down.joinToString()}", KumaStatus.Level.Down)
        waiting.isNotEmpty() -> KumaStatus("${waiting.size} of ${names.size} not confirmed: ${waiting.joinToString()}", KumaStatus.Level.Waiting)
        maintenance > 0 -> KumaStatus("${names.size - maintenance} up, $maintenance in maintenance", KumaStatus.Level.Up)
        else -> KumaStatus("All ${names.size} up", KumaStatus.Level.Up)
    }
}

private val http by lazy { OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build() }

/** Never throws: a page that can't be read is a status too. */
internal suspend fun fetchKuma(url: String): KumaStatus = withContext(Dispatchers.IO) {
    fun get(from: HttpUrl) = http.newCall(Request.Builder().url(from).build()).execute().use {
        if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
        it.body.string()
    }
    try {
        val (page, heartbeats) = kumaApi(url) ?: throw IOException("Not a status page")
        kumaStatus(get(page), get(heartbeats))
    } catch (_: IOException) {
        KumaStatus("Cannot reach Uptime Kuma", KumaStatus.Level.Waiting)
    } catch (_: RuntimeException) { // JSON that isn't a status page's
        KumaStatus("The Uptime Kuma address isn't a status page", KumaStatus.Level.Waiting)
    }
}
