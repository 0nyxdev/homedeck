package com.homedeck.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.io.InterruptedIOException
import java.math.BigDecimal
import kotlin.math.roundToInt

/** What a tap does. Anything not known to be harmless to tap, a lock or a garage door say, is only shown. */
enum class TileAction { Toggle, Run, None }

data class HomeTile(
    val id: String,
    val name: String,
    val status: String,
    val on: Boolean = false,
    val action: TileAction = TileAction.None,
    val climate: Climate? = null,
    /** How bright, or how fast, 0 to 1; null for what is only on or off. */
    val level: Float? = null,
    /** A number that goes up and down, so worth a graph. */
    val measured: Boolean = false,
    /** The last tap failed; [status] says why. */
    val failed: Boolean = false,
)

/** [target] is null when there is nothing to adjust: switched off, or a from-to range. */
data class Climate(
    val current: Double?,
    val target: Double?,
    val step: Double,
    val min: Double,
    val max: Double,
    val heating: Boolean,
    val boosted: Boolean,
    /** Preset names as the thermostat has them; null when it has no such preset. */
    val boost: String?,
    val cancel: String?,
)

/** A tile for an entity's state as /api/states/{id} gives it. */
internal fun homeTile(id: String, json: JsonObject): HomeTile {
    val a = json["attributes"] as? JsonObject ?: JsonObject(emptyMap())
    fun text(key: String) = (a[key] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
    fun number(key: String) = text(key)?.toDoubleOrNull()
    val state = (json["state"] as? JsonPrimitive)?.contentOrNull ?: "unknown"
    val domain = id.substringBefore('.')
    val name = if (id == "climate.wiser_whole_house") "Heating"
    else text("friendly_name") ?: text("name") ?: readable(id.substringAfter('.'))
    if (state == "unavailable") return HomeTile(id, name, "Unavailable")
    val on = state == "on"
    return when (domain) {
        "light", "switch", "input_boolean", "fan" -> {
            val adjusts = when (domain) {
                "light" -> (a["supported_color_modes"] as? JsonArray).orEmpty().any {
                    val mode = (it as? JsonPrimitive)?.contentOrNull
                    mode != null && mode != "onoff" && mode != "unknown"
                }
                "fan" -> "percentage" in a || ((number("supported_features")?.toInt() ?: 0) and FAN_SET_SPEED) != 0
                else -> false
            }
            val level = if (!on) 0.0 else if (domain == "light") number("brightness")?.div(255) else number("percentage")?.div(100)
            HomeTile(id, name, if (on) "On" else "Off", on, TileAction.Toggle, level = (level ?: 1.0).toFloat().coerceIn(0f, 1f).takeIf { adjusts })
        }
        "script" -> HomeTile(id, name, if (on) "Running" else "Tap to run", on, TileAction.Run)
        "scene", "button", "input_button" -> HomeTile(id, name, "Tap to run", action = TileAction.Run)
        "climate" -> {
            val presets = (a["preset_modes"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            val boosted = text("is_boosted") == "true" || text("preset_mode").orEmpty().startsWith("boost", ignoreCase = true)
            val left = number("boost_time_remaining")?.toInt() ?: 0
            HomeTile(
                id, name,
                status = when {
                    boosted -> if (left > 0) "Boost, $left min" else "Boost"
                    state == "off" -> "Off"
                    else -> readable(text("hvac_action") ?: state)
                },
                climate = Climate(
                    current = number("current_temperature"),
                    target = number("temperature").takeIf { state != "off" },
                    step = number("target_temp_step")?.takeIf { it > 0 } ?: 0.5,
                    min = number("min_temp") ?: 7.0,
                    max = number("max_temp") ?: 35.0,
                    heating = text("hvac_action") == "heating",
                    boosted = boosted,
                    boost = presets.firstOrNull { it.startsWith("boost", ignoreCase = true) },
                    cancel = presets.firstOrNull { it == "Cancel Overrides" || it == "none" },
                ),
            )
        }
        "weather" -> HomeTile(id, name, runCatching { HomeAssistantClient.weatherText(json.toString()) }.getOrDefault("Unknown"))
        "binary_sensor" -> {
            val opening = text("device_class") in setOf("door", "window", "garage_door", "opening")
            HomeTile(id, name, if (state == "unknown") "Unknown" else if (opening) (if (on) "Open" else "Closed") else if (on) "On" else "Off")
        }
        else -> {
            val unit = text("unit_of_measurement")?.takeIf { state != "unknown" }
            HomeTile(id, name, unit?.let { "$state $it" } ?: readable(state), measured = domain == "sensor" && unit != null && state.toFloatOrNull() != null)
        }
    }
}

private const val LOADING = "Loading…"

private const val FAN_SET_SPEED = 1 // Home Assistant FanEntityFeature.SET_SPEED

private fun readable(s: String) = s.replace('_', ' ').replaceFirstChar(Char::uppercase)

/** 18.0 is "18°", 18.5 is "18.5°". */
internal fun degrees(t: Double): String = BigDecimal.valueOf(t).stripTrailingZeros().toPlainString() + "°"

/**
 * The Home page's tiles. Lives with the app, so the page opens with what it last showed.
 * Used from the main thread only.
 */
class HomeState(
    private val ha: HomeAssistantClient,
    private val config: suspend () -> Pair<String, String>?,
    private val scope: CoroutineScope,
    /** The last answers, so the page opens with them after a restart too. */
    private val saved: File? = null,
    private val now: () -> Long = System::currentTimeMillis,
) {
    var tiles by mutableStateOf(
        runCatching { Json.decodeFromString<Map<String, JsonObject>>(saved!!.readText()).map { homeTile(it.key, it.value) } }.getOrDefault(emptyList()),
    )
        private set

    /** The last hour of each measured tile; see [graph]. */
    var graphs by mutableStateOf(emptyMap<String, List<Float?>>())
        private set

    /** Shown in place of the tiles. */
    var message by mutableStateOf(LOADING.takeIf { tiles.isEmpty() })
        private set
    /** Not known yet, rather than out of reach. */
    val loading get() = message == LOADING

    /** Until when a tile keeps what the tap made of it: Home Assistant reports the old state for a moment. */
    private val held = HashMap<String, Long>()
    private val pending = HashMap<String, Job>()

    /** Home Assistant brings a light back as bright as it was, without saying how bright until it has. */
    private val lastLevel = HashMap<String, Float>()
    private var refused: Pair<String, String>? = null
    private var misses = 0

    suspend fun refresh(ids: List<String>) {
        val config = config() ?: return say("Add the Home Assistant address and token in Settings, under Connections.")
        if (ids.isEmpty()) return say("Choose what to show in Settings, under Connections.")
        // Home Assistant can ban an address that keeps trying a bad token.
        if (config == refused) return
        val started = now()
        val (base, token) = config
        // One alone first, so a refused token costs one attempt and not one per tile.
        val first = ha.entity(base, token, ids[0])
        val problem = first.exceptionOrNull() as? HomeAssistantException
        if (problem?.refused == true) {
            refused = config
            return say("Home Assistant doesn't accept the token. Enter a new one in Settings, under Connections.")
        }
        if (problem != null && !problem.missing) {
            // One missed answer isn't worth clearing the page for.
            if (tiles.isEmpty() || ++misses > 1) say(problem.message ?: "Cannot reach Home Assistant")
            return
        }
        misses = 0
        val rest = coroutineScope { ids.drop(1).map { async { ha.entity(base, token, it) } }.awaitAll() }
        val answers = ids.zip(listOf(first) + rest).mapNotNull { (id, result) -> result.getOrNull()?.let { id to it } }.toMap()
        val before = tiles.associateBy { it.id }
        tiles = ids.zip(listOf(first) + rest) { id, result ->
            before[id]?.takeIf { started < (held[id] ?: 0) } ?: result.fold(
                onSuccess = { homeTile(id, it) },
                onFailure = { HomeTile(id, readable(id.substringAfter('.')), if ((it as? HomeAssistantException)?.missing == true) "Not found" else "No answer") },
            )
        }
        // Only when something on the page changed, to spare the flash.
        if (saved != null && answers.isNotEmpty() && tiles != before.values.toList()) {
            withContext(Dispatchers.IO) { runCatching { saved.writeText(Json.encodeToString(answers)) } }
        }
        tiles.forEach { t -> t.level?.takeIf { it > 0 }?.let { lastLevel[t.id] = it } }
        message = null
    }

    /** One that can't be fetched keeps what it had: the graph is an extra, and the tile itself says what is wrong. */
    suspend fun refreshGraphs(ids: List<String>) {
        val config = config() ?: return
        if (config == refused) return
        val (base, token) = config
        val at = now()
        val fresh = coroutineScope {
            ids.map { id -> async { ha.history(base, token, id, at - GRAPH_MS).getOrNull()?.let { id to graph(it, at) } } }.awaitAll()
        }.filterNotNull()
        graphs = graphs.filterKeys { it in ids } + fresh
    }

    private fun say(text: String) {
        message = text
        tiles = emptyList()
    }

    fun tap(tile: HomeTile) {
        val domain = tile.id.substringBefore('.')
        when (tile.action) {
            // On or off, never "toggle": what happens is what the tile showed, even if it was out of date.
            TileAction.Toggle -> send(
                tile.copy(on = !tile.on, status = if (tile.on) "Off" else "On", level = tile.level?.let { if (tile.on) 0f else lastLevel[tile.id] ?: 1f }),
                if (tile.on) "$domain.turn_off" else "$domain.turn_on",
            )
            TileAction.Run -> send(tile.copy(status = "Started"), if (domain.endsWith("button")) "$domain.press" else "$domain.turn_on")
            TileAction.None -> Unit
        }
    }

    /** Dragged to [level], 0 to 1. All the way down is off. */
    fun setLevel(tile: HomeTile, level: Float) {
        if (tile.level == null || tile.action != TileAction.Toggle || !level.isFinite()) return
        val percent = (level.coerceIn(0f, 1f) * 100).roundToInt()
        if (percent <= 0) {
            if (tile.on) tap(tile)
            return
        }
        val appliedLevel = percent / 100f
        lastLevel[tile.id] = appliedLevel
        val shown = tile.copy(on = true, status = "On", level = appliedLevel)
        if (tile.id.startsWith("fan.")) send(shown, "fan.set_percentage", "percentage" to JsonPrimitive(percent))
        else send(shown, "light.turn_on", "brightness_pct" to JsonPrimitive(percent))
    }

    /** One step warmer (1) or cooler (-1). Sent once the taps stop. */
    fun adjust(tile: HomeTile, direction: Int) {
        val c = tile.climate ?: return
        val target = ((c.target ?: return) + direction * c.step).coerceIn(c.min, c.max)
        send(tile.copy(climate = c.copy(target = target)), "climate.set_temperature", "temperature" to JsonPrimitive(target), wait = 800)
    }

    fun boost(tile: HomeTile) {
        val c = tile.climate ?: return
        val preset = (if (c.boosted) c.cancel else c.boost) ?: return
        send(
            tile.copy(status = if (c.boosted) "Cancelling" else "Boosting", climate = c.copy(boosted = !c.boosted)),
            "climate.set_preset_mode", "preset_mode" to JsonPrimitive(preset),
        )
    }

    private fun send(shown: HomeTile, service: String, data: Pair<String, JsonPrimitive>? = null, wait: Long = 0) {
        val id = shown.id
        show(shown.copy(failed = false), wait + HOLD_MS)
        // A newer tap replaces one still waiting to be sent, on the same thermostat.
        pending.remove(id)?.cancel()
        pending[id] = scope.launch {
            delay(wait)
            val (base, token) = config() ?: return@launch
            val error = ha.callService(base, token, id, service, data?.let { JsonObject(mapOf(it)) }).exceptionOrNull() ?: return@launch
            // Too slow to answer isn't a failure: the next refresh tells.
            if (error.cause is InterruptedIOException) held.remove(id)
            else show(shown.copy(status = error.message ?: "Failed", failed = true), HOLD_MS)
        }
    }

    private fun show(tile: HomeTile, forMs: Long) {
        held[tile.id] = now() + forMs
        tiles = tiles.map { if (it.id == tile.id) tile else it }
    }

    private companion object {
        const val HOLD_MS = 2_500L
    }
}

/** Something the Home page can show, for choosing in the companion. */
@Serializable
data class HomeEntity(val id: String, val name: String)

private val CHOICES = setOf(
    "light", "switch", "input_boolean", "fan", "climate", "script", "scene", "button", "input_button",
    "sensor", "binary_sensor", "lock", "cover", "weather",
)

/** Everything worth a tile in /api/states, by name. */
internal fun homeEntities(states: JsonArray): List<HomeEntity> = states.mapNotNull { state ->
    val json = state as? JsonObject ?: return@mapNotNull null
    val id = (json["entity_id"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
    if (id.substringBefore('.') in CHOICES) HomeEntity(id, homeTile(id, json).name.take(60)) else null
}.sortedBy { it.name.lowercase() }.take(1_500)
