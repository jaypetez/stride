package org.stride.core.data

import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.exp
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.database.entity.ActivityMetricsEntity
import org.stride.core.database.entity.DailyLoadEntity
import org.stride.core.database.toEntity
import org.stride.core.model.Activity
import org.stride.core.model.DataSource
import org.stride.core.model.SportType

/**
 * #916: the daily-load series only reaches the last recompute. Read on a later day before any sync, Today's form and a
 * new plan's guardrail seed are today's (CTL/ATL decayed through the rest days), not the last stored row's.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StaleFormTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun todayDecaysTheLastStoredRowThroughToday() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        // The clock reads 2026-11-01; the last sync recomputed through 2026-10-29.
        env.db.metricsDao().upsertDailyLoads(listOf(row("2026-10-28", 0.0, 51.0, 62.0, -12.0), row("2026-10-29", 120.0, 50.0, 60.0, -11.0)))

        val form = assertNotNull(env.insights().today().form)
        assertEquals("2026-11-01", form.date)
        assertEquals(50.0 * exp(-3 / 42.0), form.ctl, 0.006)
        assertEquals(60.0 * exp(-3 / 7.0), form.atl, 0.006)
        assertEquals(50.0 * exp(-2 / 42.0) - 60.0 * exp(-2 / 7.0), form.tsb, 0.006)

        assertNull(env.plans.guardrailContext().seedCtl, "no runs, so nothing seeds the running ramp")
    }

    /** The plan's ramp cap is seeded from the runs alone, decayed through today; a ride changes only total load. */
    @Test
    fun theGuardrailSeedIsRunningLoadThroughToday() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.store(1, SportType.RUN, "2026-10-29", load = 120.0)
        val seed = env.plans.guardrailContext()
        val day1 = 120.0 * (1 - exp(-1 / 42.0))
        assertEquals(day1 * exp(-3 / 42.0), assertNotNull(seed.seedCtl), 0.006)
        assertEquals(120.0 * (1 - exp(-1 / 7.0)) * exp(-3 / 7.0), assertNotNull(seed.seedAtl), 0.006)

        env.store(2, SportType.CYCLE, "2026-10-30", load = 300.0)
        assertEquals(seed, env.plans.guardrailContext())
        val load = assertNotNull(env.insights().today().load)
        assertEquals(listOf(420.0, 120.0, 300.0), listOf(load.total7, load.running7, load.other7))
        assertTrue(assertNotNull(load.fatigue) > assertNotNull(load.runningFatigue))
    }

    private suspend fun TestEnv.store(id: Long, sport: SportType, date: String, load: Double) {
        val start = LocalDate.parse(date).atTime(7, 0).toEpochSecond(ZoneOffset.UTC)
        val activity = Activity(
            id = id,
            name = sport.label,
            sport = sport,
            startEpochSec = start,
            timeZone = "UTC",
            durationSec = 3600.0,
            movingTimeSec = 3600.0,
            distanceM = 10_000.0,
            elevationGainM = null,
            avgHr = 150.0,
            maxHr = null,
            avgSpeedMps = null,
            maxSpeedMps = null,
            avgCadenceSpm = null,
            calories = null,
            source = DataSource.GARMIN
        )
        db.activityDao().upsert(listOf(activity.toEntity(clock.zone())))
        db.metricsDao().upsertActivityMetrics(
            listOf(
                ActivityMetricsEntity(
                    activityId = id,
                    load = load,
                    loadMethod = "trimp",
                    ngpMps = null,
                    intensityFactor = null,
                    trimp = null,
                    hrZoneSeconds = null,
                    efficiencyFactor = null,
                    decouplingPct = null,
                    vdot = null,
                    engineVersion = 1,
                    anchorsHash = "x"
                )
            )
        )
    }

    private fun row(date: String, load: Double, ctl: Double, atl: Double, tsb: Double) =
        DailyLoadEntity(date, load, ctl, atl, tsb, acuteLoad = null, chronicLoad = null, acwr = null)
}
