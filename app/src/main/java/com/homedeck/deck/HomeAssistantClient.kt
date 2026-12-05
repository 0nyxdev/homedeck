package com.homedeck.deck

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.util.concurrent.TimeUnit

/** [authRejected] is true for 401/403 (bad or revoked token); false for connectivity or other failures. */
class HomeAssistantException(message: String, val authRejected: Boolean = false, cause: Throwable? = null) :
    Exception(message, cause)

/** Minimal Home Assistant REST client: call a service, read an entity's on/off state. Never logs the token. */
class HomeAssistantClient(http: OkHttpClient = defaultHttp) {
    private val http = http.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .build()

    /** POST {base}/api/services/{domain}/{service} with body {"entity_id": ..., ...data}. */
    suspend fun callService(baseUrl: String, token: String, button: DeckButton): Result<Unit> =
        execute { serviceRequest(baseUrl, token, button) }.map { }

    /** GET {base}/api/states/{entity}. Returns true when state is "on", false otherwise. */
    suspend fun isOn(baseUrl: String, token: String, entityId: String): Result<Boolean> =
        execute { stateRequest(baseUrl, token, entityId) }.mapCatching { body ->
            Json.parseToJsonElement(body).jsonObject["state"]?.jsonPrimitive?.content == "on"
        }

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
            Result.failure(HomeAssistantException("Cannot reach Home Assistant", cause = e))
        } catch (e: IllegalArgumentException) {
            Result.failure(HomeAssistantException("Invalid service configuration", cause = e))
        }
    }

    internal companion object {
        private val defaultHttp = OkHttpClient()
        private val JSON = "application/json".toMediaType()

        internal fun serviceRequest(baseUrl: String, token: String, button: DeckButton): Request {
            val (domain, service) = splitService(button.service)
            val body = JsonObject(
                mapOf("entity_id" to JsonPrimitive(button.entityId)) + (button.data ?: JsonObject(emptyMap()))
            )
            return Request.Builder()
                .url(apiUrl(baseUrl, "services/$domain/$service"))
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

        private fun apiUrl(baseUrl: String, path: String) =
            "${baseUrl.trim().trimEnd('/')}/api/$path".toHttpUrlOrNull()
                ?: throw HomeAssistantException("Invalid Home Assistant base URL")
    }
}
