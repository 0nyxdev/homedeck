package com.homedeck.glucose

import android.app.Application
import android.content.Context
import androidx.test.runner.AndroidJUnitRunner
import com.homedeck.HomeDeckApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import java.net.InetAddress
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

class MockLibreLinkUpRunner : AndroidJUnitRunner() {
    override fun newApplication(cl: ClassLoader, className: String, context: Context): Application =
        super.newApplication(cl, MockLibreLinkUpApp::class.java.name, context)
}

class MockLibreLinkUpApp : HomeDeckApp() {
    internal val mock by lazy { runBlocking(Dispatchers.IO) { LibreLinkUpMock() } }

    internal override fun createLibreLinkUpClient() = mock.client
}

/** Models the follower-facing contract. It binds only to loopback and requires TLS. */
internal class LibreLinkUpMock : AutoCloseable {
    companion object {
        const val EMAIL = "follower@example.test"
        const val PASSWORD = "fixture-password"
        const val PATIENT = "fixture-patient-1"
        private const val USER_ID = "11111111-2222-3333-4444-555555555555"
        private const val ACCOUNT_ID = "666ff6ccaa5b3c07feaa3a95d3a4bd2c46ac9e9abdb09ca9133528d3dc1e8952"
    }

    data class Event(val region: String, val path: String, val status: Int, val elapsed: Long)

    enum class GraphMode { READING, UNAVAILABLE, RATE_LIMITED }

    data class Sample(val value: Int, val trend: Int, val observedAt: Instant) {
        private fun at(time: Instant): String = DateTimeFormatter
            .ofPattern("M/d/yyyy h:mm:ss a", Locale.US).withZone(ZoneOffset.UTC).format(time)

        fun json(time: Instant = observedAt, mgdl: Int = value, arrow: Int = trend): String =
            """{"FactoryTimestamp":"${at(time)}","Timestamp":"${at(time.minusSeconds(3600))}","ValueInMgPerDl":$mgdl,"Value":${mgdl / 18.0},"GlucoseUnits":0,"TrendArrow":$arrow}"""
    }

    @Volatile var termsAccepted = false
    @Volatile var invitationAccepted = false
    @Volatile var mode = GraphMode.READING
    @Volatile var sample = Sample(112, 3, Instant.now())
    @Volatile private var token = ""
    private var ticketNumber = 0
    val events = CopyOnWriteArrayList<Event>()

    private val certificate = HeldCertificate.Builder().commonName("localhost")
        .addSubjectAlternativeName("localhost").build()
    private val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
    private val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
    private val global = server("global")
    private val regional = server("eu2")

    val client = LibreLinkUpClient(
        http = OkHttpClient.Builder()
            .sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager)
            .followRedirects(false)
            .build(),
        baseUrl = "https://localhost:${global.port}",
        regionBaseUrl = { region ->
            check(region == "eu2") { "Unexpected mock region" }
            "https://localhost:${regional.port}"
        },
    )

    fun expireSession() {
        token = ""
    }

    private fun server(region: String) = MockWebServer().apply {
        useHttps(serverTls.sslSocketFactory(), false)
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = respond(region, request)
        }
        start(InetAddress.getByName("127.0.0.1"), 0)
    }

    @Synchronized
    private fun respond(region: String, request: RecordedRequest): MockResponse {
        val path = request.path.orEmpty()
        fun reply(status: Int, body: String, http: Int = 200) = MockResponse()
            .setResponseCode(http)
            .setHeader("Content-Type", "application/json")
            .setBody(body)
            .also { events += Event(region, path, status, android.os.SystemClock.elapsedRealtime()) }

        if (request.getHeader("product") != "llu.android" || request.getHeader("version") != "4.16.0") {
            return reply(400, "{}", 400)
        }
        if (path == "/llu/auth/login" && request.method == "POST") {
            val login = runCatching { Json.parseToJsonElement(request.body.readUtf8()).jsonObject }.getOrNull()
            if (request.getHeader("Content-Type")?.startsWith("application/json") != true ||
                login?.get("email")?.jsonPrimitive?.content != EMAIL ||
                login["password"]?.jsonPrimitive?.content != PASSWORD
            ) return reply(2, """{"status":2}""")
            if (region == "global") {
                return reply(0, """{"status":0,"data":{"redirect":true,"region":"eu2"}}""")
            }
            if (!termsAccepted) return reply(4, """{"status":4,"data":{"step":"tou"}}""")
            token = "fixture-ticket-${++ticketNumber}"
            val expires = Instant.now().plusSeconds(3600).epochSecond
            return reply(0, """{"status":0,"data":{"user":{"id":"$USER_ID","country":"GB","region":"eu2"},"authTicket":{"token":"$token","expires":$expires}}}""")
        }
        if (region != "eu2" || request.method != "GET") return reply(404, "{}", 404)
        if (token.isEmpty() || request.getHeader("Authorization") != "Bearer $token" ||
            request.getHeader("Account-Id") != ACCOUNT_ID
        ) return reply(401, "{}", 401)

        val current = sample
        return when (path) {
            "/llu/connections" -> reply(0, if (invitationAccepted) {
                """{"status":0,"data":[{"patientId":"$PATIENT","glucoseMeasurement":${current.json()}}]}"""
            } else """{"status":0,"data":[]}""")
            "/llu/connections/$PATIENT/graph" -> when {
                !invitationAccepted -> reply(403, "{}", 403)
                mode == GraphMode.UNAVAILABLE -> reply(503, "{}", 503)
                mode == GraphMode.RATE_LIMITED -> reply(429, """{"status":429,"data":{"code":60,"data":{"failures":3,"interval":60,"lockout":8},"message":"locked"}}""")
                else -> reply(0, """{"status":0,"data":{"connection":{"patientId":"$PATIENT","glucoseMeasurement":${current.json()}},"graphData":[${current.json(current.observedAt.minusSeconds(300), 110, 3)},${current.json(current.observedAt, 111, 3)}]}}""")
            }
            else -> reply(404, "{}", 404)
        }
    }

    override fun close() {
        global.shutdown()
        regional.shutdown()
    }
}