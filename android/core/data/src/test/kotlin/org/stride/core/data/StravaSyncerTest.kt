package org.stride.core.data

import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.strava.StravaFailure
import org.stride.core.data.strava.StravaSyncOutcome
import org.stride.core.data.strava.StravaSyncer
import org.stride.core.data.strava.replaceStravaRuns
import org.stride.core.database.toEntity
import org.stride.core.datastore.StravaApp
import org.stride.core.model.Activity
import org.stride.core.model.DataSource
import org.stride.core.model.SportType
import org.stride.core.shared.strava.StravaImport
import org.stride.core.shared.strava.StravaTokens
import org.stride.core.testing.FakeStrideClock

/** The Strava sync (INTEG-016) against a fake Strava server and an in-memory database. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StravaSyncerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val now = FakeStrideClock.DEFAULT_NOW.epochSecond
    private val day = 86_400L

    private class Env(val env: TestEnv, val server: FakeStravaServer, val syncer: StravaSyncer)

    private fun test(connected: Boolean = true, block: suspend TestScope.(Env) -> Unit) = runTest(UnconfinedTestDispatcher()) {
        val io = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, io, File(tmp.root, "env").apply { mkdirs() })
        FakeStravaServer().use { server ->
            if (connected) {
                env.secrets.saveStravaApp(StravaApp("123", "fakefakefakefakefakefakefakefakefakefake"))
                env.secrets.saveStravaTokens(StravaTokens("access-0", "refresh-0", FakeStravaServer.TOKEN_EXPIRY))
            }
            val syncer = StravaSyncer(
                server.client(io), env.holder, env.prefs, env.secrets, env.clock, env.recomputer, env.progress, env.adaptation, env.lock, io
            )
            block(Env(env, server, syncer))
        }
    }

    private fun garmin(id: Long, start: Long, distance: Double = 10_000.0) = Activity(
        id = id, name = "Garmin $id", sport = SportType.RUN, startEpochSec = start, timeZone = "UTC", durationSec = 3_100.0,
        movingTimeSec = 3_000.0, distanceM = distance, elevationGainM = null, avgHr = 150.0, maxHr = 170.0, avgSpeedMps = 3.33,
        maxSpeedMps = null, avgCadenceSpm = null, calories = null, source = DataSource.GARMIN
    )

    @Test
    fun theFirstSyncStoresRecentRunsWithStreamsAndKeepsOnlyTheLoadOfOlderOnes() = test { e ->
        e.server.activities += FakeStravaServer.StravaRun(1, now - 2 * day)
        e.server.activities += FakeStravaServer.StravaRun(2, now - 20 * day)
        e.server.streams[1] = """{"time":{"data":[0,1500,3000]},"heartrate":{"data":[140,150,160]},"distance":{"data":[0,5000,10000]}}"""

        val outcome = e.syncer.sync()

        assertEquals(StravaSyncOutcome.Success(newRuns = 2), outcome)
        val after = e.server.requestsTo("/api/v3/athlete/activities").first().url.queryParameter("after")!!.toLong()
        assertEquals(now - e.env.prefs.current().syncWindowDays * day, after, "the first sync reads the sync window")
        val recent = assertNotNull(e.env.db.activityDao().get(StravaImport.activityId(1)))
        assertEquals(DataSource.STRAVA.name, recent.source)
        assertTrue(recent.hasStreams)
        assertNotNull(e.env.db.metricsDao().activityMetricsFor(listOf(recent.id)).singleOrNull())
        // Older than 7 days: never kept, no streams asked for, but its day's load stays.
        assertNull(e.env.db.activityDao().get(StravaImport.activityId(2)))
        assertEquals(1, e.server.requests.count { it.url.encodedPath.contains("/streams") })
        val oldDay = java.time.Instant.ofEpochSecond(now - 20 * day).atZone(java.time.ZoneOffset.UTC).toLocalDate().toString()
        val swept = e.env.db.stravaDao().sweptLoads().single()
        assertEquals(oldDay, swept.date)
        assertTrue(swept.load > 0)
        assertEquals(swept.load, e.env.db.metricsDao().allDailyLoads().single { it.date == oldDay }.load)
        assertEquals(now - 2 * day, e.env.prefs.stravaCursor())
        assertEquals(now, e.env.prefs.current().stravaLastSyncEpochSec)
    }

    @Test
    fun aRunOlderThanSevenDaysIsSweptOnTheNextSyncEvenOfflineAndTheDailyLoadStays() = test { e ->
        e.server.activities += FakeStravaServer.StravaRun(1, now - 6 * day)
        e.syncer.sync()
        val id = StravaImport.activityId(1)
        val date = e.env.db.activityDao().get(id)!!.localDate
        val load = e.env.db.metricsDao().allDailyLoads().single { it.date == date }.load
        val ctlBefore = e.env.db.metricsDao().allDailyLoads().last().ctl

        // Two days later, and Strava can't be reached.
        e.env.clock.instant = e.env.clock.instant.plusSeconds(2 * day)
        e.server.listCode = 503
        val outcome = e.syncer.sync()

        assertIs<StravaSyncOutcome.Failed>(outcome)
        assertNull(e.env.db.activityDao().get(id), "raw Strava data is never kept past 7 days")
        assertNull(e.env.db.streamDao().get(id))
        assertEquals(load, e.env.db.stravaDao().sweptLoads().single { it.date == date }.load)
        assertEquals(load, e.env.db.metricsDao().allDailyLoads().single { it.date == date }.load)
        // A full rebuild later still counts the swept load.
        e.env.recomputer.recompute(null, null)
        assertEquals(load, e.env.db.metricsDao().allDailyLoads().single { it.date == date }.load)
        assertTrue(ctlBefore > 0)
    }

    @Test
    fun theSweepRunsWhenStravaIsNotConnected() = test(connected = false) { e ->
        val old = garmin(StravaImport.activityId(9), now - 10 * day).copy(source = DataSource.STRAVA)
        e.env.db.activityDao().upsert(listOf(old.toEntity()))
        e.env.recomputer.recompute(null, null)
        assertEquals(StravaSyncOutcome.Off, e.syncer.sync())
        assertNull(e.env.db.activityDao().get(old.id))
        assertEquals(1, e.env.db.stravaDao().sweptLoads().size)
        assertTrue(e.server.requests.isEmpty())
    }

    @Test
    fun expiredTokensAreRefreshedAndTheRotatedOnesStored() = test { e ->
        e.env.secrets.saveStravaTokens(StravaTokens("access-0", "refresh-0", now + 60))
        e.env.prefs.setStravaAthleteName("Ana")
        e.syncer.sync()
        val refresh = e.server.requestsTo("/oauth/token").single()
        assertEquals(
            "client_id=123&client_secret=fakefakefakefakefakefakefakefakefakefake&refresh_token=refresh-0&grant_type=refresh_token",
            refresh.body?.utf8()
        )
        assertEquals(StravaTokens("access-1", "refresh-1", FakeStravaServer.TOKEN_EXPIRY), e.env.secrets.stravaTokens())
        assertEquals("Bearer access-1", e.server.requestsTo("/api/v3/athlete/activities").single().headers["Authorization"])
    }

    @Test
    fun aRevokedGrantStopsTheSyncAndSaysSo() = test { e ->
        e.env.secrets.saveStravaTokens(StravaTokens("access-0", "refresh-0", now + 60))
        e.server.tokenCodes += 400
        assertEquals(StravaSyncOutcome.Failed(StravaFailure.UNAUTHORIZED), e.syncer.sync())
        assertEquals(StravaFailure.UNAUTHORIZED.name, e.env.prefs.current().stravaFailure)
        e.server.listCode = 429
        e.env.secrets.saveStravaTokens(StravaTokens("access-0", "refresh-0", FakeStravaServer.TOKEN_EXPIRY))
        assertEquals(StravaSyncOutcome.Failed(StravaFailure.RATE_LIMITED), e.syncer.sync())
    }

    @Test
    fun aRunAnotherSourceHasIsNotKeptFromStrava() = test { e ->
        val g = garmin(77, now - day)
        e.env.db.activityDao().upsert(listOf(g.toEntity()))
        e.server.activities += FakeStravaServer.StravaRun(1, now - day + 30, distanceM = 10_050.0)
        e.server.activities += FakeStravaServer.StravaRun(2, now - 3 * day)
        e.syncer.sync()
        assertNull(e.env.db.activityDao().get(StravaImport.activityId(1)), "Garmin's copy wins")
        assertNotNull(e.env.db.activityDao().get(StravaImport.activityId(2)))
        assertNotNull(e.env.db.activityDao().get(77))
    }

    @Test
    fun garminReplacesAStoredStravaCopy() = test { e ->
        e.server.activities += FakeStravaServer.StravaRun(1, now - day)
        e.syncer.sync()
        val strava = StravaImport.activityId(1)
        assertNotNull(e.env.db.activityDao().get(strava))
        val g = garmin(77, now - day + 45, 10_100.0)
        val replaced = e.env.db.replaceStravaRuns(listOf(g))
        assertEquals(listOf(strava), replaced.map { it.id })
        assertNull(e.env.db.activityDao().get(strava))
        assertTrue(e.env.db.replaceStravaRuns(emptyList()).isEmpty())
    }

    @Test
    fun aRunDeletedOnStravaIsRemoved() = test { e ->
        e.server.activities += FakeStravaServer.StravaRun(1, now - day)
        e.server.activities += FakeStravaServer.StravaRun(2, now - 2 * day)
        e.syncer.sync()
        e.server.activities.removeAll { it.id == 2L }
        e.syncer.sync()
        assertNotNull(e.env.db.activityDao().get(StravaImport.activityId(1)))
        assertNull(e.env.db.activityDao().get(StravaImport.activityId(2)))
        // Later syncs read at least the retention window.
        val after = e.server.requestsTo("/api/v3/athlete/activities").last().url.queryParameter("after")!!.toLong()
        assertEquals(now - 7 * day, after)
    }

    @Test
    fun demoModeReadsNothing() = test { e ->
        e.env.prefs.setDemoMode(true)
        assertEquals(StravaSyncOutcome.Off, e.syncer.sync())
        assertTrue(e.server.requests.isEmpty())
        assertFalse(e.env.db.stravaDao().hasActivities())
    }
}
