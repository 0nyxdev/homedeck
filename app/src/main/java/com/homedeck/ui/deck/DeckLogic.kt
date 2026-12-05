package com.homedeck.ui.deck

import com.homedeck.deck.DeckAction
import com.homedeck.deck.DeckButton
import com.homedeck.deck.isOffline
import com.homedeck.deck.HttpMethod
import com.homedeck.deck.splitService
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Pure deck UI rules. No Compose here so it can be unit tested. */

/** Pages needed for [buttonCount] buttons plus the trailing add tile. Always at least one. */
fun pageCount(buttonCount: Int, pageSize: Int): Int = (buttonCount + 1 + pageSize - 1) / pageSize

/** Returns a copy with the item at [index] moved by [delta] places. Out-of-range moves return the list unchanged. */
fun <T> List<T>.moved(index: Int, delta: Int): List<T> {
    val to = index + delta
    if (index !in indices || to !in indices) return this
    return toMutableList().apply { add(to, removeAt(index)) }
}

enum class TileState { On, Off, Unknown, Unavailable }

fun tileState(on: Boolean?, unavailable: Boolean): TileState = when {
    unavailable -> TileState.Unavailable
    on == true -> TileState.On
    on == false -> TileState.Off
    else -> TileState.Unknown
}

/** Built-in icon names. The editor shows these; [iconNames] keeps the order. */
val iconNames: List<String> = listOf("home", "star", "lock", "settings", "play", "refresh", "build", "notification", "search", "favorite", "info", "warning", "add", "check")

enum class ActionKind(val label: String) {
    HA_SERVICE("Home Assistant service"),
    HA_TOGGLE("Home Assistant toggle"),
    HTTP("HTTP request"),
    WEBHOOK("Webhook"),
    WAKE_ON_LAN("Wake-on-LAN"),
    LAUNCH_APP("Launch app"),
    OPEN_URL("Open URL"),
    BRIGHTNESS("Brightness"),
    MEDIA_VOLUME("Media volume"),
    NIGHT_MODE("Night mode"),
    OPEN_PANEL("Open panel"),
    OPEN_PAGE("Open page"),
}

fun kindOf(action: DeckAction): ActionKind = when (action) {
    is DeckAction.HaService -> ActionKind.HA_SERVICE
    is DeckAction.HaToggle -> ActionKind.HA_TOGGLE
    is DeckAction.Http -> ActionKind.HTTP
    is DeckAction.Webhook -> ActionKind.WEBHOOK
    is DeckAction.WakeOnLan -> ActionKind.WAKE_ON_LAN
    is DeckAction.LaunchApp -> ActionKind.LAUNCH_APP
    is DeckAction.OpenUrl -> ActionKind.OPEN_URL
    is DeckAction.Brightness -> ActionKind.BRIGHTNESS
    is DeckAction.MediaVolume -> ActionKind.MEDIA_VOLUME
    is DeckAction.NightMode -> ActionKind.NIGHT_MODE
    is DeckAction.OpenPanel -> ActionKind.OPEN_PANEL
    is DeckAction.OpenPage -> ActionKind.OPEN_PAGE
}

/**
 * Editor form state for every action type. Strings so partially typed values survive.
 * Fields not used by [kind] are ignored. [toAction] returns null while the form is invalid.
 */
data class ActionDraft(
    val kind: ActionKind = ActionKind.HA_SERVICE,
    val entityId: String = "",
    val service: String = "light.toggle",
    val data: String = "",
    val url: String = "",
    val method: HttpMethod = HttpMethod.GET,
    val headers: String = "",
    val body: String = "",
    val timeout: String = "5",
    val expectStatus: String = "",
    val mac: String = "",
    val name: String = "",
    val broadcast: String = "255.255.255.255",
    val port: String = "9",
    val packageName: String = "",
    val percent: String = "50",
    val enabled: Boolean = false,
    val panel: String = "",
    val page: String = "0",
) {
    fun toAction(): DeckAction? {
        return when (kind) {
        ActionKind.HA_SERVICE -> {
            val parsedData = if (data.isBlank()) null else parseObject(data) ?: return null
            if (entityId.isBlank() || runCatching { splitService(service.trim()) }.isFailure) return null
            DeckAction.HaService(entityId.trim(), service.trim(), parsedData)
        }
        ActionKind.HA_TOGGLE -> entityId.trim().takeIf { it.isNotBlank() }?.let { DeckAction.HaToggle(it) }
        ActionKind.HTTP -> {
            val headerMap = parseHeaders(headers) ?: return null
            val t = timeout.toIntOrNull()?.takeIf { it in 1..60 } ?: return null
            val expect = if (expectStatus.isBlank()) null else expectStatus.toIntOrNull()?.takeIf { it in 100..599 } ?: return null
            if (!isHttpUrl(url)) return null
            DeckAction.Http(url.trim(), method, headerMap, body.ifBlank { null }, t, expect)
        }
        ActionKind.WEBHOOK -> if (isHttpUrl(url)) DeckAction.Webhook(url.trim(), body.ifBlank { null }) else null
        ActionKind.WAKE_ON_LAN -> {
            val p = port.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            if (!MAC.matches(mac.trim()) || broadcast.isBlank()) return null
            DeckAction.WakeOnLan(mac.trim(), name.trim(), broadcast.trim(), p)
        }
        ActionKind.LAUNCH_APP -> packageName.trim().takeIf { PACKAGE.matches(it) }?.let { DeckAction.LaunchApp(it) }
        ActionKind.OPEN_URL -> if (isHttpUrl(url)) DeckAction.OpenUrl(url.trim()) else null
        ActionKind.BRIGHTNESS -> percent.toIntOrNull()?.takeIf { it in 0..100 }?.let { DeckAction.Brightness(it) }
        ActionKind.MEDIA_VOLUME -> percent.toIntOrNull()?.takeIf { it in 0..100 }?.let { DeckAction.MediaVolume(it) }
        ActionKind.NIGHT_MODE -> DeckAction.NightMode(enabled)
        ActionKind.OPEN_PANEL -> panel.trim().takeIf { it.isNotBlank() }?.let { DeckAction.OpenPanel(it) }
        ActionKind.OPEN_PAGE -> page.toIntOrNull()?.takeIf { it >= 0 }?.let { DeckAction.OpenPage(it) }
    }
    }

    companion object {
        fun from(action: DeckAction): ActionDraft {
            val base = ActionDraft(kind = kindOf(action))
            return when (action) {
                is DeckAction.HaService -> base.copy(
                    entityId = action.entityId, service = action.service,
                    data = action.data?.toString() ?: "",
                )
                is DeckAction.HaToggle -> base.copy(entityId = action.entityId)
                is DeckAction.Http -> base.copy(
                    url = action.url, method = action.method,
                    headers = action.headers.entries.joinToString("\n") { "${it.key}: ${it.value}" },
                    body = action.body ?: "", timeout = action.timeoutSeconds.toString(),
                    expectStatus = action.expectStatus?.toString() ?: "",
                )
                is DeckAction.Webhook -> base.copy(url = action.url, body = action.body ?: "")
                is DeckAction.WakeOnLan -> base.copy(
                    mac = action.mac, name = action.name, broadcast = action.broadcast, port = action.port.toString(),
                )
                is DeckAction.LaunchApp -> base.copy(packageName = action.packageName)
                is DeckAction.OpenUrl -> base.copy(url = action.url)
                is DeckAction.Brightness -> base.copy(percent = action.percent.toString())
                is DeckAction.MediaVolume -> base.copy(percent = action.percent.toString())
                is DeckAction.NightMode -> base.copy(enabled = action.enabled)
                is DeckAction.OpenPanel -> base.copy(panel = action.panel)
                is DeckAction.OpenPage -> base.copy(page = action.page.toString())
            }
        }
    }
}

private val HEX_COLOR = Regex("#[0-9A-Fa-f]{6}")

/** ARGB for a "#RRGGBB" colour; null for "" (theme default) or anything malformed. */
fun colorArgb(text: String): Long? =
    if (HEX_COLOR.matches(text)) 0xFF000000L or text.substring(1).toLong(16) else null

/** Parses "Name: value" lines. Null when a non-blank line is malformed. Blank input gives an empty map. */
fun parseHeaders(text: String): Map<String, String>? {
    val out = linkedMapOf<String, String>()
    for (line in text.lines().map { it.trim() }.filter { it.isNotEmpty() }) {
        val idx = line.indexOf(':')
        if (idx <= 0) return null
        val key = line.substring(0, idx).trim()
        if (key.isEmpty()) return null
        out[key] = line.substring(idx + 1).trim()
    }
    return out
}

private fun parseObject(text: String): JsonObject? =
    runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()

private fun isHttpUrl(text: String): Boolean {
    val u = text.trim().toHttpUrlOrNull() ?: return false
    return u.scheme == "http" || u.scheme == "https"
}

private val MAC = Regex("([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}")
private val PACKAGE = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")

/** What a tile shows after a press. WORKING is the in-flight state; the others flash for a moment. */
enum class PressFeedback { WORKING, OK, FAILED, OFFLINE }

fun pressFeedbackOf(result: Result<Unit>): PressFeedback {
    val error = result.exceptionOrNull() ?: return PressFeedback.OK
    return if (error.isOffline) PressFeedback.OFFLINE else PressFeedback.FAILED
}

/** Copies [base] with [action] set. Also keeps the legacy entityId/service fields in step so state binding works. */
fun buttonWithAction(base: DeckButton, action: DeckAction): DeckButton = base.copy(
    action = action,
    entityId = when (action) {
        is DeckAction.HaService -> action.entityId
        is DeckAction.HaToggle -> action.entityId
        else -> ""
    },
    service = (action as? DeckAction.HaService)?.service ?: "",
    data = null,
)
