package com.homedeck.web

import com.homedeck.deck.DeckAction
import com.homedeck.deck.DeckButton
import com.homedeck.glucose.GlucoseEntity
import com.homedeck.glucose.GlucoseState
import com.homedeck.settings.GlucoseUnit
import com.homedeck.settings.ImportedConfig
import com.homedeck.settings.Settings
import com.homedeck.settings.validationError
import com.homedeck.ui.glucose.chartReadings
import com.homedeck.ui.glucose.ratePerMinute

/**
 * Everything the LAN dashboard can reach. Lambdas keep this testable without Android.
 * Deliberately absent: credentials (LibreLinkUp, Home Assistant token) and the web access code
 * itself are never readable or writable over HTTP.
 */
class WebDeps(
    val settings: suspend () -> Settings,
    val glucose: () -> GlucoseState,
    val history: suspend (fromMillis: Long) -> List<GlucoseEntity>,
    val buttons: suspend () -> List<DeckButton>,
    val exportConfig: suspend () -> String,
    val importConfig: suspend (String) -> Result<ImportedConfig>,
    val saveConfig: suspend (ImportedConfig) -> Unit,
    val press: suspend (DeckButton) -> Result<Unit>,
    val page: () -> ByteArray,
    val now: () -> Long = System::currentTimeMillis,
)

class WebApi(private val deps: WebDeps, private val limiter: FailureLimiter = FailureLimiter()) {

    suspend fun handle(r: Request): Response {
        // The page is static and holds no data; everything under /api needs the access code.
        if (r.path == "/" || r.path == "/index.html") {
            return if (r.method == "GET") Response(200, "text/html; charset=utf-8", deps.page(), PAGE_HEADERS)
            else Response.error(405, "Method not allowed")
        }
        if (!r.path.startsWith("/api/")) return Response.error(404, "Not found")

        val now = deps.now()
        if (limiter.locked(now)) return Response.error(429, "Too many wrong codes. Try again in a minute.")
        val given = r.headers["authorization"]?.removePrefix("Bearer ")?.trim()
        if (!tokenMatches(given, deps.settings().webToken)) {
            limiter.fail(now)
            return Response.error(401, "Access code required")
        }
        limiter.succeed()

        return when {
            r.path == "/api/state" && r.method == "GET" -> state()
            r.path == "/api/history" && r.method == "GET" -> history(r.query["hours"]?.toIntOrNull() ?: 3)
            r.path == "/api/config" && r.method == "GET" -> Response.json(200, deps.exportConfig())
            r.path == "/api/config" && r.method == "PUT" -> putConfig(r.body)
            r.path == "/api/deck" && r.method == "GET" -> deck()
            r.path.startsWith("/api/deck/") && r.path.endsWith("/press") && r.method == "POST" ->
                press(r.path.removePrefix("/api/deck/").removeSuffix("/press"))
            else -> Response.error(404, "Not found")
        }
    }

    private suspend fun state(): Response {
        val s = deps.settings()
        val g = deps.glucose()
        val now = deps.now()
        val latest = g.latest
        // The same 15-minute fitted rate as the glucose page, so the two never disagree.
        val rate = latest?.let { l -> ratePerMinute(deps.history(l.timestampMillis - 15 * 60_000L), l.timestampMillis, l.mgdl) }
        val json = buildString {
            append("{")
            append("\"units\":${quote(if (s.units == GlucoseUnit.MMOL) "mmol" else "mgdl")},")
            append("\"low\":${s.lowMgDl},\"high\":${s.highMgDl},\"urgentLow\":${s.urgentLowMgDl},")
            append("\"freshness\":${quote(g.freshness(now, s.staleMinutes.toLong()).name)},")
            append("\"demo\":${g.demo},")
            append("\"deltaPerMinute\":${rate?.takeIf { it.isFinite() } ?: "null"},")
            append("\"error\":${g.error?.let(::quote) ?: "null"},")
            if (latest == null) append("\"latest\":null")
            else append("\"latest\":{\"t\":${latest.timestampMillis},\"mgdl\":${latest.mgdl},\"trend\":${latest.trend?.name?.let(::quote) ?: "null"}}")
            append("}")
        }
        return Response.json(200, json)
    }

    private suspend fun history(hours: Int): Response {
        val h = hours.coerceIn(1, 24)
        val points = chartReadings(deps.history(deps.now() - h * 3_600_000L))
        val json = points.joinToString(",", "[", "]") { "[${it.timestamp},${it.mgdl}]" }
        return Response.json(200, json)
    }

    private suspend fun putConfig(body: String): Response {
        val imported = deps.importConfig(body).getOrElse { return Response.error(400, it.message ?: "Invalid config") }
        imported.settings.validationError()?.let { return Response.error(400, it) }
        deps.saveConfig(imported)
        return Response.json(200, deps.exportConfig())
    }

    private suspend fun deck(): Response {
        val json = deps.buttons().joinToString(",", "[", "]") { b ->
            "{\"id\":${quote(b.id)},\"label\":${quote(b.label)},\"icon\":${quote(b.icon)},\"color\":${quote(b.color)}," +
                "\"remote\":${isRemote(b.resolvedAction)}}"
        }
        return Response.json(200, json)
    }

    private suspend fun press(id: String): Response {
        val button = deps.buttons().firstOrNull { it.id == id } ?: return Response.error(404, "No such button")
        // Screen-only actions (launch an app, change pages, brightness) make no sense from a PC.
        if (!isRemote(button.resolvedAction)) return Response.error(409, "That button only works on the device screen")
        return deps.press(button).fold(
            onSuccess = { Response.json(200, "{\"ok\":true}") },
            onFailure = { Response.error(409, it.message ?: "Action failed") },
        )
    }

    private fun isRemote(a: DeckAction): Boolean =
        a is DeckAction.HaService || a is DeckAction.HaToggle || a is DeckAction.Http ||
            a is DeckAction.Webhook || a is DeckAction.WakeOnLan

    private companion object {
        // The page loads nothing external; lock it down accordingly.
        val PAGE_HEADERS = mapOf(
            "Content-Security-Policy" to "default-src 'self'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src 'self' data:",
            "X-Frame-Options" to "DENY",
        )
    }
}
