package com.homedeck.home

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import java.util.UUID

/** Where Home Assistant sends the browser once signed in. Never loaded: the page is closed first. */
private fun returnTo(base: String) = "$base/homedeck-signed-in"

/**
 * Home Assistant's own sign-in page, so the password (and any second factor) is only ever typed there.
 * [onCode] gets a one-time code for [com.homedeck.home.HomeAssistantClient.enrol], or null when given up.
 */
@SuppressLint("SetJavaScriptEnabled") // Home Assistant's sign-in page is a script; no other address is opened.
@Composable
internal fun HaSignIn(baseUrl: String, onCode: (String?) -> Unit) {
    val base = baseUrl.trim().trimEnd('/')
    val state = remember { UUID.randomUUID().toString() }
    BackHandler { onCode(null) }
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val to = request.url
                        if (to.toString().startsWith(returnTo(base) + "?")) {
                            onCode(to.getQueryParameter("code").takeIf { to.getQueryParameter("state") == state })
                            return true
                        }
                        return to.authority != Uri.parse(base).authority
                    }
                }
                loadUrl(
                    Uri.parse("$base/auth/authorize").buildUpon()
                        .appendQueryParameter("response_type", "code")
                        .appendQueryParameter("client_id", "$base/")
                        .appendQueryParameter("redirect_uri", returnTo(base))
                        .appendQueryParameter("state", state)
                        .build().toString(),
                )
            }
        },
        onRelease = {
            it.destroy()
            // Nobody stays signed in here; HomeDeck keeps only its own token.
            CookieManager.getInstance().removeAllCookies(null)
            WebStorage.getInstance().deleteAllData()
        },
    )
}
