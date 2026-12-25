package org.stride.feature.coach

import android.content.Context
import androidx.lifecycle.viewModelScope
import java.time.Instant
import java.time.LocalDate
import java.util.Optional
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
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
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.RaceDistance
import org.stride.core.shared.coach.CoachQuestion
import org.stride.core.shared.coach.CoachTool
import org.stride.core.shared.coach.CoachToolCall
import org.stride.core.shared.coach.PendingPlanPreview
import org.stride.core.shared.coach.PlanProposal
import org.stride.core.shared.coach.PlanProposalKind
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

    @Test
    fun noTrainingAndNoPlanChangeWhileACheckInHolds() = runTest(main.testDispatcher) {
        val app = demo()
        val checkIn = PlanCoachCheckIn(app.adaptation, app.fx.holder)
        app.fx.clock.instant = Instant.parse("2026-11-10T07:00:00Z")
        val skip = PlanProposal(PlanProposalKind.SKIP_SESSION, "2026-11-14")
        for (planned in listOf(false, true)) {
            if (planned) app.createPlan()
            assertNull(app.explain.safetyStop())
            for (symptom in CheckInSymptom.entries.filter { it != CheckInSymptom.NONE }) {
                checkIn.report(symptom)
                val case = "$symptom, plan $planned"
                assertEquals(IllnessKind.valueOf(symptom.name), checkIn.hold.first(), case)
                val stop = assertNotNull(app.explain.safetyStop(), case)
                assertEquals(symptom == CheckInSymptom.CARDIAC, stop.cardiac, case)
                assertTrue(stop.message.isNotBlank(), case)
                assertEquals(RepositoryChatFactsSource.HELD, app.chat.proposalProblem(skip), case)
            }
            checkIn.report(CheckInSymptom.NONE)
            assertEquals(IllnessKind.NONE, checkIn.current())
            assertNull(app.explain.safetyStop())
        }
        assertNotEquals(RepositoryChatFactsSource.HELD, app.chat.proposalProblem(skip))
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
            assertEquals(IllnessKind.CARDIAC, checkIn.hold.first())
        }

        demo.enter()
        stop()
        demo.exit()
        assertEquals(IllnessKind.NONE, checkIn.hold.first(), "a demo's stop is not the runner's")
        assertTrue(chat.stored.first().real.turns.isEmpty())

        stop()
        repeat(2) {
            demo.enter()
            assertTrue(checkIn.demo)
            assertEquals(IllnessKind.NONE, checkIn.hold.first(), "each demo starts without one")
            assertTrue(chat.stored.first().demo.turns.isEmpty())
            stop()
        }
        checkIn.report(CheckInSymptom.NONE)
        demo.exit()
        assertEquals(IllnessKind.CARDIAC, checkIn.hold.first(), "the runner's own still holds")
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
}
