package org.stride.core.data

import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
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
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.insights.InsightsRepository
import org.stride.core.data.metrics.ScienceMetricsRecomputer
import org.stride.core.data.metrics.toScience
import org.stride.core.database.toEntity
import org.stride.core.database.toModel
import org.stride.core.model.DailyWellness
import org.stride.core.science.coach.QUALITY_TYPES
import org.stride.core.science.load.computeActivityLoad
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.science.model.RhrFlag
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.validateNextWorkout
import org.stride.core.science.pmc.PmcOptions
import org.stride.core.science.pmc.buildPmcSeries
import org.stride.core.science.pmc.toDailyLoads
import org.stride.core.science.route.Polyline
import org.stride.core.science.wellness.ReadinessVerdict
import org.stride.core.science.wellness.readiness
import org.stride.core.science.wellness.readinessV2
import org.stride.core.shared.demo.DemoRoutes

/** The pipeline stores exactly what core:science computes, over the demo dataset (MVP-012/020). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RecomputePipelineTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun close(a: Double, b: Double) = abs(a - b) <= 1e-9 * maxOf(1.0, abs(a), abs(b))

    @Test
    fun storedMetricsEqualScienceOutputs() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val demo = DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, UnconfinedTestDispatcher(testScheduler))
        demo.load(env.db)

        val profile = env.recomputer.resolvedProfile()
        val activities = env.db.activityDao().allChronological().map { it.toModel() }
        val sci = activities.map { a -> a.toScience(env.db.streamDao().get(a.id)?.toModel(), env.clock.zone()) }
        val stored = env.db.metricsDao().allActivityMetrics().associateBy { it.activityId }
        assertEquals(activities.size, stored.size)
        sci.forEach { s ->
            val expected = computeActivityLoad(s, profile)
            assertTrue(close(expected.tss, stored.getValue(s.id.toLong()).load), "load for ${s.id}")
        }
        // Demo runs carry streams with HR and pace → rTSS, zones, EF and decoupling are present.
        val run = stored.values.first { it.loadMethod == "rtss" }
        assertNotNull(run.hrZoneSeconds)
        assertNotNull(run.efficiencyFactor)

        val expectedPmc = buildPmcSeries(toDailyLoads(sci, profile), PmcOptions(throughDate = env.clock.today().toString()))
        val storedPmc = env.db.metricsDao().allDailyLoads()
        assertEquals(expectedPmc.map { it.date }, storedPmc.map { it.date })
        expectedPmc.zip(storedPmc).forEach { (e, s) ->
            assertTrue(close(e.ctl, s.ctl) && close(e.atl, s.atl) && close(e.tsb, s.tsb), "PMC ${e.date}")
        }
    }

    /** MAP-004 + MAP-010: every outdoor demo run's synthetic route is stored in Room; rides and indoor runs get none. */
    @Test
    fun demoRoutesAreStored() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, UnconfinedTestDispatcher(testScheduler)).load(env.db)
        val activities = env.db.activityDao().allChronological()
        assertTrue(activities.any { DemoRoutes.isOutdoorRun(it.toModel().sport) })
        activities.forEach { entity ->
            val stored = env.db.routeDao().get(entity.id)
            if (DemoRoutes.isOutdoorRun(entity.toModel().sport)) {
                assertNotNull(stored, "outdoor run ${entity.id} has a route")
                assertEquals(Polyline.decode(stored.polyline).size, stored.pointCount)
                assertNull(stored.timeSec)
                assertNull(stored.distanceM)
            } else {
                assertNull(stored, "activity ${entity.id} has no route")
            }
        }
    }

    @Test
    fun recomputeIsIdempotentAndIncremental() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, UnconfinedTestDispatcher(testScheduler)).load(env.db)
        val metrics = env.db.metricsDao().allActivityMetrics()
        val loads = env.db.metricsDao().allDailyLoads()
        env.recomputer.recompute(changedActivityIds = emptySet(), fromDate = loads[loads.size - 10].date)
        assertEquals(metrics.sortedBy { it.activityId }, env.db.metricsDao().allActivityMetrics().sortedBy { it.activityId })
        assertEquals(loads, env.db.metricsDao().allDailyLoads())
    }

    @Test
    fun changingProfileAnchorsTriggersFullRecompute() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, UnconfinedTestDispatcher(testScheduler)).load(env.db)
        val before = env.db.metricsDao().allActivityMetrics().associateBy { it.activityId }
        env.prefs.updateProfile(env.prefs.current().profile.copy(thresholdHr = 150, maxHr = 185))
        env.recomputer.recompute(changedActivityIds = emptySet(), fromDate = env.clock.today().toString())
        val after = env.db.metricsDao().allActivityMetrics()
        assertTrue(after.all { it.anchorsHash != before.getValue(it.activityId).anchorsHash })
        assertEquals(ScienceMetricsRecomputer.anchorsHash(env.recomputer.resolvedProfile()), after.first().anchorsHash)
        assertNotEquals(after.map { before.getValue(it.activityId).hrZoneSeconds }, after.map { it.hrZoneSeconds })
    }

    @Test
    fun insightsAreComputedFromStoredSeries() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, UnconfinedTestDispatcher(testScheduler)).load(env.db)
        val insights = env.insights(UnconfinedTestDispatcher(testScheduler))
        val today = insights.today()
        assertNotNull(today.form)
        assertNotNull(today.band)
        assertNotNull(today.nextWorkout)
        assertTrue(today.lastWeek.runs > 0)
        val fitness = insights.fitness()
        assertTrue(fitness.pmc.size > 150)
        assertTrue(fitness.weeklyZones.isNotEmpty())
        assertNotNull(fitness.currentVdot)
        assertEquals(4, fitness.predictions.size)
        assertTrue(fitness.predictions.zipWithNext().all { (a, b) -> a.timeSec < b.timeSec })
        // RACE-020: the calendar covers 26 weeks through today and agrees with the streaks.
        val calendar = assertNotNull(fitness.calendar)
        val streaks = assertNotNull(fitness.streaks)
        assertEquals(InsightsRepository.CALENDAR_WEEKS, calendar.weeks.size)
        assertEquals(env.clock.today().toString(), calendar.end)
        assertEquals(3, calendar.thresholds.size)
        assertTrue(calendar.activeDays > 50, "demo has ~26 weeks of runs, got ${calendar.activeDays}")
        assertTrue(streaks.longestWeeks >= 4)
        assertTrue(streaks.currentDays <= streaks.longestDays)
    }

    /** RACE-024: Garmin resting HR feeds readiness; an elevated reading downgrades the on-device suggestion. */
    @Test
    fun elevatedGarminRestingHrDowngradesNextWorkoutButLowHrvAloneDoesNot() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, UnconfinedTestDispatcher(testScheduler)).load(env.db)
        val insights = env.insights(UnconfinedTestDispatcher(testScheduler))

        val before = insights.today()
        val rhr = assertNotNull(insights.fitness().restingHr)
        assertTrue(rhr.days.size in 30..37, "37-day window, got ${rhr.days.size}")
        assertEquals(env.clock.today().toString(), rhr.trend.asOf)
        assertNotNull(rhr.trend.bandLow)
        assertEquals(readiness(rhr.trend, tsb = before.form?.tsb, acwrFlag = before.acwrFlag), before.readiness)

        val today = env.clock.today()
        val baseline = assertNotNull(rhr.trend.baseline)
        val sick = (0L..2L).map { DailyWellness(date = today.minusDays(it).toString(), restingHr = (baseline + 15).toInt()) }
        env.db.wellnessDao().upsert(sick.map { it.copy(restingHr = baseline.toInt(), hrvLastNightMs = 25.0).toEntity() })
        // HRV alone: readiness v2 watches, and the suggestion stays.
        val watched = insights.today()
        assertEquals(ReadinessVerdict.WATCH, readinessV2(watched.readinessInput).verdict)
        assertEquals(watched.suggestedWorkout, watched.nextWorkout)

        // A raised resting HR alone eases, as readiness v1 did.
        env.db.wellnessDao().upsert(sick.map { it.toEntity() })
        val after = insights.today()
        assertEquals(ReadinessVerdict.EASE, readinessV2(after.readinessInput).verdict)
        val ready = assertNotNull(after.readiness)
        assertEquals(ReadinessLevel.LOW, ready.level)
        assertTrue(ready.reasons.first().startsWith("Resting HR"), ready.reasons.first())
        val next = assertNotNull(after.nextWorkout)
        assertTrue(next.type !in QUALITY_TYPES && next.type != WorkoutType.LONG, "got ${next.type}")
        assertTrue(validateNextWorkout(next, ready).isEmpty())
        assertEquals(RhrFlag.ELEVATED, assertNotNull(insights.fitness().restingHr).trend.flag)
    }

    @Test
    fun noRestingHrMeansNoReadiness() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val insights = env.insights(UnconfinedTestDispatcher(testScheduler))
        env.db.wellnessDao().upsert(listOf(DailyWellness(date = env.clock.today().toString(), sleepSec = 25_000).toEntity()))
        assertNull(insights.today().readiness)
        assertNull(insights.fitness().restingHr)
    }
}
