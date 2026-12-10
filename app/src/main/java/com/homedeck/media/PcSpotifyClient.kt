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
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

internal class PcSpotifyPairing(val url: HttpUrl, val token: String, val fingerprint: String) {
    override fun toString() = "PcSpotifyPairing(redacted)"

    companion object {
        private val hex = Regex("[0-9a-fA-F]{64}")

        fun parse(code: String): PcSpotifyPairing? {
            val parts = code.trim().split('|')
            if (parts.size != 3 || !hex.matches(parts[1]) || !hex.matches(parts[2])) return null
            val url = parts[0].toHttpUrlOrNull()?.takeIf {
                it.isHttps && it.username.isEmpty() && it.password.isEmpty() &&
                    it.encodedPath == "/" && it.query == null && it.fragment == null
            } ?: return null
            return PcSpotifyPairing(url, parts[2], parts[1].lowercase())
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
)

internal enum class PcMediaAction(val path: String) {
    Previous("previous"), Toggle("toggle"), Next("next"),
}

internal class PcSpotifyClient(private val pairing: PcSpotifyPairing) {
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
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(4, TimeUnit.SECONDS)
        .build()

    suspend fun playback(): PcPlayback = withContext(Dispatchers.IO) {
        http.newCall(request().get().build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("PC did not accept the request")
            val body = response.peekBody(16_385).string()
            if (body.length > 16_384) throw IOException("PC response is too large")
            json.decodeFromString<PcPlayback>(body)
        }
    }

    /** Album art bytes, or null when the player has none. Capped at 4 MB. */
    suspend fun art(): ByteArray? = withContext(Dispatchers.IO) {
        http.newCall(request(art = true).get().build()).execute().use { response ->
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
        return Request.Builder().url(url.build()).header("Authorization", "Bearer ${pairing.token}")
    }
}