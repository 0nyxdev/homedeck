package com.homedeck.phone

import android.app.Application
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.homedeck.link.CODE_LENGTH
import com.homedeck.link.PairedShow
import com.homedeck.link.PhoneAsk
import com.homedeck.link.PhoneLink
import com.homedeck.link.PhoneReply
import com.homedeck.link.plainCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.cert.CertificateException
import java.util.Base64

/** A paired Show and what it is called on this phone. */
internal data class Echo(val name: String, val show: PairedShow) {
    fun saved() = JSONObject().put("name", name).put("host", show.host).put("fingerprint", show.fingerprint).put("token", show.token)

    companion object {
        fun from(o: JSONObject) = Echo(o.getString("name"), PairedShow(o.getString("host"), o.getString("fingerprint"), o.getString("token")))
    }
}

/** The paired Shows, and what the chosen one last said. The phone only shows it: it never sounds an alarm itself. */
internal class EchoModel(app: Application) : AndroidViewModel(app) {
    // Private to this app and never backed up, as for the token of any other signed-in app.
    private val prefs = app.getSharedPreferences("show", 0)

    var echos by mutableStateOf(JSONArray(prefs.getString("echos", "[]")).let { a -> List(a.length()) { Echo.from(a.getJSONObject(it)) } })
        private set
    private var chosen by mutableStateOf(prefs.getString("chosen", null))
    val echo get() = echos.firstOrNull { it.show.fingerprint == chosen } ?: echos.firstOrNull()
    var reply by mutableStateOf<PhoneReply?>(null)
        private set
    /** Why the Show can't be reached; null while it can. */
    var offline by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    /** Something to tell once. */
    val messages = Channel<String>(Channel.BUFFERED)

    private val asks = Channel<PhoneAsk>(Channel.UNLIMITED)

    fun ask(ask: PhoneAsk) { asks.trySend(ask) }

    fun edit(key: String, value: String) = ask(PhoneAsk(edits = mapOf(key to value)))

    /** Keeps up with [echo] until cancelled: the app is only connected while it is open. */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun follow(echo: Echo) {
        val show = echo.show
        var link: PhoneLink? = null
        var again: PhoneAsk? = null
        while (asks.tryReceive().isSuccess) Unit // meant for when it was asked
        try {
            while (true) {
                val ask = again ?: if (link == null) PhoneAsk() else select {
                    asks.onReceive { it }
                    onTimeout(POLL_MS) { PhoneAsk() }
                }
                val asked = ask != PhoneAsk()
                try {
                    val got = withContext(Dispatchers.IO) {
                        link?.ask(ask) ?: PhoneLink(show.host, fingerprint = show.fingerprint).let {
                            link = it
                            it.ask(ask.copy(token = show.token))
                        }
                    }
                    again = null
                    if (got.unpaired) {
                        messages.trySend("${echo.name} removed this phone. Pair it again.")
                        return forget(echo)
                    }
                    reply = got
                    offline = null
                    got.error?.let { messages.trySend(it) }
                } catch (e: IOException) {
                    link?.close()
                    link = null
                    // The connection may just have gone stale: what was asked for gets a second try on a new one.
                    if (asked && again == null) {
                        again = ask
                        continue
                    }
                    if (asked) messages.trySend("That didn't reach the Echo Show.")
                    again = null
                    offline = if (e.cause is CertificateException) "Something else answers at ${show.host}." else "Can't reach ${echo.name} at ${show.host}. Is this phone on the home network?"
                    delay(RETRY_MS)
                }
            }
        } finally {
            link?.close()
        }
    }

    fun pair(address: String, code: String, name: String, onPaired: () -> Unit) {
        val host = address.trim()
        if (host.isEmpty() || plainCode(code).length != CODE_LENGTH) {
            messages.trySend("Type the address and the $CODE_LENGTH-character code from the Echo Show.")
            return
        }
        work {
            try {
                val show = withContext(Dispatchers.IO) { PhoneLink.pair(host, code, Build.MODEL) }
                // Paired once more: the new token replaces the old one.
                save(echos.filter { it.show.fingerprint != show.fingerprint } + Echo(name.trim().ifEmpty { "Echo Show" }, show))
                choose(show.fingerprint)
                onPaired()
            } catch (e: IOException) {
                messages.trySend(if (e.javaClass == IOException::class.java) e.message ?: "Pairing failed." else "No Echo Show answers at $host. Check the address, and that its code is still on screen.")
            }
        }
    }

    /** Looks for the paired Show's certificate at every address near its last one: the router may have moved it. */
    fun find() = work {
        val was = echo ?: return@work
        val old = was.show
        val near = old.host.substringBeforeLast('.', "")
        val scan = Dispatchers.IO.limitedParallelism(64)
        val host = channelFlow {
            for (i in 1..254) launch(scan) {
                val ip = "$near.$i"
                if (runCatching { PhoneLink(ip, fingerprint = old.fingerprint, connectMs = 1_000).close() }.isSuccess) send(ip)
            }
        }.firstOrNull()
        if (host != null) save(echos.map { if (it == was) was.copy(show = old.copy(host = host)) else it }) else messages.trySend("It isn't on this network.")
    }

    private fun work(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch { try { block() } finally { busy = false } }
    }

    /** Cuts the photo to the Show's screen here, so only that is sent. */
    fun sendPicture(uri: Uri) = work {
        val jpeg = withContext(Dispatchers.IO) { runCatching { screenPicture(getApplication<Application>().contentResolver, uri) }.getOrNull() }
        if (jpeg == null) messages.trySend("That picture can't be read.") else ask(PhoneAsk(picture = Base64.getEncoder().encodeToString(jpeg)))
    }

    private fun save(all: List<Echo>) {
        prefs.edit().putString("echos", JSONArray(all.map { it.saved() }).toString()).apply()
        offline = null
        echos = all
    }

    fun choose(fingerprint: String) {
        if (echo?.show?.fingerprint != fingerprint) reply = null // that was the other one's
        prefs.edit().putString("chosen", fingerprint).apply()
        offline = null
        chosen = fingerprint
    }

    fun forget(echo: Echo) {
        save(echos - echo)
        reply = null
    }

    private companion object {
        const val POLL_MS = 2_000L
        const val RETRY_MS = 3_000L
    }
}
