package org.stride.core.data

import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.data.repository.RaceInputsRepository
import org.stride.core.data.repository.RaceRepository
import org.stride.core.data.repository.RunFeelRepository
import org.stride.core.data.repository.RunReviewRepository
import org.stride.core.database.entity.ActivityMetricsEntity
import org.stride.core.database.toEntity
import org.stride.core.model.RunFeel
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.run.DurabilityReason
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.plan.PlanModels
import org.stride.core.shared.race.RaceConditions
import org.stride.core.shared.runs.RunDetails

/** The run page, the week review, the durability trend and post-run feel over Room. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RunReviewRepositoryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun TestEnv.feels(d: CoroutineDispatcher) = RunFeelRepository(holder, clock, d)

    private fun TestEnv.reviews(d: CoroutineDispatcher) = RunReviewRepository(
        ActivityRepository(holder),
        RaceRepository(holder, clock, d),
        feels(d),
        plans,
        progress,
        adaptation,
        holder,
        prefs,
        clock,
        d
    )

    /** A saved build plan whose first week was run in full; the clock is on week 2's Monday. */
    private suspend fun TestEnv.weekOneRun() {
        clock.instant = PLAN_CREATED_AT
        val plan = assertIs<PlanResult.Created>(plans.create(PlanRequest.build(8))).plan
        clock.instant = AFTER_WEEK_ONE
        db.activityDao().upsert(planRuns(plan, before = LocalDate.parse("2026-11-09")).map { it.toEntity(clock.zone()) })
        progress.refresh()
    }

    @Test
    fun aRunAndItsPlannedSessionLinkToEachOther() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        env.weekOneRun()
        val before = assertNotNull(env.progress.progress.first())
        val reviews = env.reviews(dispatcher)

        for (entry in before.entries.filter { it.activityId != null }) {
            val id = entry.activityId!!.toLong()
            val detail = assertNotNull(reviews.observeRunDetail(id).first())
            assertEquals(entry.key, detail.session?.key)
            assertEquals(id, reviews.observeRunOf(entry.key).first())
            assertNotNull(detail.execution, "a matched run says how it went, here from its totals")
        }
        assertNull(reviews.observeRunDetail(-1).first())
        assertNull(reviews.observeRunOf("2030-01-01.0").first())
        assertEquals(before, env.progress.progress.first(), "reading never changes the matching")
    }

    @Test
    fun theWeekReviewReadsTheStoredWeek() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        env.weekOneRun()
        val review = env.reviews(dispatcher).observeWeekReview(LocalDate.parse("2026-11-02")).first()

        assertEquals("You did the whole week as planned.", review.headline)
        assertEquals(1.0, review.keptFraction)
        assertTrue(review.nextSessions.size in 1..3)
        val done = assertNotNull(env.progress.progress.first()).entries.count { it.status == PlanSessionStatus.COMPLETED }
        assertTrue(done > 0)
        assertEquals("2026-11-08", review.weekEnd)
    }

    /** #1097: the review, the plan's week and the volume tile say the same distance, with a ride and an extra run in the week. */
    @Test
    fun theReviewsTotalsAreThePlansAndTheVolumeTiles() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        env.weekOneRun()
        // Sunday evening: the tile's 7 days are the calendar week.
        env.clock.instant = Instant.parse("2026-11-08T20:00:00Z")
        val run = env.db.activityDao().allChronological().last()
        env.db.activityDao().upsert(listOf(run.copy(id = 77, name = "Ride", sport = "CYCLE", distanceM = 40_000.0)))

        suspend fun review() = env.reviews(dispatcher).observeWeekReview(LocalDate.parse("2026-11-02")).first().tiles.associateBy {
            it.label
        }
        suspend fun planned() = assertNotNull(
            PlanModels.week(
                assertNotNull(env.plans.current()).plan,
                assertNotNull(env.progress.refresh().let { env.progress.progress.first() }),
                env.clock.today().toString(),
                imperial = false
            )
        ).totals
        suspend fun volumeKm() = env.insights(dispatcher).metrics().tiles.tiles.single { it.id == MetricId.WEEKLY_VOLUME }.value

        val review = review()
        val week = planned()
        val distance = review.getValue("Distance")
        assertEquals(week.doneText, distance.valueText)
        assertEquals(week.plannedText, distance.plannedText)
        assertEquals(week.plannedTimeText, review.getValue("Time").plannedText)
        assertEquals(week.doneRuns.toString(), review.getValue("Runs").valueText)
        assertEquals("${volumeKm()} km", distance.valueText, "the ride is in neither")

        // A run the plan did not ask for is in the week's running, and in no planned session.
        env.db.activityDao().upsert(
            listOf(run.copy(id = 78, name = "Extra", distanceM = 3_000.0, startEpochSec = run.startEpochSec + 7_200))
        )
        val more = review().getValue("Distance")
        assertEquals("${volumeKm()} km", more.valueText)
        assertEquals(week.doneText, planned().doneText)
        assertNotEquals(distance.valueText, more.valueText)
    }

    @Test
    fun theDemoSeasonHasADurabilityTrendAndSplits() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, dispatcher).load(env.db)
        val reviews = env.reviews(dispatcher)

        val trend = reviews.durabilityTrend("2026-05-01", "2026-11-01")
        assertTrue(trend.points.isNotEmpty() || trend.leftOut.isNotEmpty(), "the demo has long runs")
        val run = env.db.activityDao().allChronological().last { it.hasStreams }
        val detail = assertNotNull(reviews.observeRunDetail(run.id).first())
        assertTrue(detail.splits.isNotEmpty())
        assertTrue(detail.splits.all { it.fraction in 0.0..1.0 })
        assertNull(detail.session, "no plan")
        assertNull(detail.execution)
    }

    @Test
    fun recordedWeatherDecidesWhatIsSaidAboutHeat() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, dispatcher).load(env.db)
        val reviews = env.reviews(dispatcher)
        val inputs = RaceInputsRepository(env.holder, env.clock, dispatcher)
        suspend fun trend() = reviews.durabilityTrend("2020-01-01", "2030-01-01")
        val id = trend().points.last().activityId
        suspend fun fade() = assertNotNull(assertNotNull(reviews.observeRunDetail(id.toLong()).first()).fade)

        assertTrue(RunDetails.HEAT_UNKNOWN in fade().text, "no weather recorded")

        inputs.setConditions(id.toLong(), RaceConditions(tempC = 10.0, dewPointC = 4.0))
        assertTrue(fade().comparable)
        assertFalse(RunDetails.HEAT_UNKNOWN in fade().text)

        inputs.setConditions(id.toLong(), RaceConditions(tempC = 30.0, dewPointC = 22.0))
        assertEquals(DurabilityReason.HOT.text, fade().text)
        assertEquals(DurabilityReason.HOT, trend().leftOut.single { it.activityId == id }.reason)
    }

    @Test
    fun theWeekReviewCountsOnlyRunsAsRunningLoad() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        env.weekOneRun()
        val run = env.db.activityDao().allChronological().last { it.localDate <= "2026-11-08" }
        env.db.activityDao().upsert(listOf(run.copy(id = 77, name = "Ride", sport = "CYCLE")))
        env.db.metricsDao().upsertActivityMetrics(listOf(metrics(run.id, 40.0), metrics(77, 60.0)))

        val tiles = env.reviews(dispatcher).observeWeekReview(LocalDate.parse("2026-11-02")).first().tiles
        assertEquals("100", tiles.single { it.label == "Training load" }.valueText)
        assertEquals("40", tiles.single { it.label == "Running load" }.valueText)
    }

    private fun metrics(id: Long, load: Double) = ActivityMetricsEntity(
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
        anchorsHash = ""
    )

    @Test
    fun feelIsSavedReplacedAndRemoved() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        val feels = env.feels(dispatcher)
        assertNull(feels.observe(1).first())

        feels.save(1, 7, "  Heavy legs  ")
        assertEquals(RunFeel(1, 7, "Heavy legs", env.clock.now().toString()), feels.observe(1).first())
        feels.save(1, null, "x".repeat(600))
        val long = assertNotNull(feels.observe(1).first())
        assertNull(long.effort)
        assertEquals(RunFeel.MAX_NOTE_LENGTH, long.note?.length)

        assertFailsWith<IllegalArgumentException> { feels.save(1, 11, null) }
        assertFailsWith<IllegalArgumentException> { feels.save(1, 0, null) }
        assertEquals(long, feels.observe(1).first(), "a refused entry changes nothing")

        feels.save(1, null, "   ")
        assertNull(feels.observe(1).first(), "an empty entry is removed")
        feels.save(2, 3, null)
        feels.delete(2)
        assertNull(feels.observe(2).first())
    }
}
