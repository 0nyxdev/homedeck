package com.homedeck.home

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit

/** [refused]: it answered, and doesn't accept the token. [missing]: it has no such entity. */
class HomeAssistantException(message: String, cause: Throwable? = null, val refused: Boolean = false, val missing: Boolean = false) : Exception(message, cause)

/** In place of a weather entity's id: whichever Home Assistant has. */
const val AUTO_WEATHER = "auto"

/** Minimal Home Assistant REST client: call a service, read entity state, test the connection. Never logs the token. */
class HomeAssistantClient(http: OkHttpClient = defaultHttp) {
    private val http = http.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .build()

    /** POST {base}/api/services/{domain}/{service} with body {"entity_id": ..., ...data}. */
    suspend fun callService(baseUrl: String, token: String, entityId: String, service: String, data: JsonObject?): Result<Unit> =
        execute { serviceRequest(baseUrl, token, entityId, service, data) }.map { }

    /** GET {base}/api/states/{entity}. */
    suspend fun entity(baseUrl: String, token: String, entityId: String): Result<JsonObject> =
        execute { stateRequest(baseUrl, token, entityId) }.mapCatching { Json.parseToJsonElement(it).jsonObject }

    /** A sensor's readings since [fromMillis]: GET {base}/api/history/period/{from}. */
    internal suspend fun history(baseUrl: String, token: String, entityId: String, fromMillis: Long): Result<List<Reading>> =
        execute { historyRequest(baseUrl, token, entityId, fromMillis) }.mapCatching { withContext(Dispatchers.Default) { readings(it) } }

    /** What the Home page could show: GET {base}/api/states. */
    suspend fun entities(baseUrl: String, token: String): Result<List<HomeEntity>> =
        execute { statesRequest(baseUrl, token) }
            .mapCatching { homeEntities(Json.parseToJsonElement(it).jsonArray) }

    /** The weather entity's state as "12° Cloudy"; [AUTO_WEATHER] finds one. */
    suspend fun weather(baseUrl: String, token: String, entityId: String): Result<String> =
        if (entityId == AUTO_WEATHER) execute { statesRequest(baseUrl, token) }.mapCatching { weatherText(firstWeather(it)) }
        else execute { stateRequest(baseUrl, token, entityId) }.mapCatching(::weatherText)

    /** GET {base}/api/ with the token. Success proves the URL is reachable and the token is accepted. */
    suspend fun ping(baseUrl: String, token: String): Result<Unit> =
        execute { pingRequest(baseUrl, token) }.map { }

    /**
     * Turns the one-time code from Home Assistant's sign-in page into a long-lived token of HomeDeck's own, listed under
     * [name] in the user's profile there, where it can be taken back. [clientId] is who the page was opened for: this
     * Show unless said otherwise.
     */
    suspend fun enrol(baseUrl: String, code: String, name: String, clientId: String = "${baseUrl.trim().trimEnd('/')}/"): Result<String> {
        val signedIn = execute {
            val form = FormBody.Builder().add("grant_type", "authorization_code").add("code", code)
                .add("client_id", clientId).build()
            Request.Builder().url(url(baseUrl, "auth/token")).post(form).build()
        }.mapCatching { Json.parseToJsonElement(it).jsonObject }.getOrElse { return Result.failure(it) }
        fun part(key: String) = signedIn[key]?.jsonPrimitive?.content.orEmpty()
        val token = longLivedToken(baseUrl, part("access_token"), name)
        // The sign-in itself has done its job. If this fails it only lies unused.
        execute {
            Request.Builder().url(url(baseUrl, "auth/revoke")).post(FormBody.Builder().add("token", part("refresh_token")).build()).build()
        }
        return token
    }

    /** Only Home Assistant's websocket hands these out. */
    private suspend fun longLivedToken(baseUrl: String, accessToken: String, name: String): Result<String> {
        val result = CompletableDeferred<Result<String>>()
        fun fail(message: String, cause: Throwable? = null) = result.complete(Result.failure(HomeAssistantException(message, cause)))
        val socket = http.newWebSocket(Request.Builder().url(url(baseUrl, "api/websocket")).build(), object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val m = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
                fun send(vararg fields: Pair<String, JsonPrimitive>) = webSocket.send(JsonObject(mapOf(*fields)).toString())
                when (m["type"]?.jsonPrimitive?.content) {
                    "auth_required" -> send("type" to JsonPrimitive("auth"), "access_token" to JsonPrimitive(accessToken))
                    "auth_ok" -> send(
                        "id" to JsonPrimitive(1), "type" to JsonPrimitive("auth/long_lived_access_token"),
                        "client_name" to JsonPrimitive(name), "lifespan" to JsonPrimitive(3650),
                    )
                    "auth_invalid" -> fail("Home Assistant rejected the sign-in")
                    "result" -> (m["result"] as? JsonPrimitive)?.contentOrNull?.let { result.complete(Result.success(it)) }
                        ?: fail("Home Assistant didn't create a token")
                }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { fail("Cannot reach Home Assistant", t) }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { fail("Home Assistant closed the connection") }
        })
        return try {
            withTimeoutOrNull(10_000) { result.await() } ?: Result.failure(HomeAssistantException("Home Assistant didn't answer"))
        } finally {
            socket.cancel()
        }
    }

    private suspend fun execute(build: () -> Request): Result<String> = withContext(Dispatchers.IO) {
        try {
            http.newCall(build()).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) {
                    return@withContext Result.failure(HomeAssistantException("Home Assistant rejected the token", refused = true))
                }
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(HomeAssistantException("Home Assistant returned HTTP ${resp.code}", missing = resp.code == 404))
                }
                Result.success(resp.body.string())
            }
        } catch (e: HomeAssistantException) {
            Result.failure(e)
        } catch (e: IOException) {
            Result.failure(HomeAssistantException("Cannot reach Home Assistant", cause = e))
        } catch (e: IllegalArgumentException) {
            Result.failure(HomeAssistantException("Invalid service configuration", cause = e))
        }
    }

    internal companion object {
        /** "12° Cloudy" from a weather.* state; the condition alone when there is no temperature. */
        internal fun weatherText(body: String): String {
            val json = Json.parseToJsonElement(body).jsonObject
            val condition = json["state"]?.jsonPrimitive?.content ?: throw HomeAssistantException("No weather state")
            if (condition == "unavailable" || condition == "unknown") throw HomeAssistantException("Weather unavailable")
            val label = WEATHER_LABELS[condition] ?: condition.replace('-', ' ').replaceFirstChar(Char::uppercase)
            val temp = json["attributes"]?.jsonObject?.get("temperature")?.jsonPrimitive?.content?.toDoubleOrNull()
            return if (temp == null) label else "${kotlin.math.round(temp).toInt()}° $label"
        }

        /** The first weather entity in /api/states, as its own JSON. */
        internal fun firstWeather(states: String): String = Json.parseToJsonElement(states).jsonArray.map { it.jsonObject }
            .filter { it["entity_id"]?.jsonPrimitive?.content?.startsWith("weather.") == true }
            .minByOrNull { it.getValue("entity_id").jsonPrimitive.content }?.toString()
            ?: throw HomeAssistantException("Home Assistant has no weather")

        private val WEATHER_LABELS = mapOf(
            "clear-night" to "Clear", "cloudy" to "Cloudy", "exceptional" to "Unusual weather", "fog" to "Fog",
            "hail" to "Hail", "lightning" to "Thunder", "lightning-rainy" to "Thunderstorms", "partlycloudy" to "Partly cloudy",
            "pouring" to "Heavy rain", "rainy" to "Rain", "snowy" to "Snow", "snowy-rainy" to "Sleet", "sunny" to "Sunny",
            "windy" to "Windy", "windy-variant" to "Windy",
        )

        private val defaultHttp = OkHttpClient()
        private val JSON = "application/json".toMediaType()

        internal fun serviceRequest(baseUrl: String, token: String, entityId: String, service: String, data: JsonObject?): Request {
            val body = JsonObject(mapOf("entity_id" to JsonPrimitive(entityId)) + (data ?: JsonObject(emptyMap())))
            return Request.Builder()
                .url(apiUrl(baseUrl, "services/${service.replace('.', '/')}"))
                .header("Authorization", "Bearer $token")
                .post(body.toString().toRequestBody(JSON))
                .build()
        }

        private fun statesRequest(baseUrl: String, token: String): Request =
            Request.Builder().url(apiUrl(baseUrl, "states")).header("Authorization", "Bearer $token").build()

        internal fun stateRequest(baseUrl: String, token: String, entityId: String): Request =
            Request.Builder()
                .url(apiUrl(baseUrl, "states/$entityId"))
                .header("Authorization", "Bearer $token")
                .get()
                .build()

        internal fun historyRequest(baseUrl: String, token: String, entityId: String, fromMillis: Long): Request =
            Request.Builder()
                .url(apiUrl(baseUrl, "history/period/${Instant.ofEpochMilli(fromMillis)}?filter_entity_id=$entityId&minimal_response&no_attributes"))
                .header("Authorization", "Bearer $token")
                .build()

        internal fun pingRequest(baseUrl: String, token: String): Request =
            Request.Builder()
                .url(apiUrl(baseUrl, ""))
                .header("Authorization", "Bearer $token")
                .get()
                .build()

        private fun apiUrl(baseUrl: String, path: String) = url(baseUrl, "api/$path")

        private fun url(baseUrl: String, path: String) =
            "${baseUrl.trim().trimEnd('/')}/$path".toHttpUrlOrNull()
                ?: throw HomeAssistantException("Invalid Home Assistant base URL")
    }
}
