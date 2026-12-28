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
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.SHORT_LONG_RUN_NOTE
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.science.plan.planSessions
import org.stride.core.shared.coach.ChatFacts
import org.stride.core.shared.coach.ChatScreening
import org.stride.core.shared.coach.CoachQuestion
import org.stride.core.shared.coach.CoachTool
import org.stride.core.shared.coach.CoachToolCall
import org.stride.core.shared.coach.PlanDayFacts
import org.stride.core.shared.coach.PlanWeekFacts
import org.stride.core.shared.coach.SessionFacts
import org.stride.core.shared.coach.checkChatReply
import org.stride.core.shared.coach.screenChatText
import org.stride.core.shared.coach.suggestQuestions
import org.stride.core.shared.metrics.MetricId

/** The chat over the real repositories and the demo season (RVP): every tool, and every scripted answer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ChatDemoTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun DemoDataFixture.adaptation() = PlanAdaptation(plans, planProgress, holder, clock, recomputer, dispatcher)

    private fun DemoDataFixture.source(adaptation: PlanAdaptation = adaptation()): RepositoryChatFactsSource {
        val today = todayRepository(adaptation = adaptation)
        val readiness = ReadinessRepository(holder, clock, recoveryRepository(adaptation), adaptation, dispatcher)
        return RepositoryChatFactsSource(activities, insights, races, plans, today, readiness, MetricRangeStore(), prefs, clock)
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
                if (question == CoachQuestion.THIS_METRIC) {
                    val perUnit = if (units == UnitSystem.IMPERIAL) "/mi, easy" else "/km, easy"
                    assertTrue("Threshold pace " in answer && perUnit in answer && "Estimated " in answer, answer)
                }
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
        assertEquals(listOf(COACH_PAUSED), today().adaptations, "why stays on the phone")
        assertTrue(checkIn.hold.first().stopped, "reading the facts must not lift the halt")

        checkIn.report(CheckInSymptom.NONE)
        assertTrue(checkIn.current().stopped, "feeling fine is not clearance")
        assertTrue(checkIn.takeBack())
        assertFalse(checkIn.current().stopped)
        assertFalse(today().halted)
    }

    /** Under a hold every scripted answer ends with what the hold leaves, and gives no pace but the easy one. */
    @Test
    fun everyScriptedAnswerKeepsToTheHold() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        fx.createPlan()
        fx.clock.instant = Instant.parse("2026-11-10T07:00:00Z")
        val adaptation = fx.adaptation()
        val source = fx.source(adaptation)
        val answers = ChatAnswers(fx.context)
        for ((symptom, hold) in listOf(CheckInSymptom.ABOVE_NECK to ChatHold.EASY, CheckInSymptom.SYSTEMIC to ChatHold.REST)) {
            adaptation.checkIn(symptom)
            assertEquals(hold, adaptation.holdToday().chatHold())
            assertTrue(source.situation().held)
            CoachQuestion.entries.forEach { question ->
                val facts = question.calls.map { assertNotNull(source.run(it), question.name) }
                val answer = answers.scripted(question, facts, hold)
                assertEquals(emptyList(), checkChatReply(answer, facts).removed, "$question, $hold: $answer")
                assertTrue(answer.endsWith(fx.context.getString(assertNotNull(heldRes(hold)))), answer)
                val zones = facts.flatMap { f -> f.paces?.paces.orEmpty() + f.plan?.paces?.paces.orEmpty() }.map { it.zone }.toSet()
                assertTrue(zones.all { it == "E" } && (hold == ChatHold.EASY || zones.isEmpty()), "$question, $hold: $zones")
            }
            val paces = assertNotNull(source.run(CoachToolCall.Simple(CoachTool.TRAINING_PACES)))
            assertEquals(if (hold == ChatHold.EASY) 1 else null, paces.paces?.paces?.size)
            assertNull(source.run(CoachToolCall.Simple(CoachTool.PACE_ZONES))?.paceZones)
        }
    }

    /** #1223: the week's long run is still found when it was cut under an easy run, and the answer says what it was. */
    @Test
    fun aShortLongRunIsStillTheLongRunAskedAbout() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val easy = SessionFacts(type = "easy", title = "Easy run (62 min)", distance = 9.4)
        val cut = SessionFacts(type = "easy", title = "Easy run (55 min)", note = SHORT_LONG_RUN_NOTE, distance = 8.6)
        val days = listOf(PlanDayFacts("2026-11-13", "Friday", listOf(easy)), PlanDayFacts("2026-11-15", "Sunday", listOf(cut)))
        val week = PlanWeekFacts(week = 2, weeksTotal = 12, phase = "base", weekFocus = "Easy running", weekDistance = 40.0, days = days)
        val facts = listOf(ChatFacts(tool = "get_plan_week", asOf = "2026-11-10", distanceUnit = "km", planWeek = week))
        val answer = ChatAnswers(fx.context).scripted(CoachQuestion.LONG_RUN, facts)
        assertTrue(answer.startsWith("Sunday: Easy run (55 min), 8.6 km, was the week's long run, made shorter."), answer)
        assertFalse("62 min" in answer, answer)
        assertEquals(emptyList(), checkChatReply(answer, facts).removed)
    }

    /** #1271: around a race a check-in holds, no goal time and no race week question; the facts say not to race. */
    @Test
    fun aHeldRaceIsNotCoachedTowards() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val race = LocalDate.parse("2027-02-28")
        assertIs<PlanResult.Created>(fx.plans.create(PlanRequest(RaceDistance.HALF, race, goalTimeSec = 6_300.0)))
        val answers = ChatAnswers(fx.context)
        val goal = listOf("Goal time")
        for (day in listOf(race.minusDays(1), race)) {
            fx.clock.instant = Instant.parse("${day}T07:00:00Z")
            val adaptation = fx.adaptation()
            val source = fx.source(adaptation)
            suspend fun plan() = assertNotNull(source.run(CoachToolCall.Simple(CoachTool.PLAN_CONTEXT)))
            assertTrue(CoachQuestion.RACE_WEEK in suggestQuestions(source.situation()), "$day, healthy")
            assertTrue(goal.all { it in answers.fromFacts(listOf(plan())) }, "$day, healthy")
            assertNull(plan().note)
            suspend fun week() = assertNotNull(source.run(CoachToolCall.PlanWeek(null)))
            assertTrue("Race week" in assertNotNull(week().planWeek).weekFocus, "$day, healthy")

            for (answer in listOf<suspend () -> Unit>(
                { adaptation.checkIn(CheckInSymptom.SYSTEMIC) },
                { adaptation.checkInPain(PainReport(PainArea.KNEE, PainSeverity.SEVERE, changesStride = false, since = "$day")) }
            )) {
                answer()
                val asked = suggestQuestions(source.situation())
                assertTrue(CoachQuestion.RACE_WEEK !in asked && CoachQuestion.RACE_GOAL !in asked, "$day: $asked")
                val facts = plan()
                assertNull(facts.goal?.goalTime)
                val text = answers.scripted(CoachQuestion.RACE_WEEK, listOf(facts), adaptation.holdToday().chatHold())
                assertTrue("Do not race while you are recovering." in text && goal.none { it in text }, text)
                assertEquals(emptyList(), checkChatReply(text, listOf(facts)).removed)
                // #1275: no focus that works towards the race, in either place that names the week.
                val both = answers.fromFacts(listOf(facts, week()))
                assertTrue("Race week" !in both && "Plan week" in both && ": ." !in both, both)
                adaptation.deleteAnswers()
            }
        }
        // #1275: what is reported after the race does not hold it.
        val run = planSessions(assertNotNull(fx.plans.plan.first())).first { it.session.type == WorkoutType.RACE }
        fx.planProgress.mark(run.key, PlanProgressAction.DONE)
        for (symptom in listOf(CheckInSymptom.SYSTEMIC, CheckInSymptom.ABOVE_NECK)) {
            val adaptation = fx.adaptation()
            val source = fx.source(adaptation)
            adaptation.checkIn(symptom)
            val facts = assertNotNull(source.run(CoachToolCall.Simple(CoachTool.PLAN_CONTEXT)))
            assertNotNull(facts.goal?.goalTime)
            assertNull(facts.note)
            val said = answers.fromFacts(listOf(facts, assertNotNull(source.run(CoachToolCall.PlanWeek(null)))))
            assertTrue("Race week" !in said && "Do not race" !in said, said)
            assertTrue(CoachQuestion.RACE_WEEK !in suggestQuestions(source.situation()))
            adaptation.deleteAnswers()
        }
    }

    /** The same hard day as a fever's last rest day, its first and last easy day, and the day after it. */
    @Test
    fun aFeversDaysAreRestThenEasyInEveryFact() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val plan = fx.createPlan().plan
        val hard = LocalDate.parse(plan.weeks.flatMap { it.days }.first { d -> d.sessions.any(::isPlannedQuality) }.date)
        val adaptation = fx.adaptation()
        val source = fx.source(adaptation)
        fun at(day: LocalDate) {
            fx.clock.instant = Instant.parse("${day}T09:00:00Z")
        }

        suspend fun dayTypes(): List<String> =
            source.run(CoachToolCall.Day(hard.toString()))?.let { it.day?.sessions ?: it.today?.sessions }.orEmpty().map { it.type }
        for (since in 1L..4L) {
            at(hard.minusDays(since))
            adaptation.checkIn(CheckInSymptom.SYSTEMIC)
            // Asked the day before as well, about tomorrow.
            for (asked in listOf(hard.minusDays(1), hard)) {
                at(asked)
                val week = assertNotNull(source.run(CoachToolCall.PlanWeek(null)))
                val inWeek = week.planWeek?.days.orEmpty().firstOrNull { it.date == hard.toString() }?.sessions.orEmpty().map { it.type }
                val held = since < 4L
                // From the day before, day four is already past the hold's last day, so it is hard again.
                val types = dayTypes()
                val why = "$since days on, asked $asked: $types, $inWeek"
                if (since == 1L) assertTrue(types.isEmpty(), why)
                if (since == 2L || since == 3L) assertEquals(listOf("easy"), types, why)
                if (held) assertTrue(inWeek.all { it == "easy" }, why) else assertTrue(types.any { it != "easy" }, why)
            }
            val inputs = assertNotNull(source.run(CoachToolCall.Simple(CoachTool.NEXT_WORKOUT_INPUTS)))
            if (since < 4L) assertNull(inputs.readiness, "a score that knows nothing of the check-in")
            adaptation.deleteCheckIn()
        }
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
