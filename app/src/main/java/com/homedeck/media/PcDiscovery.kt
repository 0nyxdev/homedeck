package com.homedeck.media

import com.homedeck.link.PinningTrustManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/** A HomeDeck companion found on the network, with the certificate it presented. */
internal data class FoundPc(val ip: String, val name: String, val fingerprint: String)

/**
 * Finds companions without any typing: waits for them to connect (see [PcDoor]) while probing port 8765 across this
 * device's /24 and the two usual home ranges, then asks the chosen PC to pair. The PC's owner must select Allow, so nothing pairs unseen.
 * The certificate seen when found is pinned for pairing and from then on.
 */
internal object PcDiscovery {
    private const val PORT = 8765
    private const val CALLED_MS = 70_000L

    private val base = OkHttpClient.Builder()
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(700, TimeUnit.MILLISECONDS)
        .callTimeout(3, TimeUnit.SECONDS)
        .build()

    private fun client(trust: PinningTrustManager, host: String) = base.newBuilder().pinnedTo(trust).through(PcDoor.shared, from = host).build()

    private val ipv4 = Regex("""(\d{1,3}\.){3}\d{1,3}""")

    private fun net(ip: String?) = ip?.takeIf { ipv4.matches(it) }?.substringBeforeLast('.')

    /** [near]'s /24 first (where the PC last was), then this device's, then 192.168.1.x and 192.168.0.x. */
    internal fun candidates(own: String?, near: String? = null): List<String> =
        listOfNotNull(net(near), net(own), "192.168.1", "192.168.0")
            .distinct()
            .flatMap { net -> (1..254).map { "$net.$it" } }
            .filter { it != own }

    // ponytail: probes three /24s (about 10 s worst case); add mDNS if other ranges matter.
    /**
     * Probes block a thread each (up to the connect timeout), so they get a pool of their own: on Dispatchers.IO
     * itself, 64 probes would hold every IO thread and stall the rest of the app, glucose fetches included.
     */
    private val probes = Dispatchers.IO.limitedParallelism(64)

    fun find(own: String?): Flow<FoundPc> = channelFlow {
        PcDoor.shared.welcomeAnyone()
        launch {
            // Most PCs can't be called, and call here instead: within a minute, as they look for Shows (dial.rs).
            withTimeoutOrNull(CALLED_MS) {
                val asked = mutableSetOf<String>()
                PcDoor.shared.callers.collect { host -> if (asked.add(host)) launch(probes) { hello(host)?.let { send(it) } } }
            }
        }
        launch { probe(own).collect { send(it) } }
    }

    /** Companions that can be called directly: older ones, and those let through Windows Firewall. */
    private fun probe(own: String?, near: String? = null): Flow<FoundPc> = channelFlow {
        for (host in candidates(own, near)) launch(probes) { hello(host)?.let { send(it) } }
    }

    /** The companion at a typed address such as "192.168.1.20" or "my-pc:8765", or null if none answers there. */
    suspend fun lookup(address: String): FoundPc? {
        val host = address.trim().removePrefix("https://").substringBefore('/').substringBefore(':')
        if (!Regex("[A-Za-z0-9.-]{1,253}").matches(host)) return null
        return withContext(Dispatchers.IO) { hello(host) }
    }

    /**
     * Finds the paired PC again after DHCP gave it a new address: the same pinned certificate somewhere else.
     * Returns the pairing code with the new address, or null when it isn't on the network.
     */
    suspend fun relocate(code: String, own: String?): String? {
        val pairing = PcPairing.parse(code) ?: return null
        val old = pairing.url.host
        val pc = probe(own, near = old).firstOrNull { it.fingerprint == pairing.fingerprint && it.ip != old } ?: return null
        return "https://${pc.ip}:$PORT/|${pairing.fingerprint}|${pairing.token}"
    }

    private fun hello(host: String): FoundPc? = runCatching {
        val trust = PinningTrustManager()
        client(trust, host).newCall(Request.Builder().url("https://$host:$PORT/v1/hello").build()).execute().use { r ->
            val body = r.json() ?: return null
            if (body["app"]?.jsonPrimitive?.content != "homedeck-companion") return null
            FoundPc(host, body["name"]?.jsonPrimitive?.content?.take(40)?.ifBlank { null } ?: host, trust.seen ?: return null)
        }
    }.getOrNull()

    /** Asks [pc] to pair and waits up to two minutes for Allow. Returns the pairing code to save. */
    suspend fun pair(pc: FoundPc, device: String): String = withContext(Dispatchers.IO) {
        PcDoor.shared.welcomeAnyone()
        val http = client(PinningTrustManager(expect = pc.fingerprint), pc.ip)
        val url = "https://${pc.ip}:$PORT/v1/pair"
        val ask = Request.Builder().url(url)
            .post(Json.encodeToString(JsonObject.serializer(), JsonObject(mapOf("device" to kotlinx.serialization.json.JsonPrimitive(device))))
                .toRequestBody("application/json".toMediaType()))
            .build()
        val id = http.newCall(ask).execute().use { r ->
            if (r.code == 409) throw IOException("Another Echo Show is pairing with ${pc.name}. Try again in a minute.")
            r.json()?.get("id")?.jsonPrimitive?.content ?: throw IOException("${pc.name} didn't answer the pairing request.")
        }
        try {
            poll(http, "$url/$id", pc)
        } finally {
            // Cancelled on the Show (or failed): take the prompt off the PC too. Harmless once answered.
            withContext(NonCancellable) {
                runCatching { http.newCall(Request.Builder().url("$url/$id").delete().build()).execute().close() }
            }
        }
    }

    private suspend fun poll(http: OkHttpClient, url: String, pc: FoundPc): String {
        repeat(125) {
            delay(1_000)
            val token = runCatching {
                http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    when (r.code) {
                        202 -> null
                        200 -> r.json()?.get("token")?.jsonPrimitive?.content
                        403 -> throw PairRefused("${pc.name} didn't allow it.")
                        else -> throw PairRefused("The request ran out of time. Try again and select Allow on the PC.")
                    }
                }
            }.getOrElse { if (it is PairRefused) throw IOException(it.message) else null }
            if (token != null) return "https://${pc.ip}:$PORT/|${pc.fingerprint}|$token"
        }
        throw IOException("The request ran out of time. Try again and select Allow on the PC.")
    }

    private class PairRefused(message: String) : Exception(message)

    private fun Response.json(): JsonObject? =
        if (!isSuccessful) null else runCatching { Json.parseToJsonElement(peekBody(4_096).string()).jsonObject }.getOrNull()
}
