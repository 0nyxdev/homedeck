package com.homedeck.media

import com.homedeck.link.PinningTrustManager
import okhttp3.OkHttpClient
import javax.net.ssl.SSLContext

/**
 * Uses [trust] for TLS, in a context of its own so no pooled connection or resumed session skips the check.
 * The hostname isn't checked: the pinned certificate is the check, and the address in it goes stale when DHCP
 * moves the PC.
 */
internal fun OkHttpClient.Builder.pinnedTo(trust: PinningTrustManager): OkHttpClient.Builder =
    sslSocketFactory(SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }.socketFactory, trust)
        .hostnameVerifier { _, _ -> true }
