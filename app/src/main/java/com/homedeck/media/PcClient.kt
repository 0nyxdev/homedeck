package com.homedeck.media

import java.io.IOException
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

internal class PcPairing(val url: HttpUrl, val token: String, val fingerprint: String) {
    override fun toString() = "PcPairing(redacted)"

    companion object {
        private val hex = Regex("[0-9a-fA-F]{64}")

        fun parse(code: String): PcPairing? {
            val parts = code.trim().split('|')
            if (parts.size != 3 || !hex.matches(parts[1]) || !hex.matches(parts[2])) return null
            val url = parts[0].toHttpUrlOrNull()?.takeIf {
                it.isHttps && it.username.isEmpty() && it.password.isEmpty() &&
                    it.encodedPath == "/" && it.query == null && it.fragment == null
            } ?: return null
            return PcPairing(url, parts[2], parts[1].lowercase())
        }
    }
}

@Serializable
internal data class PcPlayback(
    val available: Boolean = false,
    /** Player name from the companion, e.g. "Spotify" or "Chrome". */
    val source: String = "",
    val title: String = "",
    val artist: String = "",
    val playing: Boolean = false,
    val canToggle: Boolean = false,
    val canPrevious: Boolean = false,
    val canNext: Boolean = false,
    /** Changes with the track; artwork is refetched only when it does. Blank means no artwork. */
    val artId: String = "",
    /** Whether the PC's speakers are muted; null when it has none or the companion is older. */
    val muted: Boolean? = null,
)

/** A custom button provisioned in the companion. The Show never sees what it does, only its caption. */
@Serializable
internal data class PcButton(
    val id: String,
    val label: String,
    val color: String = "",
    val caption: String = "",
    /** Hash of the button's picture; changes when the picture does. Null when it has none. */
    val image: String? = null,
    /** For toggles such as the PC microphone: true while it is muted. Null for ordinary buttons. */
    val active: Boolean? = null,
)

/** What the Show is doing, for the companion's status card and tray icon. */
@Serializable
internal data class ShowStatus(
    /** Latest reading as shown, e.g. "5.2"; blank when there is no recent one. */
    val glucose: String = "",
    val unit: String = "",
    val trend: String = "",
    /** urgent, low, high, ok, or stale. */
    val level: String = "stale",
    val muted: Boolean = false,
    /** "Muted until 07:00" or "Muted"; blank when not muted. */
    val mute: String = "",
    val alarms: String = "",
    /** Screen brightness 0-100, or -1 when unknown. */
    val brightness: Int = -1,
    val lux: Float? = null,
)

/** What the Show posts to the companion: its editable settings, and how the last edits went. */
@Serializable
internal data class SettingsReport(
    val fields: List<com.homedeck.settings.RemoteField>,
    val applied: Long = 0,
    val error: String? = null,
    val status: ShowStatus? = null,
)

/** Edits waiting in the companion; id 0 means none. */
@Serializable
internal data class SettingsEdits(
    val id: Long = 0,
    val edits: Map<String, String> = emptyMap(),
    /** Mute mode as asked for on the PC; null when it asked for nothing. */
    val mute: Boolean? = null,
)

@Serializable
private class PcError(val error: String = "")

internal enum class PcMediaAction(val path: String) {
    Previous("previous"), Toggle("toggle"), Next("next"),
    VolumeDown("volume-down"), Mute("mute"), VolumeUp("volume-up"),
}

internal class PcClient(private val pairing: PcPairing) {
    private val json = Json { ignoreUnknownKeys = true }
    private val trust = object : X509TrustManager {
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
            throw CertificateException("Client certificates are not supported")
        }

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            val certificate = chain.firstOrNull() ?: throw CertificateException("Missing PC certificate")
            certificate.checkValidity()
            val fingerprint = MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
                .joinToString("") { "%02x".format(it) }
            if (fingerprint != pairing.fingerprint) throw CertificateException("PC certificate changed")
        }
    }
    private val http = OkHttpClient.Builder()
        .sslSocketFactory(SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }.socketFactory, trust)
        // The pinned certificate is the check; the address in it goes stale when DHCP moves the PC.
        .hostnameVerifier { _, _ -> true }
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(4, TimeUnit.SECONDS)
        .build()

    suspend fun playback(): PcPlayback = getJson(request().get().build())

    suspend fun buttons(): List<PcButton> = getJson(authorized(pairing.url.resolve("v1/buttons")!!).get().build())

    suspend fun press(id: String) = withContext(Dispatchers.IO) {
        val url = pairing.url.newBuilder().addPathSegments("v1/buttons").addPathSegment(id).build()
        http.newCall(authorized(url).post(ByteArray(0).toRequestBody()).build()).execute().use {
            if (it.isSuccessful) return@use
            val reason = runCatching { json.decodeFromString<PcError>(it.peekBody(1_024).string()).error }.getOrNull()
            throw IOException(reason?.take(120)?.ifBlank { null } ?: "The PC could not run that button.")
        }
    }

    suspend fun syncSettings(report: SettingsReport): SettingsEdits = getJson(
        authorized(pairing.url.resolve("v1/settings")!!)
            .post(json.encodeToString(SettingsReport.serializer(), report).toRequestBody("application/json".toMediaType()))
            .build(),
    )

    private suspend inline fun <reified T> getJson(request: Request): T = withContext(Dispatchers.IO) {
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("PC did not accept the request")
            val body = response.peekBody(65_537).string()
            if (body.length > 65_536) throw IOException("PC response is too large")
            json.decodeFromString<T>(body)
        }
    }

    /** Album art bytes, or null when the player has none. Capped at 4 MB. */
    suspend fun art(): ByteArray? = image(request(art = true).get().build())

    /** A button's picture bytes, or null when it has none. */
    suspend fun buttonImage(id: String): ByteArray? =
        image(authorized(pairing.url.newBuilder().addPathSegments("v1/buttons").addPathSegment(id).addPathSegment("image").build()).get().build())

    private suspend fun image(request: Request): ByteArray? = withContext(Dispatchers.IO) {
        http.newCall(request).execute().use { response ->
            if (response.code == 404) return@use null
            if (!response.isSuccessful) throw IOException("PC did not accept the request")
            val body = response.body ?: return@use null
            if (body.contentLength() > 4_000_000) throw IOException("Artwork is too large")
            val source = body.source()
            source.request(4_000_001)
            if (source.buffer.size > 4_000_000) throw IOException("Artwork is too large")
            source.buffer.readByteArray()
        }
    }

    suspend fun send(action: PcMediaAction) = withContext(Dispatchers.IO) {
        http.newCall(request(action).post(ByteArray(0).toRequestBody()).build()).execute().use {
            if (!it.isSuccessful) throw IOException("The player did not accept the command")
        }
    }

    private fun request(action: PcMediaAction? = null, art: Boolean = false): Request.Builder {
        val url = pairing.url.newBuilder().addPathSegments("v1/media")
        action?.let { url.addPathSegment(it.path) }
        if (art) url.addPathSegment("art")
        return authorized(url.build())
    }

    private fun authorized(url: HttpUrl) = Request.Builder().url(url).header("Authorization", "Bearer ${pairing.token}")
}