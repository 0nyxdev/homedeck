package com.homedeck.deck

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * [authRejected] is true for 401/403 (bad or revoked token). [offline] is true when the server
 * could not be reached at all. Other failures set neither.
 */
class HomeAssistantException(
    message: String,
    val authRejected: Boolean = false,
    cause: Throwable? = null,
    val offline: Boolean = false,
) : Exception(message, cause)

/** Home Assistant entity state as the deck cares about it. Anything not on/off/unavailable is Unknown. */
enum class EntityState { On, Off, Unavailable, Unknown }

/** Minimal Home Assistant REST client: call a service, read entity state, test the connection. Never logs the token. */
class HomeAssistantClient(http: OkHttpClient = defaultHttp) {
    private val http = http.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .build()

    /** POST {base}/api/services/{domain}/{service} with body {"entity_id": ..., ...data}. */
    suspend fun callService(baseUrl: String, token: String, button: DeckButton): Result<Unit> =
        callService(baseUrl, token, button.entityId, button.service, button.data)

    suspend fun callService(baseUrl: String, token: String, entityId: String, service: String, data: JsonObject?): Result<Unit> =
        execute { serviceRequest(baseUrl, token, entityId, service, data) }.map { }

    /** GET {base}/api/states/{entity}. */
    suspend fun entityState(baseUrl: String, token: String, entityId: String): Result<EntityState> =
        execute { stateRequest(baseUrl, token, entityId) }.mapCatching { body ->
            when (Json.parseToJsonElement(body).jsonObject["state"]?.jsonPrimitive?.content) {
                "on" -> EntityState.On
                "off" -> EntityState.Off
                "unavailable" -> EntityState.Unavailable
                else -> EntityState.Unknown
            }
        }

    /** True when the entity state is "on". Kept for existing callers; prefer [entityState]. */
    suspend fun isOn(baseUrl: String, token: String, entityId: String): Result<Boolean> =
        entityState(baseUrl, token, entityId).map { it == EntityState.On }

    /** GET {base}/api/ with the token. Success proves the URL is reachable and the token is accepted. */
    suspend fun ping(baseUrl: String, token: String): Result<Unit> =
        execute { pingRequest(baseUrl, token) }.map { }

    private suspend fun execute(build: () -> Request): Result<String> = withContext(Dispatchers.IO) {
        try {
            http.newCall(build()).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) {
                    return@withContext Result.failure(HomeAssistantException("Home Assistant rejected the token", authRejected = true))
                }
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(HomeAssistantException("Home Assistant returned HTTP ${resp.code}"))
                }
                Result.success(resp.body?.string().orEmpty())
            }
        } catch (e: HomeAssistantException) {
            Result.failure(e)
        } catch (e: IOException) {
            Result.failure(HomeAssistantException("Cannot reach Home Assistant", cause = e, offline = true))
        } catch (e: IllegalArgumentException) {
            Result.failure(HomeAssistantException("Invalid service configuration", cause = e))
        }
    }

    internal companion object {
        private val defaultHttp = OkHttpClient()
        private val JSON = "application/json".toMediaType()

        internal fun serviceRequest(baseUrl: String, token: String, button: DeckButton): Request =
            serviceRequest(baseUrl, token, button.entityId, button.service, button.data)

        internal fun serviceRequest(baseUrl: String, token: String, entityId: String, service: String, data: JsonObject?): Request {
            val (domain, name) = splitService(service)
            val body = JsonObject(mapOf("entity_id" to JsonPrimitive(entityId)) + (data ?: JsonObject(emptyMap())))
            return Request.Builder()
                .url(apiUrl(baseUrl, "services/$domain/$name"))
                .header("Authorization", "Bearer $token")
                .post(body.toString().toRequestBody(JSON))
                .build()
        }

        internal fun stateRequest(baseUrl: String, token: String, entityId: String): Request =
            Request.Builder()
                .url(apiUrl(baseUrl, "states/$entityId"))
                .header("Authorization", "Bearer $token")
                .get()
                .build()

        internal fun pingRequest(baseUrl: String, token: String): Request =
            Request.Builder()
                .url(apiUrl(baseUrl, ""))
                .header("Authorization", "Bearer $token")
                .get()
                .build()

        private fun apiUrl(baseUrl: String, path: String) =
            "${baseUrl.trim().trimEnd('/')}/api/$path".toHttpUrlOrNull()
                ?: throw HomeAssistantException("Invalid Home Assistant base URL")
    }
}
