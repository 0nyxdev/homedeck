package com.homedeck.link

import android.annotation.SuppressLint
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.X509TrustManager

/**
 * Trust for HomeDeck's own self-signed certificates: certificate pinning, not "trust everything".
 * With [expect] set, only the certificate with that SHA-256 fingerprint is accepted, as for a paired device.
 * Without it (pairing), any certificate is accepted but recorded in [seen], to be pinned when pairing.
 * It records during the handshake because OkHttp hides an untrusted peer's chain afterwards.
 */
// Lint warns about any custom trust manager; this one pins rather than skips the check.
@SuppressLint("CustomX509TrustManager")
class PinningTrustManager(private val expect: String? = null) : X509TrustManager {
    @Volatile var seen: String? = null
        private set

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
        throw CertificateException("Client certificates are not supported")

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        val cert = chain.firstOrNull() ?: throw CertificateException("Missing certificate")
        cert.checkValidity()
        val fingerprint = sha256(cert.encoded)
        if (expect != null && fingerprint != expect) throw CertificateException("Certificate changed")
        seen = fingerprint
    }
}
