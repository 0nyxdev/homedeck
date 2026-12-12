package com.homedeck.media

import android.annotation.SuppressLint
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import okhttp3.OkHttpClient

/**
 * Trust for the companion's self-signed certificate: certificate pinning, not "trust everything".
 * With [expect] set, only the certificate with that SHA-256 fingerprint is accepted, as for a paired PC.
 * Without it (finding PCs), any certificate is accepted but recorded in [seen], to be pinned when pairing.
 * It records during the handshake because OkHttp hides an untrusted peer's chain afterwards.
 */
// Lint warns about any custom trust manager; this one pins rather than skips the check.
@SuppressLint("CustomX509TrustManager")
internal class PinningTrustManager(private val expect: String? = null) : X509TrustManager {
    @Volatile var seen: String? = null
        private set

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
        throw CertificateException("Client certificates are not supported")

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        val cert = chain.firstOrNull() ?: throw CertificateException("Missing PC certificate")
        cert.checkValidity()
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString("") { "%02x".format(it) }
        if (expect != null && fingerprint != expect) throw CertificateException("PC certificate changed")
        seen = fingerprint
    }
}

/**
 * Uses [trust] for TLS, in a context of its own so no pooled connection or resumed session skips the check.
 * The hostname isn't checked: the pinned certificate is the check, and the address in it goes stale when DHCP
 * moves the PC.
 */
internal fun OkHttpClient.Builder.pinnedTo(trust: PinningTrustManager): OkHttpClient.Builder =
    sslSocketFactory(SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }.socketFactory, trust)
        .hostnameVerifier { _, _ -> true }
