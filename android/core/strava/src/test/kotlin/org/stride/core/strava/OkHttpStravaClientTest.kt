package org.stride.core.strava

import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.stride.core.common.StrideResult
import org.stride.core.model.DataSource
import org.stride.core.shared.strava.StravaApi
import org.stride.core.shared.strava.StravaImport
import org.stride.core.shared.strava.StravaTokens

/** The Strava calls against a fake Strava server (MockWebServer): offline, no secrets (INTEG-016). */
class OkHttpStravaClientTest {
    private lateinit var server: MockWebServer
    private val requests = CopyOnWriteArrayList<RecordedRequest>()

    /** path -> queue of responses; the last one repeats. */
    private val routes = mutableMapOf<String, ArrayDeque<MockResponse>>()

    private fun route(path: String, vararg responses: MockResponse) {
        routes[path] = ArrayDeque(responses.toList())
    }

    private fun ok(body: String) = MockResponse.Builder().code(200).body(body).build()

    private fun code(c: Int) = MockResponse.Builder().code(c).body("""{"message":"error","errors":[]}""").build()

    private fun run(id: Long, start: String) =
        """{"id":$id,"name":"Run $id","sport_type":"Run","start_date":"$start","distance":5000,"moving_time":1500,"elapsed_time":1600}"""

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                val path = request.url.encodedPath
                val queue = routes[path] ?: return code(404)
                return if (queue.size > 1) queue.removeFirst() else queue.first()
            }
        }
        server.start()
    }

    @After
    fun tearDown() = server.close()

    private fun TestScope.client() = OkHttpStravaClient(
        OkHttpClient(),
        StandardTestDispatcher(testScheduler),
        StravaConfig(
            apiBase = server.url("/api/v3").toString(),
            tokenUrl = server.url("/oauth/token").toString(),
            deauthorizeUrl = server.url("/oauth/deauthorize").toString()
        )
    )

    @Test
    fun theCodeIsExchangedWithTheRunnersOwnApp() = runTest {
        route("/oauth/token", ok("""{"access_token":"acc","refresh_token":"ref","expires_at":1800000000,"athlete":{"firstname":"Ana"}}"""))
        val result = client().exchangeCode("123", "s3cret", "the-code")
        assertEquals(StrideResult.Ok(StravaTokens("acc", "ref", 1_800_000_000, "Ana")), result)
        val request = requests.single()
        assertEquals("POST", request.method)
        assertEquals("client_id=123&client_secret=s3cret&code=the-code&grant_type=authorization_code", request.body?.utf8())
        assertNull(request.headers["Authorization"])
    }

    @Test
    fun aRefreshKeepsTheNameAndAWrongSecretIsUnauthorized() = runTest {
        route("/oauth/token", ok("""{"access_token":"a2","refresh_token":"r2","expires_at":5}"""), code(400))
        val c = client()
        assertEquals(StrideResult.Ok(StravaTokens("a2", "r2", 5, "Ana")), c.refresh("1", "s", "r1", "Ana"))
        assertEquals("client_id=1&client_secret=s&refresh_token=r1&grant_type=refresh_token", requests.single().body?.utf8())
        assertEquals(StrideResult.Err(StravaError.Unauthorized), c.refresh("1", "wrong", "r1", null))
    }

    @Test
    fun anUnreadableTokenAnswerIsAParseError() = runTest {
        route("/oauth/token", ok("""{"message":"ok?"}"""))
        assertIs<StravaError.Parse>((client().exchangeCode("1", "s", "c") as StrideResult.Err).error)
    }

    @Test
    fun deauthorizeRevokesTheGrant() = runTest {
        route("/oauth/deauthorize", ok("""{"access_token":"acc"}"""))
        assertEquals(StrideResult.Ok(Unit), client().deauthorize("acc"))
        assertEquals("access_token=acc", requests.single().body?.utf8())
    }

    @Test
    fun activitiesArePagedWithTheBearerTokenAndSortedOldestFirst() = runTest {
        val full = (1..StravaApi.PAGE_SIZE).joinToString(",", "[", "]") { run(1_000L + it, "2026-12-01T07:00:00Z") }
        route(
            "/api/v3/athlete/activities",
            ok(full),
            ok("[${run(5, "2026-12-03T07:00:00Z")},${run(4, "2026-12-02T07:00:00Z")},{\"id\":\"broken\"}]")
        )
        val result = client().activities("acc", 1_796_000_000)
        val list = assertIs<StrideResult.Ok<List<org.stride.core.model.Activity>>>(result).value
        assertEquals(StravaApi.PAGE_SIZE + 2, list.size)
        assertEquals(listOf(StravaImport.activityId(4), StravaImport.activityId(5)), list.takeLast(2).map { it.id })
        assertTrue(list.all { it.source == DataSource.STRAVA })
        assertEquals(2, requests.size)
        requests.forEach { assertEquals("Bearer acc", it.headers["Authorization"]) }
        assertEquals("1796000000", requests[0].url.queryParameter("after"))
        assertEquals(listOf("1", "2"), requests.map { it.url.queryParameter("page") })
        assertEquals("100", requests[0].url.queryParameter("per_page"))
    }

    @Test
    fun errorsAreTyped() = runTest {
        val c = client()
        route("/api/v3/athlete/activities", code(401), code(429), code(500), ok("{not a list"))
        assertEquals(StrideResult.Err(StravaError.Unauthorized), c.activities("acc", 0))
        assertEquals(StrideResult.Err(StravaError.RateLimited), c.activities("acc", 0))
        assertEquals(StrideResult.Err(StravaError.Http(500)), c.activities("acc", 0))
        assertIs<StravaError.Parse>((c.activities("acc", 0) as StrideResult.Err).error)
        server.close()
        assertIs<StravaError.Network>((c.activities("acc", 0) as StrideResult.Err).error)
    }

    @Test
    fun streamsAreReadForAStravaRunAndNoneForAManualOne() = runTest {
        val strava = StravaImport.activityPage("[${run(77, "2026-12-03T07:00:00Z")}]").activities.single()
        route("/api/v3/activities/77/streams", ok("""{"time":{"data":[0,1,2]},"heartrate":{"data":[100,110,120]}}"""), code(404))
        val c = client()
        val streams = assertNotNull((c.streams("acc", strava) as StrideResult.Ok).value)
        assertEquals(strava.id, streams.activityId)
        assertEquals(listOf(100.0, 110.0, 120.0), streams.heartRate!!.toList())
        val request = requests.single()
        assertEquals("time,distance,heartrate,velocity_smooth,altitude,cadence", request.url.queryParameter("keys"))
        assertEquals("true", request.url.queryParameter("key_by_type"))
        assertEquals(StrideResult.Ok(null), c.streams("acc", strava))
        // Not a Strava activity: nothing is asked.
        assertEquals(StrideResult.Ok(null), c.streams("acc", strava.copy(id = 5)))
        assertEquals(2, requests.size)
    }

    @Test
    fun nothingSecretIsInAnError() = runTest {
        route("/oauth/token", code(400))
        val error = (client().exchangeCode("1", "very-secret-value", "code-xyz") as StrideResult.Err).error
        assertFalse("very-secret-value" in error.toString() || "code-xyz" in error.toString())
    }
}
