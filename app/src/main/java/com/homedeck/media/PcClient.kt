package com.homedeck.media

import com.homedeck.settings.RemoteField
import com.homedeck.home.HomeEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** The PC answered, but refused or failed the request. Unlike a connection failure, it says the PC is there. */
internal class PcRefused(message: String) : IOException(message)

/** True when [e] means the PC couldn't be reached at all (not there, or someone else at its address). */
internal fun isUnreachable(e: Throwable) = e is IOException && e !is PcRefused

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
    /** The music card is turned off in the companion's Buttons tab. */
    val hideCard: Boolean = false,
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
    /** Half as wide as the others. */
    val half: Boolean = false,
)

/** A game installed on the PC. */
@Serializable
internal data class PcGame(val id: String, val name: String, val store: String = "", val cover: Boolean = false)

/** [ready] is false while the PC is still looking. */
@Serializable
internal data class PcGames(val ready: Boolean = false, val games: List<PcGame> = emptyList())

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
    /** How signing in to Home Assistant stands, e.g. "Signed in". */
    val ha: String = "",
)

/** Home Assistant's one-time code from its sign-in page, and the address that page was opened for. */
@Serializable
internal data class HaCode(val code: String, val clientId: String, val baseUrl: String = "")

/** What the Show posts to the companion: its editable settings, and how the last edits went. */
@Serializable
internal data class SettingsReport(
    val fields: List<RemoteField>,
    val applied: Long = 0,
    val error: String? = null,
    val status: ShowStatus? = null,
    /** What the Home page can show, once after the companion asks. */
    val haEntities: HaEntities? = null,
)

@Serializable
internal data class HaEntities(val request: Long, val devices: List<HomeEntity> = emptyList(), val error: String? = null)

/** Edits waiting in the companion; id 0 means none. */
@Serializable
internal data class SettingsEdits(
    val id: Long = 0,
    val edits: Map<String, String> = emptyMap(),
    /** Mute mode as asked for on the PC; null when it asked for nothing. */
    val mute: Boolean? = null,
    /** An alarm type (AlarmType name) to test once, or STOP to end a held test; null when none. */
    val testAlarm: String? = null,
    /** Unsaved volume and sound to test with; null uses the saved ones. */
    val testVolume: Int? = null,
    val testSound: String? = null,
    /** Play the PC's sound here; see [PcAudio]. */
    val audio: Boolean = false,
    /** Someone signed in to Home Assistant on the PC, for this Show. */
    val haSignIn: HaCode? = null,
    /** The companion wants to list what the Home page can show. */
    val haEntities: Long? = null,
)

@Serializable
private class PcError(val error: String = "")

internal enum class PcMediaAction(val path: String) {
    Previous("previous"), Toggle("toggle"), Next("next"),
    VolumeDown("volume-down"), Mute("mute"), VolumeUp("volume-up"),
}

internal class PcClient(private val pairing: PcPairing, door: PcDoor = PcDoor.shared) {
    private val json = Json { ignoreUnknownKeys = true }
    private val http = OkHttpClient.Builder()
        .pinnedTo(PinningTrustManager(pairing.fingerprint))
        .through(door)
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(4, TimeUnit.SECONDS)
        .build()

    suspend fun playback(): PcPlayback = getJson(request().get().build())

    suspend fun buttons(): List<PcButton> = getJson(authorized(pairing.url.resolve("v1/buttons")!!).get().build())

    /** A big library is a long list, so this one may be larger than other replies. */
    suspend fun games(): PcGames = getJson(authorized(pairing.url.resolve("v1/games")!!).get().build(), limit = 1_000_000)

    /** A game's cover, already the size it is shown at, or null when it has none. */
    suspend fun gameCover(id: String): ByteArray? =
        image(authorized(pairing.url.newBuilder().addPathSegments("v1/games").addPathSegment(id).addPathSegment("cover").build()).get().build())

    suspend fun startGame(id: String) = run("v1/games", id, "The PC could not start it.")

    /** The game wheel as it is now. Asking is what tells the others this Show has it open. */
    suspend fun wheel(): WheelView = getJson(authorized(pairing.url.resolve("v1/wheel")!!).get().build(), limit = 1_000_000)

    /** Does start, spin, yes, no or finish, and returns the wheel as it is after. */
    suspend fun wheel(action: String): WheelView = getJson(
        authorized(pairing.url.resolve("v1/wheel/$action")!!).post(ByteArray(0).toRequestBody()).build(), limit = 1_000_000,
    )

    suspend fun wheelName(name: String): WheelView = getJson(
        authorized(pairing.url.resolve("v1/wheel/name")!!)
            .post(json.encodeToString(mapOf("name" to name)).toRequestBody("application/json".toMediaType())).build(),
        limit = 1_000_000,
    )

    suspend fun wheelCover(): ByteArray? = image(authorized(pairing.url.resolve("v1/wheel/cover")!!).get().build())

    suspend fun addWheelGame(id: String) =
        run("v1/wheel/games", id, "Couldn't add the game. Check that your PC is running the latest HomeDeck Companion.")

    /** Starts the game the wheel landed on, or opens its Steam page. */
    suspend fun wheelLaunch() = run("v1/wheel", "launch", "The PC could not open it.")

    /** This Show has left the wheel page. */
    suspend fun wheelLeave() = run("v1/wheel", "leave", "")

    suspend fun press(id: String) = run("v1/buttons", id, "The PC could not run that button.")

    private suspend fun run(path: String, id: String, failed: String) = withContext(Dispatchers.IO) {
        val url = pairing.url.newBuilder().addPathSegments(path).addPathSegment(id).build()
        http.newCall(authorized(url).post(ByteArray(0).toRequestBody()).build()).execute().use {
            if (it.isSuccessful) return@use
            val reason = runCatching { json.decodeFromString<PcError>(it.peekBody(1_024).string()).error }.getOrNull()
            throw PcRefused(reason?.take(120)?.ifBlank { null } ?: failed)
        }
    }

    suspend fun syncSettings(report: SettingsReport): SettingsEdits = getJson(
        authorized(pairing.url.resolve("v1/settings")!!)
            .post(json.encodeToString(SettingsReport.serializer(), report).toRequestBody("application/json".toMediaType()))
            .build(),
    )

    private suspend inline fun <reified T> getJson(request: Request, limit: Long = 65_536): T = withContext(Dispatchers.IO) {
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw PcRefused("PC did not accept the request")
            json.decodeFromString<T>(response.body.readCapped(limit, "PC response").decodeToString())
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
            if (!response.isSuccessful) throw PcRefused("PC did not accept the request")
            response.body.readCapped(4_000_000, "Picture")
        }
    }

    /** The whole body, refused before it is read in full if it is bigger than [limit] bytes. */
    private fun okhttp3.ResponseBody.readCapped(limit: Long, what: String): ByteArray {
        if (contentLength() > limit) throw IOException("$what is too large")
        val source = source()
        source.request(limit + 1)
        if (source.buffer.size > limit) throw IOException("$what is too large")
        return source.buffer.readByteArray()
    }

    /** The PC's sound as endless PCM. It sends something at least twice a second, so a longer gap means it has gone. */
    fun audio(): Call = http.newBuilder().callTimeout(0, TimeUnit.SECONDS).readTimeout(3, TimeUnit.SECONDS).build()
        .newCall(authorized(pairing.url.resolve("v1/audio")!!).get().build())

    suspend fun send(action: PcMediaAction) = withContext(Dispatchers.IO) {
        http.newCall(request(action).post(ByteArray(0).toRequestBody()).build()).execute().use {
            if (!it.isSuccessful) throw PcRefused("The player did not accept the command")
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
