package com.homedeck.glucose

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

class LibreLinkUpClientTest {
    private lateinit var server: MockWebServer
    private var requestedRegion: String? = null

    private val creds = LibreLinkUpCredentials("follower@example.test", "not-a-real-password")
    private val fixtureAccountId = "666ff6ccaa5b3c07feaa3a95d3a4bd2c46ac9e9abdb09ca9133528d3dc1e8952"

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun client() = LibreLinkUpClient(
        baseUrl = server.url("/").toString().trimEnd('/'),
        regionBaseUrl = { region ->
            requestedRegion = region
            server.url("/").toString().trimEnd('/')
        },
    )

    private fun fixture(name: String): String =
        javaClass.getResource("/librelinkup/$name")!!.readText()

    private fun respond(name: String) = MockResponse().setBody(fixture(name))

    @Test
    fun loginReturnsTokenAndHashedAccountId() = runBlocking {
        server.enqueue(respond("login_ok.json"))

        val session = client().login(creds)

        assertEquals("fixture-token-abc", session.token)
        assertEquals(fixtureAccountId, session.accountId)
        assertEquals(1893456000_000L, session.expiresAtMillis)

        val request = server.takeRequest()
        assertEquals("/llu/auth/login", request.path)
        assertEquals("llu.android", request.getHeader("product"))
        assertEquals("4.16.0", request.getHeader("version"))
        assertTrue(request.getHeader("Content-Type")!!.startsWith("application/json"))
    }

    @Test
    fun loginFollowsRegionRedirect() = runBlocking {
        server.enqueue(respond("login_redirect.json"))
        server.enqueue(respond("login_ok.json"))

        val session = client().login(creds)

        assertEquals("eu", requestedRegion)
        assertEquals("fixture-token-abc", session.token)
        assertEquals(2, server.requestCount)
        assertEquals("/llu/auth/login", server.takeRequest().path)
        assertEquals("/llu/auth/login", server.takeRequest().path)
    }

    @Test
    fun repeatedRedirectIsRejected() {
        server.enqueue(respond("login_redirect.json"))
        server.enqueue(respond("login_redirect.json"))

        assertThrows(LibreLinkUpException.UnexpectedResponse::class.java) {
            runBlocking { client().login(creds) }
        }
    }

    @Test
    fun redirectRequiresARegionLabelBeforeRelayingCredentials() {
        server.enqueue(MockResponse().setBody(
            """{"status":0,"data":{"redirect":true,"region":"eu.example.test/path"}}""",
        ))
        assertThrows(LibreLinkUpException.UnexpectedResponse::class.java) {
            runBlocking { client().login(creds) }
        }
        assertEquals(1, server.requestCount)
        assertEquals(null, requestedRegion)
    }

    @Test
    fun loginStatus2IsInvalidCredentials() {
        server.enqueue(respond("error_status2.json"))

        assertThrows(LibreLinkUpException.InvalidCredentials::class.java) {
            runBlocking { client().login(creds) }
        }
    }

    @Test
    fun loginHttp401IsInvalidCredentials() {
        server.enqueue(MockResponse().setResponseCode(401))

        assertThrows(LibreLinkUpException.InvalidCredentials::class.java) {
            runBlocking { client().login(creds) }
        }
    }

    @Test
    fun graphParsesReadingsWithTrendsAndUtcTimestamps() = runBlocking {
        server.enqueue(respond("login_ok.json"))
        server.enqueue(respond("graph.json"))
        val client = client()
        val session = client.login(creds)

        val readings = client.graph(session, "fixture-patient-1")

        // 3 graph points; the 9:30 connection measurement is a duplicate timestamp (deduped by the DB).
        assertEquals(4, readings.size)
        val nine = parseFactoryTimestamp("12/5/2026 9:00:00 AM")
        assertEquals(nine, readings[0].timestampMillis)
        assertEquals(98.0, readings[0].mgdl, 0.0)
        assertNull(readings[0].trend)
        assertEquals(Trend.STABLE, readings[1].trend)
        assertEquals(Trend.RISING, readings[2].trend)

        server.takeRequest() // login
        val request = server.takeRequest()
        assertEquals("/llu/connections/fixture-patient-1/graph", request.path)
        assertEquals("Bearer fixture-token-abc", request.getHeader("Authorization"))
        assertEquals(fixtureAccountId, request.getHeader("Account-Id"))
    }

    @Test
    fun graphHttp401IsSessionExpired() {
        server.enqueue(respond("login_ok.json"))
        server.enqueue(MockResponse().setResponseCode(401))

        assertThrows(LibreLinkUpException.SessionExpired::class.java) {
            runBlocking {
                val client = client()
                client.graph(client.login(creds), "fixture-patient-1")
            }
        }
    }

    @Test
    fun graphStatus2IsSessionExpired() {
        server.enqueue(respond("login_ok.json"))
        server.enqueue(respond("error_status2.json"))

        assertThrows(LibreLinkUpException.SessionExpired::class.java) {
            runBlocking {
                val client = client()
                client.graph(client.login(creds), "fixture-patient-1")
            }
        }
    }

    @Test
    fun http429CarriesRetryAfter() {
        server.enqueue(respond("login_ok.json"))
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "120"))

        val e = assertThrows(LibreLinkUpException.RateLimited::class.java) {
            runBlocking {
                val client = client()
                client.graph(client.login(creds), "fixture-patient-1")
            }
        }
        assertEquals(120L, e.retryAfterSeconds)
    }

    @Test
    fun rateLimitEnvelopeHonorsTheLongerLockout() {
        server.enqueue(respond("login_ok.json"))
        server.enqueue(MockResponse().setHeader("Retry-After", "60").setBody(
            """{"status":429,"data":{"code":60,"data":{"lockout":300},"message":"locked"}}""",
        ))
        val error = assertThrows(LibreLinkUpException.RateLimited::class.java) {
            runBlocking {
                val client = client()
                client.graph(client.login(creds), "fixture-patient-1")
            }
        }
        assertEquals(300L, error.retryAfterSeconds)
    }

    @Test
    fun patientIdsListsConnections() = runBlocking {
        server.enqueue(respond("login_ok.json"))
        server.enqueue(respond("connections.json"))
        val client = client()

        val ids = client.connections(client.login(creds)).map { it.patientId }

        assertEquals(listOf("fixture-patient-1"), ids)
    }

    @Test
    fun factoryTimestampIsUtc() {
        assertEquals(
            java.time.Instant.parse("2026-12-05T09:30:00Z").toEpochMilli(),
            parseFactoryTimestamp("12/5/2026 9:30:00 AM"),
        )
        assertEquals(
            java.time.Instant.parse("2026-03-15T14:04:05Z").toEpochMilli(),
            parseFactoryTimestamp("3/15/2026 2:04:05 PM"),
        )
        assertEquals(
            java.time.Instant.parse("2026-01-01T00:05:00Z").toEpochMilli(),
            parseFactoryTimestamp("1/1/2026 12:05:00 AM"),
        )
    }

    @Test
    fun loginStatus4IsTermsNotAccepted() {
        server.enqueue(MockResponse().setBody("""{"status":4,"error":{"message":"terms"}}"""))

        assertThrows(LibreLinkUpException.TermsNotAccepted::class.java) {
            runBlocking { client().login(creds) }
        }
    }

    @Test
    fun connectionsKeepIdsSensorAndLatestAndSkipMissingIds() = runBlocking {
        server.enqueue(respond("login_ok.json"))
        server.enqueue(respond("connections_multi.json"))
        val client = client()

        val connections = client.connections(client.login(creds))

        assertEquals(listOf("fixture-patient-1", "fixture-patient-2"), connections.map { it.patientId })
        assertEquals("FIXTURE-SN-0001", connections[0].sensor?.serialNumber)
        assertEquals(1765000000_000L, connections[0].sensor?.activatedAtMillis)
        assertEquals(104.0, connections[0].latest!!.mgdl, 0.0)
        assertNull(connections[1].sensor?.serialNumber)
        assertNull(connections[1].latest)
    }

    @Test
    fun chooseConnectionUsesPreferredPatientOrFirst() {
        val connections = listOf(
            LibreLinkUpConnection("fixture-patient-1", null, null),
            LibreLinkUpConnection("fixture-patient-2", null, null),
        )

        assertEquals("fixture-patient-1", chooseConnection(connections)?.patientId)
        assertEquals("fixture-patient-2", chooseConnection(connections, "fixture-patient-2")?.patientId)
        // A saved id that is no longer listed must not silently show someone else's readings.
        assertNull(chooseConnection(connections, "fixture-gone"))
        assertNull(chooseConnection(emptyList()))
    }

    @Test
    fun graphSkipsMalformedPointsInsteadOfFailing() = runBlocking {
        server.enqueue(respond("login_ok.json"))
        server.enqueue(respond("graph_partial.json"))
        val client = client()

        val readings = client.graph(client.login(creds), "fixture-patient-1")

        assertEquals(2, readings.size)
        assertEquals(98.0, readings[0].mgdl, 0.0)
        assertEquals(Trend.FALLING, readings[1].trend)
    }

    @Test
    fun missingDataEnvelopeIsUnexpectedResponse() {
        server.enqueue(respond("login_ok.json"))
        server.enqueue(respond("no_data.json"))

        assertThrows(LibreLinkUpException.UnexpectedResponse::class.java) {
            runBlocking {
                val client = client()
                client.graph(client.login(creds), "fixture-patient-1")
            }
        }
    }

    @Test
    fun nonJsonBodyIsUnexpectedResponse() {
        server.enqueue(MockResponse().setBody("<html>maintenance</html>"))

        assertThrows(LibreLinkUpException.UnexpectedResponse::class.java) {
            runBlocking { client().login(creds) }
        }
    }

    @Test
    fun retryAfterAcceptsHttpDate() {
        assertEquals(0L, retryAfterSeconds("Wed, 21 Oct 2015 07:28:00 GMT"))
        val future = DateTimeFormatter.RFC_1123_DATE_TIME.format(
            ZonedDateTime.now(ZoneOffset.UTC).plusSeconds(300),
        )
        val seconds = retryAfterSeconds(future)!!
        assertTrue("was $seconds", seconds in 290L..300L)
        assertNull(retryAfterSeconds("soon"))
        assertNull(retryAfterSeconds(null))
    }

    @Test
    fun trendArrowsMapToTrendOrNull() {
        assertEquals(Trend.FALLING_QUICKLY, Trend.fromArrow(1))
        assertEquals(Trend.FALLING, Trend.fromArrow(2))
        assertEquals(Trend.STABLE, Trend.fromArrow(3))
        assertEquals(Trend.RISING, Trend.fromArrow(4))
        assertEquals(Trend.RISING_QUICKLY, Trend.fromArrow(5))
        assertNull(Trend.fromArrow(null))
        assertNull(Trend.fromArrow(0))
        assertNull(Trend.fromArrow(9))
    }
}
