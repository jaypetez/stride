package org.stride.core.data

import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineDispatcher
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.stride.core.strava.OkHttpStravaClient
import org.stride.core.strava.StravaConfig

/**
 * A fake Strava server (INTEG-016) on MockWebServer: the token, deauthorize, activity list and streams endpoints, with
 * the real OkHttp client in front. Offline; no secrets.
 */
class FakeStravaServer : AutoCloseable {
    private val server = MockWebServer()
    val requests = CopyOnWriteArrayList<RecordedRequest>()

    /** The activity list as Strava's JSON objects; the `after` query is honoured. */
    val activities = mutableListOf<StravaRun>()

    /** Streams bodies by Strava id; others answer 404. */
    val streams = mutableMapOf<Long, String>()

    /** The next token answers; empty gives a fresh pair each time. */
    val tokenCodes = ArrayDeque<Int>()
    var tokenCount = 0
    var listCode = 200
    var deauthorizeCode = 200

    data class StravaRun(val id: Long, val startEpochSec: Long, val distanceM: Double = 10_000.0, val sport: String = "Run") {
        fun json(): String {
            val start = java.time.Instant.ofEpochSecond(startEpochSec).toString()
            return """{"id":$id,"name":"Strava $id","sport_type":"$sport","start_date":"$start","start_date_local":"$start",""" +
                """"timezone":"(GMT+00:00) UTC","distance":$distanceM,"moving_time":3000,"elapsed_time":3100,""" +
                """"average_speed":3.33,"average_heartrate":150,"max_heartrate":170}"""
        }
    }

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                val path = request.url.encodedPath
                return when {
                    path == "/oauth/token" -> token()

                    path == "/oauth/deauthorize" -> MockResponse.Builder().code(deauthorizeCode).body("{}").build()

                    path == "/api/v3/athlete/activities" -> list(request)

                    path.startsWith("/api/v3/activities/") -> {
                        val id = path.removePrefix("/api/v3/activities/").substringBefore('/').toLong()
                        streams[id]?.let { ok(it) } ?: MockResponse.Builder().code(404).body("{}").build()
                    }

                    else -> MockResponse.Builder().code(404).build()
                }
            }
        }
        server.start()
    }

    private fun token(): MockResponse {
        val code = tokenCodes.removeFirstOrNull() ?: 200
        if (code != 200) return MockResponse.Builder().code(code).body("""{"message":"Bad Request"}""").build()
        tokenCount++
        return ok(
            """{"access_token":"access-$tokenCount","refresh_token":"refresh-$tokenCount","expires_at":$TOKEN_EXPIRY,""" +
                """"athlete":{"firstname":"Ana"}}"""
        )
    }

    private fun list(request: RecordedRequest): MockResponse {
        if (listCode != 200) return MockResponse.Builder().code(listCode).body("{}").build()
        val after = request.url.queryParameter("after")?.toLong() ?: 0
        val page = request.url.queryParameter("page")?.toInt() ?: 1
        val items = if (page == 1) activities.filter { it.startEpochSec > after } else emptyList()
        return ok(items.joinToString(",", "[", "]") { it.json() })
    }

    private fun ok(body: String) = MockResponse.Builder().code(200).body(body).build()

    fun client(io: CoroutineDispatcher) = OkHttpStravaClient(
        OkHttpClient(),
        io,
        StravaConfig(
            apiBase = server.url("/api/v3").toString(),
            tokenUrl = server.url("/oauth/token").toString(),
            deauthorizeUrl = server.url("/oauth/deauthorize").toString()
        )
    )

    fun requestsTo(path: String) = requests.filter { it.url.encodedPath == path }

    override fun close() = server.close()

    companion object {
        /** Far beyond the fake clock: no refresh unless a test asks for one. */
        const val TOKEN_EXPIRY = 4_000_000_000L
    }
}

/** Counts scheduling calls. */
class FakeStravaScheduling : org.stride.core.data.strava.StravaScheduling {
    var now = 0
    var periodic = 0
    var cancelled = 0

    override fun syncNow() {
        now++
    }

    override fun schedulePeriodic() {
        periodic++
    }

    override fun cancelAll() {
        cancelled++
    }
}
