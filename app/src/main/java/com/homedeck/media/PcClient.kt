package com.homedeck.media

import com.homedeck.link.PinningTrustManager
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
private class PcError(val error: String = "")

internal enum class PcMediaAction(val path: String) {
    Previous("previous"), Toggle("toggle"), Next("next"),
    VolumeDown("volume-down"), Mute("mute"), VolumeUp("volume-up"),
}

internal const val LEVEL_BARS = 24

internal class PcClient(private val pairing: PcPairing, door: PcDoor = PcDoor.shared) {
    private val json = Json { ignoreUnknownKeys = true }
    private val http = OkHttpClient.Builder()
        .pinnedTo(PinningTrustManager(pairing.fingerprint))
        .through(door)
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(4, TimeUnit.SECONDS)
        .build()
    private val screenStreamHttp by lazy {
        http.newBuilder().callTimeout(0, TimeUnit.SECONDS).readTimeout(4, TimeUnit.SECONDS).build()
    }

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

    suspend fun night(): NightView = getJson(authorized(pairing.url.resolve("v1/night")!!).get().build())

    /** Does yes, no or cancel, and returns the plan as it is after. */
    suspend fun night(action: String): NightView = getJson(authorized(pairing.url.resolve("v1/night/$action")!!).post(ByteArray(0).toRequestBody()).build())

    suspend fun proposeNight(at: Long): NightView =
        getJson(authorized(pairing.url.resolve("v1/night")!!).post("""{"at":$at}""".toRequestBody("application/json".toMediaType())).build())

    /** Opens the calendar's own page for it on the PC, filled in. */
    suspend fun nightCalendar(calendar: String) = run("v1/night/calendar", calendar, "The PC could not open it.")

    /** Messages that came after [rev]. [room]: the page is open here, which the others are told. */
    suspend fun nerdoChat(rev: Long, room: Boolean): NerdoChatView =
        getJson(authorized(pairing.url.resolve("v1/nerdochat/${if (room) "room/" else ""}$rev")!!).get().build(), limit = 1_000_000)

    suspend fun sendNerdoChat(colour: Int, png: String) = withContext(Dispatchers.IO) {
        val body = """{"colour":$colour,"png":"$png"}""".toRequestBody("application/json".toMediaType())
        http.newCall(authorized(pairing.url.resolve("v1/nerdochat")!!).post(body).build()).execute().use {
            if (!it.isSuccessful) throw PcRefused("The PC could not send it.")
        }
    }

    suspend fun nerdoChatLeave() = run("v1/nerdochat", "leave", "")

    suspend fun press(id: String) = run("v1/buttons", id, "The PC could not run that button.")

    private suspend fun run(path: String, id: String, failed: String) = withContext(Dispatchers.IO) {
        val url = pairing.url.newBuilder().addPathSegments(path).addPathSegment(id).build()
        http.newCall(authorized(url).post(ByteArray(0).toRequestBody()).build()).execute().use {
            if (it.isSuccessful) return@use
            throw PcRefused(reason(it) ?: failed)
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

    /** The picture for behind the clock, or null when the PC has none. */
    suspend fun wallpaper(): ByteArray? = image(authorized(pairing.url.resolve("v1/wallpaper")!!).get().build())

    /** A persistent H.264 connection, canceled when the Show stops looking. */
    fun screenVideo(): Call =
        screenStreamHttp.newCall(authorized(pairing.url.resolve("v1/screen/video")!!).get().build())

    /** The PC's screen once it differs from picture [after], and its number; null when it stayed the same for a second. */
    suspend fun screen(after: Long): Pair<Long, ByteArray>? = withContext(Dispatchers.IO) {
        http.newCall(authorized(pairing.url.resolve("v1/screen/$after")!!).get().build()).execute().use { response ->
            if (response.code == 204) return@use null
            if (!response.isSuccessful) throw PcRefused(reason(response) ?: "Your PC isn't sharing its screen.")
            val body = okio.Buffer().write(response.body.readCapped(4_000_000, "Picture"))
            body.readLong() to body.readByteArray()
        }
    }

    suspend fun touchScreen(touch: ScreenTouch) = withContext(Dispatchers.IO) {
        val body = json.encodeToString(ScreenTouch.serializer(), touch).toRequestBody("application/json".toMediaType())
        http.newCall(authorized(pairing.url.resolve("v1/screen/touch")!!).post(body).build()).execute().close()
    }

    /** What the PC said went wrong, if it did. */
    private fun reason(response: okhttp3.Response): String? =
        runCatching { json.decodeFromString<PcError>(response.peekBody(1_024).string()).error }.getOrNull()?.take(120)?.ifBlank { null }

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

    /** How loud the PC's sound is from bass to treble: [LEVEL_BARS] bytes at a time, without end. */
    fun levels(): Call = screenStreamHttp.newCall(authorized(pairing.url.resolve("v1/media/levels")!!).get().build())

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
