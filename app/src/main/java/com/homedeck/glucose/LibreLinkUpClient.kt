package com.homedeck.glucose

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

// Unofficial LibreLinkUp endpoints; they may change without notice.
const val LLU_PRODUCT = "llu.android"
const val LLU_VERSION = "4.16.0"
private const val DEFAULT_BASE_URL = "https://api.libreview.io"
private val regionCode = Regex("[a-z0-9]{1,16}")

data class LibreLinkUpCredentials(val email: String, val password: String) {
    override fun toString() = "LibreLinkUpCredentials(redacted)"
}

/** Session token + account id. toString is redacted so it cannot leak into logs. */
data class LibreLinkUpSession(
    val baseUrl: String,
    val token: String,
    val accountId: String,
    val expiresAtMillis: Long,
    val patientId: String? = null,
) {
    override fun toString() = "LibreLinkUpSession(baseUrl=$baseUrl, redacted)"
}

/** Sensor details from a connection. Fields are optional: the provider may omit any of them. */
data class LibreLinkUpSensor(
    val serialNumber: String?,
    val activatedAtMillis: Long?,
)

/** One sharing connection on the follower account, keyed by [patientId]. */
data class LibreLinkUpConnection(
    val patientId: String,
    val sensor: LibreLinkUpSensor?,
    val latest: GlucoseReading?,
)

sealed class LibreLinkUpException(message: String) : Exception(message) {
    class NotConfigured : LibreLinkUpException("LibreLinkUp is not configured")
    class InvalidCredentials : LibreLinkUpException("LibreLinkUp rejected the email or password")
    class SessionExpired : LibreLinkUpException("LibreLinkUp session expired")
    class NoConnections : LibreLinkUpException("No glucose sharing connections on this account")
    class RateLimited(val retryAfterSeconds: Long?) : LibreLinkUpException("LibreLinkUp rate limit reached")
    class Api(val code: Int) : LibreLinkUpException("LibreLinkUp request failed ($code)")
    class UnexpectedResponse : LibreLinkUpException("Unexpected LibreLinkUp response")

    /** Envelope status 4: the follower must accept the terms of use in the FreeStyle LibreLink app. */
    class TermsNotAccepted : LibreLinkUpException(
        "Accept the LibreLinkUp terms of use in the LibreLinkUp app, then try again",
    )
}

/**
 * LibreLinkUp follower API client. [regionBaseUrl] maps a region code from a
 * login redirect (e.g. "eu") to its base URL; overridable for tests. [http] can
 * be shared with other clients (e.g. Home Assistant).
 */
class LibreLinkUpClient(
    private val http: OkHttpClient = OkHttpClient.Builder().followRedirects(false).build(),
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val regionBaseUrl: (String) -> String = { "https://api-$it.libreview.io" },
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun login(credentials: LibreLinkUpCredentials): LibreLinkUpSession =
        loginAt(baseUrl, credentials, redirected = false)

    private suspend fun loginAt(
        base: String,
        credentials: LibreLinkUpCredentials,
        redirected: Boolean,
    ): LibreLinkUpSession {
        val body = json.encodeToString(LoginRequest(credentials.email, credentials.password))
            .toRequestBody("application/json".toMediaType())
        val request = Request.Builder()
            .url("$base/llu/auth/login")
            .header("product", LLU_PRODUCT)
            .header("version", LLU_VERSION)
            .post(body)
            .build()
        val data = send(request) { LibreLinkUpException.InvalidCredentials() }
        val login = decoding { json.decodeFromJsonElement<LoginData>(data) }

        if (login.redirect) {
            val region = login.region?.lowercase(Locale.ROOT)?.takeIf(regionCode::matches)
                ?: throw LibreLinkUpException.UnexpectedResponse()
            if (redirected) throw LibreLinkUpException.UnexpectedResponse()
            return loginAt(regionBaseUrl(region), credentials, redirected = true)
        }
        val user = login.user ?: throw LibreLinkUpException.UnexpectedResponse()
        val ticket = login.authTicket ?: throw LibreLinkUpException.UnexpectedResponse()
        return LibreLinkUpSession(
            baseUrl = base,
            token = ticket.token,
            accountId = accountIdFor(user.id),
            expiresAtMillis = ticket.expires * 1000,
        )
    }

    /** All usable connections. Entries without a patientId are skipped. */
    suspend fun connections(session: LibreLinkUpSession): List<LibreLinkUpConnection> {
        val data = send(session.authorized("/llu/connections")) { LibreLinkUpException.SessionExpired() }
        return decoding { json.decodeFromJsonElement<List<Connection>>(data) }.mapNotNull { c ->
            val id = c.patientId?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            LibreLinkUpConnection(
                patientId = id,
                sensor = c.sensor?.let { LibreLinkUpSensor(it.serialNumber, it.activatedAtSeconds?.times(1000)) },
                latest = c.glucoseMeasurement?.toReading(),
            )
        }
    }

    suspend fun patientIds(session: LibreLinkUpSession): List<String> =
        connections(session).map { it.patientId }

    suspend fun graph(session: LibreLinkUpSession, patientId: String): List<GlucoseReading> {
        val data = send(session.authorized("/llu/connections/$patientId/graph")) {
            LibreLinkUpException.SessionExpired()
        }
        val graph = decoding { json.decodeFromJsonElement<GraphData>(data) }
        return (graph.graphData + listOfNotNull(graph.connection?.glucoseMeasurement))
            .mapNotNull { it.toReading() }
    }

    private fun LibreLinkUpSession.authorized(path: String): Request = Request.Builder()
        .url(baseUrl + path)
        .header("product", LLU_PRODUCT)
        .header("version", LLU_VERSION)
        .header("Authorization", "Bearer $token")
        .header("Account-Id", accountId)
        .build()

    /** Runs the request; maps 401 / status 2 to [onAuthFailure], 401 and 429 HTTP codes and status 4 to their errors. */
    private suspend fun send(
        request: Request,
        onAuthFailure: () -> LibreLinkUpException,
    ): JsonElement = withContext(Dispatchers.IO) {
        http.newCall(request).execute().use { response ->
            when {
                response.code == 401 -> throw onAuthFailure()
                response.code == 429 -> throw LibreLinkUpException.RateLimited(
                    retryAfterSeconds(response.header("Retry-After")),
                )
                !response.isSuccessful -> throw LibreLinkUpException.Api(response.code)
            }
            val text = response.body?.string() ?: throw LibreLinkUpException.UnexpectedResponse()
            val envelope = decoding { json.decodeFromString<Envelope>(text) }
            when (envelope.status) {
                0 -> envelope.data ?: throw LibreLinkUpException.UnexpectedResponse()
                2 -> throw onAuthFailure()
                4 -> throw LibreLinkUpException.TermsNotAccepted()
                429 -> {
                    val details = (envelope.data as? JsonObject)?.get("data") as? JsonObject
                    val lockout = (details?.get("lockout") as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 }
                    val delay = maxOf(retryAfterSeconds(response.header("Retry-After")) ?: 0, lockout ?: 0)
                    throw LibreLinkUpException.RateLimited(delay.takeIf { it > 0 })
                }
                else -> throw LibreLinkUpException.Api(envelope.status)
            }
        }
    }

    private inline fun <T> decoding(block: () -> T): T =
        try {
            block()
        } catch (e: SerializationException) {
            throw LibreLinkUpException.UnexpectedResponse()
        }
}

/**
 * Picks the connection to show. With no preference, the first one. A saved
 * [preferredPatientId] that is no longer listed returns null rather than falling
 * back to another person's readings.
 */
fun chooseConnection(
    connections: List<LibreLinkUpConnection>,
    preferredPatientId: String? = null,
): LibreLinkUpConnection? =
    if (preferredPatientId == null) connections.firstOrNull()
    else connections.firstOrNull { it.patientId == preferredPatientId }

/** Parses LibreLinkUp FactoryTimestamp ("M/d/yyyy h:mm:ss a", UTC) to epoch millis. */
internal fun parseFactoryTimestamp(value: String): Long =
    LocalDateTime.parse(value.trim(), FACTORY_TIMESTAMP)
        .toInstant(ZoneOffset.UTC)
        .toEpochMilli()

private fun parseFactoryTimestampOrNull(value: String): Long? =
    try {
        parseFactoryTimestamp(value)
    } catch (e: DateTimeParseException) {
        null
    }

private val FACTORY_TIMESTAMP = DateTimeFormatter.ofPattern("M/d/yyyy h:mm:ss a", Locale.US)

/** Retry-After as delta-seconds or an HTTP-date (RFC 9110). Null when absent or unparseable. */
internal fun retryAfterSeconds(value: String?): Long? {
    val text = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    text.toLongOrNull()?.let { return it.coerceAtLeast(0) }
    return try {
        val at = ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toEpochSecond()
        (at - Instant.now().epochSecond).coerceAtLeast(0)
    } catch (e: DateTimeParseException) {
        null
    }
}

internal fun accountIdFor(userId: String): String =
    MessageDigest.getInstance("SHA-256")
        .digest(userId.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

@Serializable
private data class LoginRequest(val email: String, val password: String)

@Serializable
private data class Envelope(val status: Int = 0, val data: JsonElement? = null)

@Serializable
private data class LoginData(
    val redirect: Boolean = false,
    val region: String? = null,
    val user: User? = null,
    val authTicket: AuthTicket? = null,
)

@Serializable
private data class User(val id: String)

@Serializable
private data class AuthTicket(val token: String, val expires: Long)

@Serializable
private data class Connection(
    val patientId: String? = null,
    val sensor: Sensor? = null,
    val glucoseMeasurement: Measurement? = null,
)

@Serializable
private data class Sensor(
    @SerialName("sn") val serialNumber: String? = null,
    @SerialName("a") val activatedAtSeconds: Long? = null,
)

@Serializable
private data class GraphData(
    val connection: Connection? = null,
    val graphData: List<Measurement> = emptyList(),
)

@Serializable
private data class Measurement(
    @SerialName("FactoryTimestamp") val factoryTimestamp: String? = null,
    @SerialName("ValueInMgPerDl") val valueInMgPerDl: Double? = null,
    @SerialName("TrendArrow") val trendArrow: Int? = null,
) {
    /** Null when the timestamp or value is missing or unusable, so one bad point cannot fail the graph. */
    fun toReading(): GlucoseReading? {
        val timestamp = factoryTimestamp?.let(::parseFactoryTimestampOrNull) ?: return null
        val mgdl = valueInMgPerDl?.takeIf { it.isFinite() && it > 0 } ?: return null
        return GlucoseReading(timestampMillis = timestamp, mgdl = mgdl, trend = Trend.fromArrow(trendArrow))
    }
}
