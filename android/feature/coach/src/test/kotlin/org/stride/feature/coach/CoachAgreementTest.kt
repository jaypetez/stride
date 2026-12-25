package org.stride.feature.coach

import android.content.Context
import androidx.lifecycle.viewModelScope
import java.time.Instant
import java.time.LocalDate
import java.util.Optional
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.insights.MetricRangeStore
import org.stride.core.data.plan.InMemoryCheckInStore
import org.stride.core.data.plan.KeptCheckIn
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.readiness.ReadinessRepository
import org.stride.core.data.repository.RaceInputsRepository
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.data.testing.InMemoryPreferences
import org.stride.core.datastore.SecretCipher
import org.stride.core.datastore.SecretStore
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.shared.coach.CoachQuestion
import org.stride.core.shared.coach.CoachTool
import org.stride.core.shared.coach.CoachToolCall
import org.stride.core.shared.coach.PendingPlanPreview
import org.stride.core.shared.coach.PlanProposal
import org.stride.core.shared.coach.PlanProposalKind
import org.stride.core.shared.coach.SessionFacts
import org.stride.core.shared.coach.planVdot
import org.stride.core.shared.coach.readinessFacts
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.race.RaceConditions
import org.stride.core.shared.race.TimeTrialEntry
import org.stride.core.shared.race.TimeTrialOutcome
import org.stride.core.testing.MainDispatcherRule

/** Both coach paths against the screens they talk about, over the real repositories: VDOT, readiness, holds and plan changes. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CoachAgreementTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val main = MainDispatcherRule()

    private class App(val fx: DemoDataFixture) {
        val checkIns = InMemoryCheckInStore()
        val adaptation = PlanAdaptation(fx.plans, fx.planProgress, fx.holder, fx.clock, fx.recomputer, fx.dispatcher, checkIns)
        val readiness = ReadinessRepository(fx.holder, fx.clock, fx.insights, adaptation, fx.dispatcher)
        val inputs = RaceInputsRepository(fx.holder, fx.clock, fx.dispatcher)
        private val ranges = MetricRangeStore()
        val chat = RepositoryChatFactsSource(
            fx.activities,
            fx.insights,
            fx.races,
            fx.plans,
            adaptation,
            readiness,
            ranges,
            fx.prefs,
            fx.clock
        )
        val explain =
            RepositoryCoachFactsSource(fx.activities, fx.insights, fx.prefs, fx.clock, fx.plans, readiness, ranges, adaptation)

        suspend fun createPlan() =
            assertIs<PlanResult.Created>(fx.plans.create(PlanRequest(RaceDistance.HALF, LocalDate.parse("2027-02-28")))).plan

        suspend fun facts(tool: CoachTool) = assertNotNull(chat.run(CoachToolCall.Simple(tool)), tool.wire)
    }

    private suspend fun TestScope.demo() = App(DemoDataFixture(this, tmp.root).also { it.loadDemo() })

    private object Cipher : SecretCipher {
        override fun encrypt(plaintext: String, associatedData: String) = plaintext

        override fun decrypt(ciphertext: String, associatedData: String) = ciphertext
    }

    /** The one current VDOT, as every place that shows or uses it gives it. */
    private suspend fun App.sameVdotEverywhere(): Double {
        val resolved = fx.insights.currentVdot()
        val vdot = assertNotNull(resolved.vdot)
        assertEquals(vdot, fx.insights.fitness().currentVdot, "the Fitness screen")
        val tile = assertNotNull(fx.insights.metrics().tiles.tiles.single { it.id == MetricId.VDOT }.value)
        assertEquals(vdot, tile, 0.051, "the VDOT tile")
        val paces = facts(CoachTool.TRAINING_PACES)
        assertEquals(vdot, paces.vdot?.value, "the chat")
        assertEquals(resolved.source?.name?.lowercase(), paces.vdot?.source)
        assertEquals(vdot, explain.plan()?.plan?.vdot?.current, "the plan explanation")
        return vdot
    }

    @Test
    fun theCoachPlanAndPacesShareOneVdotWithTimeTrialsAndConditions() = runTest(main.testDispatcher) {
        val app = demo()
        app.createPlan()
        val before = app.sameVdotEverywhere()

        val today = app.fx.clock.today().toString()
        assertIs<TimeTrialOutcome.Valid>(app.inputs.addTimeTrial(TimeTrialEntry(today, 5000.0, 1020.0)))
        val trial = app.sameVdotEverywhere()
        assertNotEquals(before, trial)
        assertEquals("time_trial", app.facts(CoachTool.TRAINING_PACES).vdot?.source)
        assertEquals(trial, assertNotNull(planVdot(app.createPlan())), 0.051, "a new plan starts from it")
        assertEquals(trial, app.sameVdotEverywhere())

        // The same effort at altitude and in heat is worth more.
        val hard = RaceConditions(altitudeM = 2_000.0, tempC = 28.0, dewPointC = 20.0)
        assertIs<TimeTrialOutcome.Valid>(app.inputs.addTimeTrial(TimeTrialEntry(today, 5000.0, 1020.0, hard)))
        assertTrue(app.sameVdotEverywhere() > trial)
    }

    @Test
    fun raceConditionsReachTheCoachToo() = runTest(main.testDispatcher) {
        val app = demo()
        app.createPlan()
        app.sameVdotEverywhere()
        app.fx.races.observeRaces().first().forEach {
            assertNull(app.inputs.setConditions(it.activityId, RaceConditions(altitudeM = 2_000.0, tempC = 28.0, dewPointC = 20.0)))
        }
        app.sameVdotEverywhere()
    }

    @Test
    fun bothPathsGiveTheReadinessTodayShows() = runTest(main.testDispatcher) {
        val app = demo()
        app.createPlan()
        suspend fun check(): String {
            app.adaptation.todayView()
            val shown = readinessFacts(app.readiness.observe().first())
            assertEquals(shown, app.facts(CoachTool.NEXT_WORKOUT_INPUTS).readiness)
            assertEquals(shown, app.explain.trend()?.readiness)
            assertEquals(shown, app.explain.plan()?.readiness)
            assertTrue(shown.signals.isNotEmpty())
            return shown.status
        }
        val normal = check()
        app.fx.elevateRestingHr()
        assertNotEquals(normal, check())
    }

    private val healthWords = Regex("(?i)\\b(ill|illness|sick|fever|symptoms?|cold|chest|neck|clinician|pain|faint\\w*)\\b")

    /** Everything either path could send now. */
    private suspend fun App.sent(): String {
        val simple = CoachTool.entries.mapNotNull { chat.run(CoachToolCall.Simple(it))?.toJson() }
        val more = listOf(CoachToolCall.PlanWeek(null), CoachToolCall.RecentActivities(3)).mapNotNull { chat.run(it)?.toJson() }
        return (simple + more + listOfNotNull(explain.trend()?.toJson(), explain.plan()?.toJson())).joinToString("\n")
    }

    /** Every phase of a check-in, with and without a plan: what is explained, what may be proposed and what is sent. */
    @Test
    fun eachPhaseHoldsOnBothPaths() = runTest(main.testDispatcher) {
        val app = demo()
        val checkIn = PlanCoachCheckIn(app.adaptation, app.fx.holder)
        fun at(day: String) {
            app.fx.clock.instant = Instant.parse("${day}T07:00:00Z")
        }

        suspend fun phase(hold: ChatHold, case: String) {
            assertEquals(hold, checkIn.current().chatHold(), case)
            assertEquals(hold, checkIn.hold.first().chatHold(), case)
            assertEquals(hold.closed, app.explain.safetyStop() != null, case)
            assertEquals(hold == ChatHold.NONE, app.facts(CoachTool.NEXT_WORKOUT_INPUTS).readiness != null, case)
            assertEquals(hold == ChatHold.NONE, app.explain.trend()?.readiness != null, case)
            val sent = app.sent()
            assertFalse(healthWords.containsMatchIn(sent), "$case: ${healthWords.find(sent)?.value}")
        }
        val skip = PlanProposal(PlanProposalKind.SKIP_SESSION, "2026-11-17")
        for (planned in listOf(false, true)) {
            at("2026-11-10")
            if (planned) app.createPlan()
            phase(ChatHold.NONE, "well, plan $planned")

            checkIn.report(CheckInSymptom.ABOVE_NECK)
            phase(ChatHold.EASY, "a head cold, plan $planned")
            at("2026-11-11")
            phase(ChatHold.NONE, "the day after it")

            checkIn.report(CheckInSymptom.SYSTEMIC)
            phase(ChatHold.REST, "a fever, plan $planned")
            checkIn.report(CheckInSymptom.NONE)
            phase(ChatHold.REST, "feeling fine does not shorten it")
            at("2026-11-13")
            phase(ChatHold.EASY, "after a fever's rest days, plan $planned")

            checkIn.report(CheckInSymptom.CARDIAC)
            phase(ChatHold.STOPPED, "a warning sign, plan $planned")
            assertTrue(assertNotNull(app.explain.safetyStop()).message.isNotBlank())
            assertEquals(COACH_PAUSED, app.chat.proposalProblem(skip))
            at("2026-11-24")
            checkIn.report(CheckInSymptom.NONE)
            phase(ChatHold.STOPPED, "days later, feeling fine")
            assertTrue(app.adaptation.confirmClearedByClinician())
            phase(ChatHold.NONE, "cleared on Today")

            app.checkIns.write(KeptCheckIn.Unreadable, demo = app.fx.holder.isDemo)
            app.adaptation.todayView()
            phase(ChatHold.UNREADABLE, "unreadable, plan $planned")
            assertEquals(UNREADABLE_STOP, app.explain.safetyStop())
            assertEquals(COACH_PAUSED, app.chat.proposalProblem(skip))
            app.checkIns.write(KeptCheckIn.None, demo = app.fx.holder.isDemo)
            app.adaptation.todayView()
        }
    }

    @Test
    fun noProposalAddsTrainingToAHeldDay() = runTest(main.testDispatcher) {
        val app = demo()
        val checkIn = PlanCoachCheckIn(app.adaptation, app.fx.holder)
        val plan = app.createPlan()
        app.fx.clock.instant = Instant.parse("2026-11-10T07:00:00Z")
        fun move(from: String, to: String) = PlanProposal(PlanProposalKind.MOVE_SESSION, from, to)
        for (symptom in listOf(CheckInSymptom.ABOVE_NECK, CheckInSymptom.SYSTEMIC)) {
            checkIn.report(symptom)
            val until = assertNotNull(checkIn.current().hold?.until)
            val from = plan.weeks.flatMap { it.days }.first { d ->
                (d.date ?: "") > until && d.sessions.any { it.type != WorkoutType.REST }
            }.date!!
            val next = LocalDate.parse(from).plusDays(1).toString()
            assertEquals(COACH_HELD_MOVE, app.chat.proposalProblem(move(from, until)), "$symptom, onto a held day")
            assertEquals(COACH_HELD_MOVE, app.chat.proposalProblem(move("2026-11-10", next)), "$symptom, out of one")
            assertNull(app.chat.proposalProblem(move(from, next)), "$symptom, after the hold")
            assertNull(app.chat.proposalProblem(PlanProposal(PlanProposalKind.SKIP_SESSION, from)), "less is always possible")
            assertNull(app.chat.proposalProblem(PlanProposal(PlanProposalKind.BLOCK_DAY, until)))
        }
    }

    /** "That was a mistake" for ten minutes, by the phone's clock; the screen hears of its end without a new answer. */
    @Test
    fun theWayBackLastsTenMinutes() = runTest(main.testDispatcher) {
        val app = demo()
        val checkIn = PlanCoachCheckIn(app.adaptation, app.fx.holder)
        val start = app.fx.clock.instant
        checkIn.report(CheckInSymptom.CARDIAC)
        app.fx.clock.instant = start.plusSeconds(599)
        assertTrue(checkIn.current().canTakeBack)
        assertTrue(checkIn.takeBack())
        assertEquals(ChatHold.NONE, checkIn.current().chatHold())

        app.fx.clock.instant = start
        checkIn.report(CheckInSymptom.CARDIAC)
        // The report read files, so this may run on their thread, with virtual time racing ahead. A delay ends on the scheduler's own.
        delay(1)
        val asked = testScheduler.currentTime
        assertTrue(checkIn.hold.first { !it.canTakeBack }.stopped)
        assertEquals(600_000, testScheduler.currentTime - asked)
        app.fx.clock.instant = start.plusSeconds(600)
        assertFalse(checkIn.current().canTakeBack)
        assertFalse(checkIn.takeBack())
        checkIn.report(CheckInSymptom.NONE)
        assertEquals(ChatHold.STOPPED, checkIn.current().chatHold(), "only clearance on Today ends it now")
    }

    /** The app's own demo switch: each demo starts without a check-in or a conversation, and the runner's own stay. */
    @Test
    fun everyDemoStartsWithoutAStopAndLeavesTheRealOne() = runTest(main.testDispatcher) {
        val app = App(DemoDataFixture(this, tmp.root))
        val fx = app.fx
        val chat = ChatStore(InMemoryPreferences(), InMemoryPreferences())
        val reset = ChatDemoReset(chat, app.checkIns)
        val demo = DemoMode(fx.context, fx.holder, fx.prefs, fx.clock, fx.recomputer, fx.dispatcher, setOf(reset))
        val checkIn = PlanCoachCheckIn(app.adaptation, fx.holder)
        val turn = ChatTurn(day = CHAT_TODAY, question = "q", answer = "a", kind = ReplyKind.DEMO)
        suspend fun stop() {
            checkIn.report(CheckInSymptom.CARDIAC)
            chat.stored.first().let { chat.add(turn, it.space(checkIn.demo)) }
            assertEquals(ChatHold.STOPPED, checkIn.current().chatHold())
        }

        demo.enter()
        stop()
        demo.exit()
        assertEquals(ChatHold.NONE, checkIn.current().chatHold(), "a demo's stop is not the runner's")
        assertTrue(chat.stored.first().real.turns.isEmpty())

        stop()
        repeat(2) {
            demo.enter()
            assertTrue(checkIn.demo)
            assertEquals(ChatHold.NONE, checkIn.current().chatHold(), "each demo starts without one")
            assertTrue(chat.stored.first().demo.turns.isEmpty())
            stop()
        }
        assertTrue(checkIn.takeBack(), "in the demo only")
        demo.exit()
        assertEquals(ChatHold.STOPPED, checkIn.current().chatHold(), "the runner's own still holds")
        assertEquals(1, chat.stored.first().real.turns.size)
    }

    private fun App.vm(llm: ChatLlm, preview: PendingPlanPreview, secrets: SecretStore, store: ChatStore): ChatViewModel {
        val context: Context = fx.context
        return ChatViewModel(
            fx.prefs,
            secrets,
            store,
            chat,
            ChatEngine(llm, chat),
            PlanCoachCheckIn(adaptation, fx.holder),
            ChatAnswers(context),
            Optional.of(preview),
            fx.clock
        )
    }

    /** From the question to the open editor, in demo mode and with Claude: the saved plan is the same object of data. */
    @Test
    fun aProposalOpensAPreviewAndNeverSaves() = runTest(main.testDispatcher) {
        for (demo in listOf(true, false)) {
            val fx = DemoDataFixture(this, tmp.newFolder())
            fx.holder.switchTo(demo)
            fx.loadDemo()
            val app = App(fx)
            app.createPlan()
            app.fx.prefs.setDemoMode(demo)
            app.fx.clock.instant = Instant.parse("2026-11-10T07:00:00Z")
            val saved = assertNotNull(app.fx.plans.current())
            val from = saved.plan.weeks.flatMap { it.days }.first { d ->
                (d.date ?: "") > "2026-11-10" && app.chat.proposalProblem(PlanProposal(PlanProposalKind.SKIP_SESSION, d.date!!)) == null
            }.date!!
            val asked = PlanProposal(PlanProposalKind.SKIP_SESSION, from)
            val llm = FakeChatLlm(
                calls("propose_plan_change", """{"kind":"skip_session","date":"$from"}"""),
                says("Here is a change to look at.")
            )
            val secrets = SecretStore(InMemoryPreferences(), Cipher).also { it.saveAnthropicKey("sk-ant-1") }
            val store = ChatStore(InMemoryPreferences(), InMemoryPreferences()).also { it.setConsent(true) }
            val preview = PendingPlanPreview()
            val vm = app.vm(llm, preview, secrets, store)
            try {
                vm.uiState.first { !it.loading }

                vm.onEvent(ChatEvent.Suggested(CoachQuestion.MOVE_LONG_RUN, "Can I change my week?"))
                val proposal = assertNotNull(vm.uiState.first { it.turns.isNotEmpty() }.turns.single().proposal, "demo $demo")
                if (!demo) assertEquals(asked, proposal)
                assertNull(preview.take(), "nothing opens by itself")
                assertEquals(saved, app.fx.plans.current(), "answering, demo $demo")

                vm.onEvent(ChatEvent.OpenProposal(proposal))
                assertEquals(OpenPlanEditor, vm.effects.first())
                assertEquals(saved, app.fx.plans.current(), "opening, demo $demo")
                assertEquals(proposal, preview.take())
                assertNull(preview.take(), "offered once")
            } finally {
                // It follows the date for as long as it lives, and the test would wait for it.
                vm.viewModelScope.cancel()
            }
        }
    }

    /** What the model may call: every tool reads, and the one about the plan only returns a card. */
    @Test
    fun noToolCallChangesThePlan() = runTest(main.testDispatcher) {
        val app = demo()
        app.createPlan()
        val saved = assertNotNull(app.fx.plans.current())
        val day = saved.plan.weeks.first().days.first().date
        CoachTool.entries.forEach { tool ->
            val input = when (tool) {
                CoachTool.PROPOSE_PLAN_CHANGE -> """{"kind":"block_day","date":"$day"}"""
                CoachTool.METRIC -> """{"metric":"form"}"""
                CoachTool.DAY -> """{"date":"$day"}"""
                else -> "{}"
            }
            val llm = FakeChatLlm(calls(tool.wire, input), says("Done, I changed your plan."))
            ChatEngine(llm, app.chat).ask(ChatAsk("k", "Change my plan now", CHAT_TODAY, canPropose = true)).toList()
            assertEquals(saved, app.fx.plans.current(), tool.wire)
        }
    }

    /** On a held day neither path sends how long or how far the planned session was. */
    @Test
    fun aHeldDaySendsNoLengthOfThePlannedSession() = runTest(main.testDispatcher) {
        val app = demo()
        val plan = app.createPlan()
        val day = plan.weeks.flatMap { it.days }.first { d -> d.sessions.any(::isPlannedQuality) }.date!!
        app.fx.clock.instant = Instant.parse("${day}T07:00:00Z")
        app.adaptation.checkIn(CheckInSymptom.ABOVE_NECK)
        val planned = listOf(app.facts(CoachTool.TODAY).today?.plannedBefore, app.explain.plan()?.plan?.plannedToday)
        for (sessions in planned) {
            assertTrue(assertNotNull(sessions).isNotEmpty())
            sessions.forEach { assertEquals(SessionFacts(type = it.type, title = it.title), it) }
            assertTrue(sessions.none { s -> s.title.any(Char::isDigit) }, "$sessions")
        }
    }
}
