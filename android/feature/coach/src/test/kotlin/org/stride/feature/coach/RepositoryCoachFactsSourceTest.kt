package org.stride.feature.coach

import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.insights.MetricRangeStore
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.strava.StravaCoachGate
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.database.entity.StravaSweptLoadEntity
import org.stride.core.database.toEntity
import org.stride.core.model.DataSource
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.RaceDistance
import org.stride.core.shared.coach.CoachFacts
import org.stride.core.shared.coach.CoachWithheld
import org.stride.core.shared.coach.buildMetricFacts
import org.stride.core.shared.coach.planVdot
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.metrics.MetricRange
import org.stride.core.shared.strava.StravaImport

/** The coach's facts come from the real repositories over the demo pipeline (AUD-038). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RepositoryCoachFactsSourceTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val ranges = MetricRangeStore()

    private fun DemoDataFixture.source() = RepositoryCoachFactsSource(
        activities,
        insights,
        prefs,
        clock,
        plans,
        recomputer,
        ranges,
        StravaCoachGate(holder)
    )

    @Test
    fun noDataMeansNoFacts() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        assertNull(fx.source().trend())
        assertNull(fx.source().activity(123L))
        assertNull(fx.source().plan(), "no saved plan")
    }

    /** INTEG-016 (Strava API Policy §5.3): Strava data never reaches the coach, as a run or through the history. */
    @Test
    fun stravaDataNeverReachesTheCoach() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        fx.plans.create(PlanRequest(RaceDistance.HALF, LocalDate.parse("2027-02-28")))
        val source = fx.source()
        assertNotNull(source.trend())
        assertNull(source.withheld(CoachSubject.TREND, null))
        val garmin = fx.activities.observeActivities().first().first { it.activity.sport.isRun }.activity
        val strava = garmin.copy(
            id = StravaImport.activityId(42),
            source = DataSource.STRAVA,
            startEpochSec = garmin.startEpochSec + 86_400
        )
        fx.holder.db.activityDao().upsert(listOf(strava.toEntity()))

        assertNull(source.activity(strava.id), "a Strava run gives no facts")
        assertEquals(CoachWithheld.STRAVA_RUN, source.withheld(CoachSubject.ACTIVITY, strava.id))
        assertNotNull(source.activity(garmin.id), "a Garmin run still does")
        assertNull(source.withheld(CoachSubject.ACTIVITY, garmin.id))
        CoachSubject.entries.filter { it != CoachSubject.ACTIVITY }.forEach {
            assertEquals(CoachWithheld.STRAVA_HISTORY, source.withheld(it, null), "$it")
        }
        assertNull(source.trend())
        assertNull(source.plan())
        assertNull(source.metric(MetricId.entries.first().wire))

        // Only the loads swept from Strava runs are left: still withheld, as they were computed from Strava data.
        fx.holder.db.activityDao().delete(strava.id)
        fx.holder.db.stravaDao().upsertSweptLoads(listOf(StravaSweptLoadEntity("2026-01-01", 40.0, 3_000.0, 9_000.0, "trimp")))
        assertNull(source.trend())
        fx.holder.db.stravaDao().deleteSweptLoads()
        assertNotNull(source.trend())
    }

    @Test
    fun planFactsUseTheSavedDanielsPlanAndTheResolvedVdot() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val created = assertIs<PlanResult.Created>(fx.plans.create(PlanRequest(RaceDistance.HALF, LocalDate.parse("2027-02-28"))))
        val facts = assertNotNull(fx.source().plan())
        assertEquals(CoachFacts.SUBJECT_PLAN, facts.subject)
        val plan = assertNotNull(facts.plan)
        assertEquals("daniels", plan.methodology)
        assertEquals(created.plan.weeks.size, plan.weeksTotal)
        val vdot = assertNotNull(plan.vdot)
        assertEquals(planVdot(created.plan), vdot.planVdot)
        assertNotNull(vdot.source, "the resolver names where the current VDOT came from")
        assertEquals(5, plan.paces?.paces?.size)
    }

    @Test
    fun activityFactsUseTheDetailAndTheUserUnits() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        fx.prefs.setUnitSystem(UnitSystem.IMPERIAL)
        val run = fx.activities.observeActivities().first().first { it.activity.sport.isRun }
        val detail = assertNotNull(fx.activities.observeDetail(run.activity.id).first())

        val facts = assertNotNull(fx.source().activity(run.activity.id))
        assertEquals(buildActivityFacts(detail, UnitSystem.IMPERIAL, fx.clock.zone()), facts)
        assertEquals("mi", facts.distanceUnit)
        assertNull(fx.source().activity(-1L), "unknown activity")
    }

    @Test
    fun trendFactsUseInsightsAndCurrentVdot() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val facts = assertNotNull(fx.source().trend())
        assertEquals(buildTrendFacts(fx.insights.today(), fx.insights.fitness().currentVdot, UnitSystem.METRIC), facts)
        assertEquals("fitness_trend", facts.subject)
    }

    @Test
    fun metricFactsAreThePagesOwnNumbersOverItsRange() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        ranges.select(MetricId.FORM, MetricRange.FOUR_WEEKS)
        val facts = assertNotNull(fx.source().metric("form"))
        val detail = fx.insights.metricDetail(fx.insights.metrics(), MetricId.FORM, MetricRange.FOUR_WEEKS)
        assertEquals(buildMetricFacts(detail, UnitSystem.METRIC), facts)
        assertEquals(CoachFacts.SUBJECT_METRIC, facts.subject)
        val metric = assertNotNull(facts.metric)
        assertEquals("form", metric.metric)
        assertEquals(detail.headline.value, metric.value)
        assertEquals("4w", metric.series?.range)
        assertNull(fx.source().metric("nope"), "unknown metric")
    }
}
