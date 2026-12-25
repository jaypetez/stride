package org.stride.feature.coach

import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.insights.MetricRangeStore
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.readiness.ReadinessRepository
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.WorkoutType
import org.stride.core.shared.coach.CoachFacts
import org.stride.core.shared.coach.PlanFacts
import org.stride.core.shared.coach.buildMetricFacts
import org.stride.core.shared.coach.planVdot
import org.stride.core.shared.coach.readinessFacts
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.metrics.MetricRange

/** The coach's facts come from the real repositories over the demo pipeline (AUD-038). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RepositoryCoachFactsSourceTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val ranges = MetricRangeStore()

    private fun DemoDataFixture.adapter() = PlanAdaptation(
        plans,
        planProgress,
        holder,
        clock,
        recomputer,
        dispatcher,
        checkIns
    )

    private fun DemoDataFixture.readiness(adaptation: PlanAdaptation = adapter()) =
        ReadinessRepository(holder, clock, recoveryRepository(adaptation), adaptation, dispatcher)

    private fun DemoDataFixture.source(adaptation: PlanAdaptation = adapter()) =
        RepositoryCoachFactsSource(
            activities,
            insights,
            prefs,
            clock,
            plans,
            readiness(adaptation),
            ranges,
            todayRepository(adaptation = adaptation)
        )

    @Test
    fun noDataMeansNoFacts() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        assertNull(fx.source().trend())
        assertNull(fx.source().activity(123L))
        assertNull(fx.source().plan(), "no saved plan")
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
    fun planFactsFollowTheDayTodayShows() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        assertIs<PlanResult.Created>(fx.plans.create(PlanRequest(RaceDistance.HALF, LocalDate.parse("2027-02-28"))))
        fx.clock.instant = java.time.Instant.parse("2026-11-03T07:00:00Z") // the plan's first Tuesday
        val adaptation = fx.adapter()
        assertNotNull(adaptation.checkIn(CheckInSymptom.SYSTEMIC))
        val shown = assertNotNull(adaptation.state.first()?.today?.today).filter { it.type != WorkoutType.REST }.map { it.title }
        val plan = assertNotNull(fx.source(adaptation).plan()?.plan)
        assertEquals(shown, plan.today.map { it.title }, "the coach explains what Today shows")
        assertEquals(COACH_EASED, assertNotNull(plan.todayReasons).last(), "and that it changed")
        assertNoHealthAnswer(plan)
        assertNull(plan.paces, "no pace to run on a rest day")
        assertNull(fx.source(adaptation).plan()?.readiness, "it says what was reported")
        assertNull(fx.source(adaptation).safetyStop())
    }

    /** #1134: what goes to Anthropic says nothing of the saved answer. */
    private fun assertNoHealthAnswer(plan: PlanFacts) {
        val sent = Json.encodeToString(PlanFacts.serializer(), plan)
        assertFalse(Regex("(?i)\\b(ill|illness|sick|fever|symptom|cold|chest|neck|clinician|pain)").containsMatchIn(sent), sent)
    }

    @Test
    fun aCardiacCheckInLeavesOnlyTheSafetyMessage() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        assertIs<PlanResult.Created>(fx.plans.create(PlanRequest(RaceDistance.HALF, LocalDate.parse("2027-02-28"))))
        val adaptation = fx.adapter()
        assertTrue(assertNotNull(adaptation.checkIn(CheckInSymptom.CARDIAC)).halted)
        val source = fx.source(adaptation)
        assertTrue("clinician" in assertNotNull(source.safetyStop()).message, "the phone shows the whole message")
        val facts = assertNotNull(source.plan())
        assertEquals(COACH_PAUSED, facts.safetyMessage())
        assertNoHealthAnswer(assertNotNull(facts.plan))
        assertTrue(assertNotNull(facts.plan).today.isEmpty())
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
        fx.prefs.acceptCoachNote()
        val facts = assertNotNull(fx.source().trend())
        val trend = buildTrendFacts(fx.insights.today(), fx.insights.fitness().currentVdot, UnitSystem.METRIC)
        assertEquals(trend.copy(readiness = readinessFacts(fx.readiness().observe().first())), facts)
        assertEquals("fitness_trend", facts.subject)
    }

    /** The note the runner accepted did not name readiness: the same facts as before, without it, until the new one is. */
    @Test
    fun readinessWaitsForTheNoteThatNamesIt() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        assertIs<PlanResult.Created>(fx.plans.create(PlanRequest(RaceDistance.HALF, LocalDate.parse("2027-02-28"))))
        fx.prefs.setCoachEnabled(true)
        val trend = assertNotNull(fx.source().trend())
        val plan = assertNotNull(fx.source().plan())
        assertNull(trend.readiness)
        assertNull(plan.readiness)

        fx.prefs.acceptCoachNote()
        val trendNow = assertNotNull(fx.source().trend())
        val planNow = assertNotNull(fx.source().plan())
        assertNotNull(trendNow.readiness)
        assertNotNull(planNow.readiness)
        assertEquals(trend, trendNow.copy(readiness = null), "nothing else changes")
        assertEquals(plan, planNow.copy(readiness = null))

        fx.prefs.setCoachEnabled(false)
        fx.prefs.setCoachEnabled(true)
        assertNull(fx.source().trend()?.readiness, "off forgets it")
    }

    /** Resting heart rate, HRV and sleep: not in the older note, so in no explanation until the new one is accepted. */
    @Test
    fun theRecoveryMetricsWaitForTheNoteThatNamesThem() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        assertIs<PlanResult.Created>(fx.plans.create(PlanRequest(RaceDistance.HALF, LocalDate.parse("2027-02-28"))))
        val run = fx.activities.observeActivities().first().first { it.activity.sport.isRun }.activity.id
        val recovery = setOf(MetricId.RESTING_HR, MetricId.HRV, MetricId.SLEEP)
        suspend fun explained() = MetricId.entries.filter { fx.source().metric(it.wire) != null }.toSet()

        // Loading the demo season turned demo mode on: this is a runner's own data.
        fx.prefs.setDemoMode(false)
        fx.prefs.setCoachEnabled(true)
        assertEquals(MetricId.entries.toSet() - recovery, explained())
        val others = (MetricId.entries - recovery).map { fx.source().metric(it.wire) }
        val sent = (others + fx.source().trend() + fx.source().plan() + fx.source().activity(run)).map { assertNotNull(it).toJson() }
        for (request in sent) assertNull(Regex("(?i)\\bresting|\\bhrv\\b|sleep").find(request)?.value, request)

        fx.prefs.setDemoMode(true)
        assertEquals(MetricId.entries.toSet(), explained(), "a demo shows its own and sends nothing")
        fx.prefs.setDemoMode(false)
        fx.prefs.acceptCoachNote()
        assertEquals(MetricId.entries.toSet(), explained())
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
