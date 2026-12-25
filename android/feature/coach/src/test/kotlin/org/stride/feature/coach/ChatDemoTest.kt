package org.stride.feature.coach

import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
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
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.RaceDistance
import org.stride.core.shared.coach.ChatScreening
import org.stride.core.shared.coach.CoachQuestion
import org.stride.core.shared.coach.CoachTool
import org.stride.core.shared.coach.CoachToolCall
import org.stride.core.shared.coach.checkChatReply
import org.stride.core.shared.coach.screenChatText
import org.stride.core.shared.metrics.MetricId

/** The chat over the real repositories and the demo season (RVP): every tool, and every scripted answer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ChatDemoTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun DemoDataFixture.adaptation() = PlanAdaptation(plans, planProgress, holder, clock, recomputer, dispatcher)

    private fun DemoDataFixture.source(adaptation: PlanAdaptation = adaptation()): RepositoryChatFactsSource {
        val readiness = ReadinessRepository(holder, clock, insights, adaptation, dispatcher)
        return RepositoryChatFactsSource(activities, insights, races, plans, adaptation, readiness, MetricRangeStore(), prefs, clock)
    }

    private suspend fun DemoDataFixture.createPlan() =
        assertIs<PlanResult.Created>(plans.create(PlanRequest(RaceDistance.HALF, LocalDate.parse("2027-02-28"))))

    private val simple = CoachTool.entries.filter {
        it !in setOf(CoachTool.RECENT_ACTIVITIES, CoachTool.PLAN_WEEK, CoachTool.DAY, CoachTool.METRIC, CoachTool.PROPOSE_PLAN_CHANGE)
    }.map(CoachToolCall::Simple)

    @Test
    fun everyToolWorksWithAndWithoutData() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val calls = simple + CoachToolCall.RecentActivities(5) + CoachToolCall.PlanWeek(null) + CoachToolCall.Day("2026-11-01") +
            CoachToolCall.Metric(MetricId.FORM)
        calls.forEach { assertNotNull(fx.source().run(it), "empty: ${it.tool.wire}") }
        fx.loadDemo()
        fx.createPlan()
        calls.forEach { call ->
            val facts = assertNotNull(fx.source().run(call), call.tool.wire)
            assertEquals(call.tool.wire, facts.tool)
            assertNull(facts.note, "${call.tool.wire}: ${facts.note}")
        }
    }

    @Test
    fun activityNamesAndIdsAreNeverInTheFacts() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        fx.createPlan()
        val rows = fx.activities.observeActivities().first()
        val injected = rows.first().activity
        val names = rows.map { it.activity.name }.distinct()
        val calls = simple + CoachToolCall.RecentActivities(14) + CoachToolCall.OneActivity(injected.id)
        val sent = calls.mapNotNull { fx.source().run(it) }.joinToString("\n") { it.toJson() }
        names.forEach { assertFalse("\"$it\"" in sent, it) }
        assertFalse(injected.id.toString() in sent)
    }

    /** The scripts follow the same rule as Claude: no number that is not a fact, so the check removes nothing. */
    @Test
    fun everyScriptedAnswerPassesTheNumberCheck() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        fx.createPlan()
        listOf(UnitSystem.METRIC, UnitSystem.IMPERIAL).forEach { units ->
            fx.prefs.setUnitSystem(units)
            val answers = ChatAnswers(fx.context)
            val run = fx.activities.observeActivities().first().first { it.activity.sport.isRun }.activity.id
            CoachQuestion.entries.forEach { question ->
                val calls = when (question) {
                    CoachQuestion.THIS_RUN -> listOf(CoachToolCall.OneActivity(run))
                    CoachQuestion.THIS_METRIC -> MetricId.entries.map(CoachToolCall::Metric)
                    CoachQuestion.THIS_SESSION -> listOf(CoachToolCall.Day("2026-11-10"))
                    else -> question.calls
                }
                val facts = calls.map { assertNotNull(fx.source().run(it), question.name) }
                val answer = answers.scripted(question, facts)
                assertEquals(emptyList(), checkChatReply(answer, facts).removed, "$question in $units: $answer")
                assertFalse("null" in answer, answer)
            }
        }
    }

    @Test
    fun suggestedQuestionsNeverTripTheSafetyScreen() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        CoachQuestion.entries.forEach {
            val text = fx.context.getString(questionRes(it), "Resting HR")
            assertEquals(ChatScreening.CLEAR, screenChatText(text).result, text)
        }
    }

    @Test
    fun aHaltedDayHasNoSessionToExplain() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        fx.createPlan()
        // Inside the plan, which starts on the next Monday.
        fx.clock.instant = Instant.parse("2026-11-10T07:00:00Z")
        val adaptation = fx.adaptation()
        val checkIn = PlanCoachCheckIn(adaptation, fx.holder)
        val source = fx.source(adaptation)
        suspend fun today() = assertNotNull(source.run(CoachToolCall.Simple(CoachTool.TODAY))?.today)
        assertFalse(today().halted)

        checkIn.report(CheckInSymptom.CARDIAC)
        assertTrue(today().halted)
        assertTrue(today().sessions.isEmpty())
        assertEquals(IllnessKind.CARDIAC, checkIn.hold.first(), "reading the facts must not lift the halt")

        checkIn.report(CheckInSymptom.NONE)
        assertEquals(IllnessKind.NONE, checkIn.current())
        assertFalse(today().halted)
    }

    @Test
    fun theSituationNamesTheMoment() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        assertFalse(fx.source().situation().hasRuns)
        fx.loadDemo()
        fx.createPlan()
        val now = fx.source().situation()
        assertTrue(now.hasRuns && now.hasPlan)
        assertEquals(119, now.daysToRace)
        assertFalse(now.lowReadiness)
        fx.elevateRestingHr()
        assertTrue(fx.source().situation().lowReadiness)
    }
}
