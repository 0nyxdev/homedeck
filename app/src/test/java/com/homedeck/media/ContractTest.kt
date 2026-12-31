package com.homedeck.media

import com.homedeck.home.HomeEntity
import com.homedeck.settings.RemoteField
import com.homedeck.settings.RemoteOption
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/** The messages in contract/, sent and read by the real [PcClient]. The companion's tests check the same files from its side. */
class ContractTest {
    private fun sample(name: String) = File("../contract/$name.json").readText()

    /** What [ask] makes of [name] as the PC's answer, and the request it sent. */
    private fun <T> answer(name: String, ask: suspend (PcClient) -> T): Pair<T, String> {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(certificate.certificate.encoded).joinToString("") { "%02x".format(it) }
        return MockWebServer().use { pc ->
            pc.useHttps(HandshakeCertificates.Builder().heldCertificate(certificate).build().sslSocketFactory(), false)
            pc.enqueue(MockResponse().setBody(sample(name)))
            pc.start()
            val got = runBlocking { ask(PcClient(PcPairing.parse("https://localhost:${pc.port}/|$fingerprint|${"d".repeat(64)}")!!)) }
            got to pc.takeRequest().body.readUtf8()
        }
    }

    @Test
    fun readsWhatThePcIsPlaying() = assertEquals(
        PcPlayback(true, "Spotify", "Song", "Band", true, true, true, true, "a1", muted = true, hideCard = true),
        answer("media") { it.playback() }.first,
    )

    @Test
    fun readsButtonsAndGames() {
        assertEquals(
            listOf(PcButton("mic", "Microphone", "#3a3a3c", "Microphone", "ab12", active = true, half = true), PcButton("b1", "Notes", "#0a84ff", "App")),
            answer("buttons") { it.buttons() }.first,
        )
        assertEquals(PcGames(true, listOf(PcGame("steam-20", "Game", "Steam", true))), answer("games") { it.games() }.first)
    }

    @Test
    fun readsTheWheel() = assertEquals(
        WheelView(
            "p1", true, listOf(WheelSeat("p1", "Ann", here = true, online = true)), listOf(WheelSlice("g1", "Game")),
            WheelRound("3-p1", 1_200, listOf("p1"), "p1", true, 1, .25f, mapOf("p1" to true), 30_000, true, 400, "installed"),
        ),
        answer("wheel") { it.wheel() }.first,
    )

    @Test
    fun reportsSettingsAndReadsTheEdits() {
        val report = SettingsReport(
            listOf(RemoteField("nightBrightness", "Screen", "Night brightness", "number", "5", "%", listOf(RemoteOption("5", "Five")), 1, 100)),
            applied = 7,
            error = "Need urgent low < low < high",
            status = ShowStatus("5.2", "mmol/L", "→", "ok", true, "Muted until 07:00", "Alarms on", 40, 12.5f, "Signed in"),
            haEntities = HaEntities(3, listOf(HomeEntity("light.desk", "Desk")), "Home Assistant can't be reached"),
        )
        val (edits, sent) = answer("settings-edits") { it.syncSettings(report) }
        assertEquals(Json.parseToJsonElement(sample("settings-report")), Json.parseToJsonElement(sent))
        assertEquals(
            SettingsEdits(8, mapOf("nightBrightness" to "10"), true, "LOW", 50, "low.mp3", true, HaCode("c", "http://localhost", "http://ha.example.test:8123"), 3, listOf("02:00:5e:10:00:ff"), "ab12"),
            edits,
        )
    }

    /** The two are updated separately: what an older one leaves out must read as nothing new. */
    @Test
    fun olderCompanionsStillWork() {
        val lenient = Json { ignoreUnknownKeys = true }
        assertEquals(PcPlayback(), lenient.decodeFromString<PcPlayback>("{}"))
        assertEquals(SettingsEdits(), lenient.decodeFromString<SettingsEdits>("""{"id":0,"edits":{}}"""))
        assertEquals(WheelView("p1"), lenient.decodeFromString<WheelView>("""{"me":"p1","round":null,"new":1}"""))
    }
}
