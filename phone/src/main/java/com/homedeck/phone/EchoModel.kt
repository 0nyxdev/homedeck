package com.homedeck.phone

import android.app.Application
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
import java.io.IOException
import java.security.cert.CertificateException

/** The paired Show, and what it last said. */
internal class EchoModel(app: Application) : AndroidViewModel(app) {
    // Private to this app and never backed up, as for the token of any other signed-in app.
    private val prefs = app.getSharedPreferences("show", 0)

    var show by mutableStateOf(prefs.getString("token", null)?.let { PairedShow(prefs.getString("host", "")!!, prefs.getString("fingerprint", "")!!, it) })
        private set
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

    fun edit(key: String, value: String) { asks.trySend(PhoneAsk(edits = mapOf(key to value))) }

    fun goTo(page: String) { asks.trySend(PhoneAsk(page = page)) }

    /** Keeps up with [show] until cancelled: the app is only connected while it is open. */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun follow(show: PairedShow) {
        var link: PhoneLink? = null
        var again: PhoneAsk? = null
        while (asks.tryReceive().isSuccess) Unit // meant for when it was asked
        try {
            while (true) {
                val ask = again ?: if (link == null) PhoneAsk() else select {
                    asks.onReceive { it }
                    onTimeout(POLL_MS) { PhoneAsk() }
                }
                val asked = ask.page != null || ask.edits.isNotEmpty()
                try {
                    val got = withContext(Dispatchers.IO) {
                        link?.ask(ask) ?: PhoneLink(show.host, fingerprint = show.fingerprint).let {
                            link = it
                            it.ask(ask.copy(token = show.token))
                        }
                    }
                    again = null
                    if (got.unpaired) {
                        messages.trySend("The Echo Show removed this phone. Pair it again.")
                        return forget()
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
                    offline = if (e.cause is CertificateException) "Something else answers at ${show.host}." else "Can't reach the Echo Show at ${show.host}. Is this phone on the home network?"
                    delay(RETRY_MS)
                }
            }
        } finally {
            link?.close()
        }
    }

    fun pair(address: String, code: String) {
        val host = address.trim()
        if (host.isEmpty() || plainCode(code).length != CODE_LENGTH) {
            messages.trySend("Type the address and the $CODE_LENGTH-character code from the Echo Show.")
            return
        }
        work {
            try {
                save(withContext(Dispatchers.IO) { PhoneLink.pair(host, code, Build.MODEL) })
            } catch (e: IOException) {
                messages.trySend(if (e.javaClass == IOException::class.java) e.message ?: "Pairing failed." else "No Echo Show answers at $host. Check the address, and that its code is still on screen.")
            }
        }
    }

    /** Looks for the paired Show's certificate at every address near its last one: the router may have moved it. */
    fun find() = work {
        val old = show ?: return@work
        val near = old.host.substringBeforeLast('.', "")
        val scan = Dispatchers.IO.limitedParallelism(64)
        val host = channelFlow {
            for (i in 1..254) launch(scan) {
                val ip = "$near.$i"
                if (runCatching { PhoneLink(ip, fingerprint = old.fingerprint, connectMs = 1_000).close() }.isSuccess) send(ip)
            }
        }.firstOrNull()
        if (host != null) save(old.copy(host = host)) else messages.trySend("It isn't on this network.")
    }

    private fun work(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch { try { block() } finally { busy = false } }
    }

    private fun save(paired: PairedShow) {
        prefs.edit().putString("host", paired.host).putString("fingerprint", paired.fingerprint).putString("token", paired.token).apply()
        offline = null
        show = paired
    }

    fun forget() {
        prefs.edit().clear().apply()
        show = null
        reply = null
        offline = null
    }

    private companion object {
        const val POLL_MS = 2_000L
        const val RETRY_MS = 3_000L
    }
}
