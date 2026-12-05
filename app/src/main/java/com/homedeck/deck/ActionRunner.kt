package com.homedeck.deck

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Failure from a non-Home-Assistant action. [offline] is true when the target could not be reached. */
class ActionException(message: String, val offline: Boolean = false, cause: Throwable? = null) : Exception(message, cause)

/** True when a failure means the target could not be reached (retry later, do not show as a bad config). */
val Throwable.isOffline: Boolean
    get() = when (this) {
        is HomeAssistantException -> offline
        is ActionException -> offline
        else -> false
    }

/**
 * Runs one [DeckAction]. Never retries: a repeated command may not be idempotent.
 * [haConfig] returns (baseUrl, token) or null when Home Assistant is not configured.
 * [local] performs device-local actions (launch, brightness, volume, night mode, navigation).
 */
class ActionRunner(
    private val haConfig: suspend () -> Pair<String, String>?,
    private val ha: HomeAssistantClient = HomeAssistantClient(),
    private val http: OkHttpClient = OkHttpClient(),
    private val local: suspend (DeckAction) -> Result<Unit> = {
        Result.failure(UnsupportedOperationException("Not available on this screen"))
    },
) {
    suspend fun run(button: DeckButton): Result<Unit> = run(button.resolvedAction)

    suspend fun run(action: DeckAction): Result<Unit> = when (action) {
        is DeckAction.HaService -> withHa { base, token ->
            ha.callService(base, token, action.entityId, action.service, action.data)
        }
        is DeckAction.HaToggle -> withHa { base, token -> toggle(base, token, action.entityId) }
        is DeckAction.Http -> sendHttp(action.url, action.method.name, action.headers, action.body, action.timeoutSeconds, action.expectStatus)
        is DeckAction.Webhook -> sendHttp(action.url, "POST", emptyMap(), action.body, 5, null)
        is DeckAction.WakeOnLan -> WakeOnLan.send(action.mac, action.broadcast, action.port)
        else -> local(action)
    }

    private suspend fun withHa(block: suspend (String, String) -> Result<Unit>): Result<Unit> {
        val (base, token) = haConfig() ?: return Result.failure(HomeAssistantException("Home Assistant is not configured"))
        return block(base, token)
    }

    private suspend fun toggle(base: String, token: String, entityId: String): Result<Unit> {
        val state = ha.entityState(base, token, entityId).getOrElse { return Result.failure(it) }
        val verb = when (state) {
            EntityState.On -> "turn_off"
            EntityState.Off -> "turn_on"
            EntityState.Unavailable, EntityState.Unknown ->
                return Result.failure(HomeAssistantException("Entity is unavailable"))
        }
        return ha.callService(base, token, entityId, "${entityId.substringBefore('.')}.$verb", null)
    }

    private suspend fun sendHttp(
        url: String,
        method: String,
        headers: Map<String, String>,
        body: String?,
        timeoutSeconds: Int,
        expectStatus: Int?,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val target = url.toHttpUrlOrNull()?.takeIf { it.scheme == "http" || it.scheme == "https" }
                ?: throw IllegalArgumentException("URL must be http or https")
            require(timeoutSeconds in 1..60) { "Timeout must be 1-60 s" }
            val request = Request.Builder()
                .url(target)
                .method(method, if (method == "GET") null else (body ?: "").toRequestBody(JSON))
                .apply { headers.forEach { (k, v) -> header(k, v) } }
                .build()
            val client = http.newBuilder().callTimeout(timeoutSeconds.toLong(), TimeUnit.SECONDS).build()
            client.newCall(request).execute().use { resp ->
                val ok = expectStatus?.let { resp.code == it } ?: resp.isSuccessful
                // Response body and headers are not included: they may echo secrets.
                if (ok) Result.success(Unit) else Result.failure(ActionException("Endpoint returned HTTP ${resp.code}"))
            }
        } catch (e: IOException) {
            Result.failure(ActionException("Cannot reach endpoint", offline = true, cause = e))
        } catch (e: IllegalArgumentException) {
            Result.failure(ActionException("Invalid HTTP action", cause = e))
        }
    }

    private companion object {
        val JSON = "application/json".toMediaType()
    }
}
