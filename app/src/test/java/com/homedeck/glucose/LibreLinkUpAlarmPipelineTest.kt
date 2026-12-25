package com.homedeck.glucose

import com.homedeck.alarm.AlarmEvaluator
import com.homedeck.alarm.AlarmSettings
import com.homedeck.alarm.AlarmState
import com.homedeck.alarm.AlarmType
import com.homedeck.glucose.store.FakeGlucoseDao
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import com.homedeck.alarm.GlucoseReading as AlarmReading
import kotlinx.coroutines.flow.first

class LibreLinkUpAlarmPipelineTest {
    @Test
    fun cachedReadingGoesStaleDuringOutageThenReauthenticatesAndAlerts() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            var now = Instant.parse("2026-12-05T09:31:00Z").toEpochMilli()
            val dao = FakeGlucoseDao()
            val repo = GlucoseRepository(
                client = LibreLinkUpClient(baseUrl = server.url("/").toString().trimEnd('/')),
                dao = dao,
                credentials = { LibreLinkUpCredentials("follower@example.test", "synthetic-password") },
                clock = { now },
            )
            fun evaluate(previous: AlarmState = AlarmState()) = AlarmEvaluator.evaluate(
                repo.state.value.latest?.let { AlarmReading(it.timestampMillis, it.mgdl.toInt()) },
                now,
                AlarmSettings(),
                previous,
            )

            server.enqueue(fixture("login_ok.json"))
            server.enqueue(fixture("connections.json"))
            server.enqueue(fixture("graph.json"))
            repo.poll()
            val initial = repo.state.value
            assertEquals(104.0, initial.latest!!.mgdl, 0.0)
            assertNull(evaluate().sound)

            now = Instant.parse("2026-12-05T09:52:00Z").toEpochMilli()
            server.enqueue(MockResponse().setResponseCode(503))
            val failure = runCatching { repo.poll() }.exceptionOrNull()
            assertNotNull(failure)
            assertEquals(initial.latest, repo.state.value.latest)
            assertEquals(initial.lastSuccessMillis, repo.state.value.lastSuccessMillis)
            val stale = evaluate()
            assertEquals(AlarmType.STALE, stale.sound)

            server.enqueue(MockResponse().setResponseCode(401))
            server.enqueue(fixture("login_ok.json"))
            server.enqueue(fixture("connections.json"))
            val recoveredGraph = fixtureText("graph.json")
                .replace("9:30:00 AM", "9:51:00 AM")
                .replace("104.0", "52.0")
            server.enqueue(MockResponse().setBody(recoveredGraph))
            repo.poll()
            assertNull(repo.state.value.error)
            assertEquals(now, repo.state.value.lastSuccessMillis)
            assertEquals(AlarmType.URGENT_LOW, evaluate(stale.state).sound)
            assertEquals(4, dao.rows.size)

            val patientGraph = "/llu/connections/fixture-patient-1/graph"
            assertEquals(
                listOf("/llu/auth/login", "/llu/connections", patientGraph, patientGraph,
                    patientGraph, "/llu/auth/login", "/llu/connections", patientGraph),
                List(server.requestCount) { server.takeRequest().path },
            )
        }
    }

    @Test
    fun correctedMeasurementAndChangedFollowerReplaceLiveReading() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val now = Instant.parse("2026-12-05T09:31:00Z").toEpochMilli()
            var selected = "fixture-patient-1"
            val repo = GlucoseRepository(
                client = LibreLinkUpClient(baseUrl = server.url("/").toString().trimEnd('/')),
                dao = FakeGlucoseDao(),
                credentials = { LibreLinkUpCredentials("follower@example.test", "synthetic-password") },
                preferredPatientId = { selected },
                clock = { now },
            )
            val graph = fixtureText("graph.json")
            server.enqueue(fixture("login_ok.json"))
            server.enqueue(fixture("connections_multi.json"))
            server.enqueue(fixture("graph.json"))
            repo.poll()

            val firstArrival = repo.state.value.lastNewReadingMillis
            server.enqueue(MockResponse().setBody(graph.replaceFirst("104.0", "52.0")))
            repo.poll()
            assertEquals(52.0, repo.state.value.latest!!.mgdl, 0.0)
            assertEquals(firstArrival, repo.state.value.lastNewReadingMillis)

            selected = "fixture-patient-2"
            server.enqueue(fixture("login_ok.json"))
            server.enqueue(fixture("connections_multi.json"))
            server.enqueue(MockResponse().setBody(graph
                .replace("fixture-patient-1", selected)
                .replace("9:30:00 AM", "9:29:00 AM")))
            repo.poll()
            assertEquals(selected, repo.state.value.latest!!.connectionId)
            assertEquals(selected, repo.state.value.previous!!.connectionId)
        }
    }

    @Test
    fun aBrokenDatabaseStillAlarmsOnAFetchedUrgentLow() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val now = Instant.parse("2026-12-05T09:31:00Z").toEpochMilli()
            val repo = GlucoseRepository(
                client = LibreLinkUpClient(baseUrl = server.url("/").toString().trimEnd('/')),
                dao = FakeGlucoseDao().apply { broken = true },
                credentials = { LibreLinkUpCredentials("follower@example.test", "synthetic-password") },
                clock = { now },
            )
            server.enqueue(fixture("login_ok.json"))
            server.enqueue(fixture("connections.json"))
            server.enqueue(MockResponse().setBody(fixtureText("graph.json").replace("104.0", "52.0")))
            repo.poll()
            assertNull(repo.state.value.failure)
            val latest = repo.state.value.latest!!
            val result = AlarmEvaluator.evaluate(AlarmReading(latest.timestampMillis, latest.mgdl.toInt()), now, AlarmSettings(), AlarmState())
            assertEquals(AlarmType.URGENT_LOW, result.sound)
            // Nor may it crash the app through the chart or Clear history.
            assertEquals(emptyList<GlucoseEntity>(), repo.history(0, now).first())
            assertFalse(repo.deleteAll())
        }
    }

    @Test
    fun someoneElsesOddReadingDoesNotStopThePoll() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val client = LibreLinkUpClient(baseUrl = server.url("/").toString().trimEnd('/'))
            server.enqueue(MockResponse().setBody("""{"status":0,"data":[{"patientId":"a","glucoseMeasurement":{"TrendArrow":"odd"}},{"patientId":"b"}]}"""))
            assertEquals(listOf("a", "b"), client.connections(LibreLinkUpSession("${server.url("")}".trimEnd('/'), "t", "id", Long.MAX_VALUE)).map { it.patientId })
        }
    }

    @Test
    fun clearingTheSelectedPersonGoesBackToTheFirstConnection() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val now = Instant.parse("2026-12-05T09:31:00Z").toEpochMilli()
            var selected: String? = "fixture-patient-2"
            val repo = GlucoseRepository(
                client = LibreLinkUpClient(baseUrl = server.url("/").toString().trimEnd('/')),
                dao = FakeGlucoseDao(),
                credentials = { LibreLinkUpCredentials("follower@example.test", "synthetic-password") },
                preferredPatientId = { selected },
                clock = { now },
            )
            for (person in listOf("fixture-patient-2", null)) {
                selected = person
                server.enqueue(fixture("login_ok.json"))
                server.enqueue(fixture("connections_multi.json"))
                server.enqueue(fixture("graph.json"))
                repo.poll()
                assertEquals(person ?: "fixture-patient-1", repo.state.value.latest!!.connectionId)
            }
        }
    }

    private fun fixture(name: String) = MockResponse().setBody(fixtureText(name))

    private fun fixtureText(name: String): String =
        requireNotNull(javaClass.getResource("/librelinkup/$name")).readText()
}
