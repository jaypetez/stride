package org.stride.core.data

import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.strava.StravaConnectResult
import org.stride.core.data.strava.StravaSettings
import org.stride.core.data.strava.StravaSyncer
import org.stride.core.database.entity.StravaSweptLoadEntity
import org.stride.core.shared.strava.StravaApi
import org.stride.core.shared.strava.StravaImport
import org.stride.core.shared.strava.StravaTokens

/** Connecting and disconnecting Strava (INTEG-016) against a fake Strava server: OAuth, revoke and deleting its data. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StravaControllerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val id = "123"
    private val secret = "fakefakefakefakefakefakefakefakefakefake"

    private class Env(
        val env: TestEnv,
        val server: FakeStravaServer,
        val scheduler: FakeStravaScheduling,
        val controller: StravaSettings,
        val syncer: StravaSyncer
    )

    private fun test(block: suspend TestScope.(Env) -> Unit) = runTest(UnconfinedTestDispatcher()) {
        val io = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, io, File(tmp.root, "env").apply { mkdirs() })
        FakeStravaServer().use { server ->
            val client = server.client(io)
            val scheduler = FakeStravaScheduling()
            val controller =
                StravaSettings(client, env.secrets, env.prefs, env.holder, scheduler, env.recomputer, env.progress, env.lock, env.clock, io)
            val syncer = StravaSyncer(
                client, env.holder, env.prefs, env.secrets, env.clock, env.recomputer, env.progress, env.adaptation, env.lock, io
            )
            block(Env(env, server, scheduler, controller, syncer))
        }
    }

    private fun stateOf(url: String) = url.substringAfter("state=").substringBefore('&')

    @Test
    fun connectingUsesTheRunnersOwnAppAndAReadOnlyScope() = test { e ->
        assertFalse(e.controller.saveApp("not-a-number", secret), "a bad id is refused")
        assertFalse(e.controller.saveApp(id, "short"))
        assertNull(e.controller.beginConnect(), "nothing to connect without an app")
        assertTrue(e.controller.saveApp(" $id ", secret))

        val url = assertNotNull(e.controller.beginConnect())
        assertTrue(url.startsWith(StravaApi.AUTHORIZE_URL))
        assertTrue("client_id=123" in url)
        assertTrue("redirect_uri=stride%3A%2F%2Flocalhost%2Fstrava" in url)
        assertTrue("scope=read%2Cactivity%3Aread_all" in url, url)
        assertFalse("write" in url, "read-only scopes only")
        val state = stateOf(url)
        assertEquals(32, state.length)

        // A forged redirect (wrong state) changes nothing.
        assertNull(e.controller.completeConnect("stride://localhost/strava?state=forged&code=c&scope=read,activity:read_all"))
        assertTrue(e.server.requestsTo("/oauth/token").isEmpty())

        val result = e.controller.completeConnect("stride://localhost/strava?state=$state&code=the-code&scope=read,activity:read_all")
        assertEquals(StravaConnectResult.CONNECTED, result)
        assertEquals(StravaConnectResult.CONNECTED, e.controller.lastResult.value)
        assertEquals(
            "client_id=123&client_secret=$secret&code=the-code&grant_type=authorization_code",
            e.server.requestsTo("/oauth/token").single().body?.utf8()
        )
        assertEquals(StravaTokens("access-1", "refresh-1", FakeStravaServer.TOKEN_EXPIRY), e.env.secrets.stravaTokens())
        assertEquals("Ana", e.env.prefs.current().stravaAthleteName)
        assertTrue(e.env.secrets.stravaConnection.first().connected)
        assertEquals(1, e.scheduler.now)
        assertEquals(1, e.scheduler.periodic)
        // The state is single use.
        assertNull(e.controller.completeConnect("stride://localhost/strava?state=$state&code=again&scope=read,activity:read_all"))
    }

    @Test
    fun aDeniedOrNarrowedConsentOrARejectedAppDoesNotConnect() = test { e ->
        e.controller.saveApp(id, secret)
        suspend fun redirect(query: String): StravaConnectResult? {
            val state = stateOf(e.controller.beginConnect()!!)
            return e.controller.completeConnect("stride://localhost/strava?state=$state&$query")
        }
        assertEquals(StravaConnectResult.DENIED, redirect("error=access_denied"))
        assertEquals(StravaConnectResult.MISSING_SCOPE, redirect("code=c&scope=read"))
        e.server.tokenCodes += 400
        assertEquals(StravaConnectResult.REJECTED, redirect("code=c&scope=read,activity:read_all"))
        assertNull(e.env.secrets.stravaTokens())
        assertEquals(0, e.scheduler.now)
    }

    @Test
    fun disconnectRevokesTheGrantAndDeletesEveryStravaRowAndLoad() = test { e ->
        e.controller.saveApp(id, secret)
        val state = stateOf(e.controller.beginConnect()!!)
        e.controller.completeConnect("stride://localhost/strava?state=$state&code=c&scope=read,activity:read_all")
        val now = e.env.clock.instant.epochSecond
        e.server.activities += FakeStravaServer.StravaRun(1, now - 86_400)
        e.server.activities += FakeStravaServer.StravaRun(2, now - 20 * 86_400)
        e.syncer.sync()
        assertNotNull(e.env.db.activityDao().get(StravaImport.activityId(1)))
        assertTrue(e.env.db.stravaDao().hasSweptLoads())
        assertTrue(e.env.db.metricsDao().allDailyLoads().any { it.load > 0 })

        e.controller.disconnect()

        assertEquals("access_token=access-1", e.server.requestsTo("/oauth/deauthorize").single().body?.utf8())
        assertNull(e.env.secrets.stravaTokens())
        assertNotNull(e.env.secrets.stravaApp(), "the app stays, to connect again")
        assertFalse(e.env.db.stravaDao().hasActivities())
        assertFalse(e.env.db.stravaDao().hasSweptLoads())
        assertTrue(e.env.db.metricsDao().allDailyLoads().all { it.load == 0.0 }, "no load computed from Strava is left")
        assertNull(e.env.prefs.current().stravaAthleteName)
        assertNull(e.env.prefs.stravaCursor())
        assertEquals(1, e.scheduler.cancelled)

        e.controller.forgetApp()
        assertNull(e.env.secrets.stravaApp())
    }

    @Test
    fun disconnectDeletesTheDataEvenWhenStravaCannotBeReached() = test { e ->
        e.env.secrets.saveStravaApp(org.stride.core.datastore.StravaApp(id, secret))
        e.env.secrets.saveStravaTokens(StravaTokens("a", "r", FakeStravaServer.TOKEN_EXPIRY))
        e.env.db.stravaDao().upsertSweptLoads(listOf(StravaSweptLoadEntity("2026-10-01", 50.0, 3_000.0, 10_000.0, "trimp")))
        e.server.deauthorizeCode = 500
        e.controller.disconnect()
        assertNull(e.env.secrets.stravaTokens())
        assertFalse(e.env.db.stravaDao().hasSweptLoads())
    }

    @Test
    fun openingTheAppSyncsWhenConnectedAndStale() = test { e ->
        e.controller.onAppOpened()
        assertEquals(0, e.scheduler.now, "not connected")
        e.env.secrets.saveStravaApp(org.stride.core.datastore.StravaApp(id, secret))
        e.env.secrets.saveStravaTokens(StravaTokens("a", "r", FakeStravaServer.TOKEN_EXPIRY))
        e.controller.onAppOpened()
        assertEquals(1, e.scheduler.now)
        e.env.prefs.setStravaSynced(e.env.clock.instant.epochSecond, null)
        e.controller.onAppOpened()
        assertEquals(1, e.scheduler.now, "synced moments ago")
    }
}
