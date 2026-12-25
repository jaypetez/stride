package org.stride.feature.coach

import androidx.test.core.app.ApplicationProvider
import java.util.Optional
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.testing.InMemoryPreferences
import org.stride.core.datastore.SecretCipher
import org.stride.core.datastore.SecretStore
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind
import org.stride.core.shared.coach.AnswerStyle
import org.stride.core.shared.coach.ChatUsage
import org.stride.core.shared.coach.CoachPlanPreview
import org.stride.core.shared.coach.CoachQuestion
import org.stride.core.shared.coach.CoachTool
import org.stride.core.shared.coach.CoachToolCall
import org.stride.core.shared.coach.PendingPlanPreview
import org.stride.core.shared.coach.PlanProposal
import org.stride.core.shared.coach.PlanProposalKind
import org.stride.core.shared.coach.chatCostNanoUsd
import org.stride.core.testing.FakeStrideClock
import org.stride.core.testing.MainDispatcherRule

/** Consent, screening, demo mode, spending and history of the chat (RVP). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ChatViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private object Cipher : SecretCipher {
        override fun encrypt(plaintext: String, associatedData: String) = "enc:" + plaintext.reversed()

        override fun decrypt(ciphertext: String, associatedData: String) = ciphertext.removePrefix("enc:").reversed()
    }

    private class Env(
        val llm: FakeChatLlm = FakeChatLlm(),
        val source: FakeChatFacts = FakeChatFacts(),
        val checkIn: CoachCheckIn = FakeCheckIn(),
        val preview: CoachPlanPreview? = null
    ) {
        private val realFile = InMemoryPreferences()
        private val demoFile = InMemoryPreferences()
        val prefs = UserPreferences(InMemoryPreferences())
        val secrets = SecretStore(InMemoryPreferences(), Cipher)
        val store get() = ChatStore(realFile, demoFile)
        val clock = FakeStrideClock()
        val fakeCheckIn get() = checkIn as FakeCheckIn
        val reported get() = fakeCheckIn.reported

        fun vm() = ChatViewModel(
            prefs,
            secrets,
            store,
            source,
            ChatEngine(llm, source),
            checkIn,
            ChatAnswers(ApplicationProvider.getApplicationContext()),
            Optional.ofNullable(preview),
            clock
        )

        /** As `DemoMode` does it: the data first, then the setting. */
        suspend fun demo(on: Boolean) {
            (checkIn as? FakeCheckIn)?.side?.value = on
            if (on) store.startDemo()
            prefs.setDemoMode(on)
        }

        suspend fun realFile() = realFile.data.first()

        suspend fun turnedOn(): Env {
            secrets.saveAnthropicKey("sk-ant-1")
            store.setConsent(true)
            return this
        }
    }

    private suspend fun TestScope.ask(vm: ChatViewModel, question: String) {
        vm.uiState.first { !it.loading }
        vm.onEvent(ChatEvent.InputChanged(question))
        vm.onEvent(ChatEvent.Send)
        advanceUntilIdle()
    }

    @Test
    fun offUntilTheRunnerAcceptsAndAddsAKey() = runTest(main.testDispatcher) {
        val env = Env()
        val vm = env.vm()
        assertFalse(vm.uiState.first { !it.loading }.enabled)
        ask(vm, "How is my fitness?")
        assertTrue(env.llm.bodies.isEmpty())

        vm.onEvent(ChatEvent.KeyChanged("sk-ant-1"))
        vm.onEvent(ChatEvent.TurnOn)
        assertNotNull(vm.uiState.value.setup.error, "the note must be accepted first")
        vm.onEvent(ChatEvent.Accepted(true))
        vm.onEvent(ChatEvent.KeyChanged("sk ant"))
        vm.onEvent(ChatEvent.TurnOn)
        assertEquals(R.string.coach_error_key_characters, vm.uiState.value.setup.error?.res)
        vm.onEvent(ChatEvent.KeyChanged("sk-ant-1"))
        vm.onEvent(ChatEvent.TurnOn)
        vm.uiState.first { it.enabled }
        assertEquals("sk-ant-1", env.secrets.anthropicKey())
        assertEquals("", vm.uiState.value.setup.keyInput)
        assertFalse(env.prefs.current().coachEnabled, "the explanations have their own switch")
    }

    @Test
    fun theExplanationsConsentIsNotTheChats() = runTest(main.testDispatcher) {
        val env = Env()
        env.secrets.saveAnthropicKey("k")
        env.prefs.setCoachEnabled(true)
        val vm = env.vm()
        val state = vm.uiState.first { !it.loading }
        assertFalse(state.enabled)
        assertTrue(state.explainOnly)
        ask(vm, "How is my fitness?")
        assertTrue(env.llm.bodies.isEmpty())

        // Turning the chat on and off again leaves the explanations and their key alone.
        vm.onEvent(ChatEvent.Accepted(true))
        vm.onEvent(ChatEvent.TurnOn)
        vm.uiState.first { it.enabled }
        vm.onEvent(ChatEvent.TurnOff)
        advanceUntilIdle()
        assertFalse(env.store.stored.first().consent)
        assertEquals("k", env.secrets.anthropicKey())
        assertTrue(env.prefs.current().coachEnabled)
    }

    @Test
    fun turningOffDeletesAKeyNothingElseUses() = runTest(main.testDispatcher) {
        val env = Env().turnedOn()
        val vm = env.vm()
        vm.uiState.first { it.enabled }
        vm.onEvent(ChatEvent.TurnOff)
        advanceUntilIdle()
        assertNull(env.secrets.anthropicKey())
        assertFalse(vm.uiState.value.enabled)
    }

    @Test
    fun answersFromFactsAndCountsTheCost() = runTest(main.testDispatcher) {
        val env = Env(FakeChatLlm(calls("get_training_load"), says("Your fitness is 52.4. Run 95 km."))).turnedOn()
        env.store.setStyle(AnswerStyle.BRIEF)
        val vm = env.vm()
        ask(vm, "How is my fitness?")
        val state = vm.uiState.value
        assertNull(state.pending)
        val turn = state.turns.single()
        assertEquals(ReplyKind.COACH, turn.kind)
        assertEquals("Your fitness is 52.4.", turn.answer)
        assertEquals(1, turn.removed)
        assertEquals(listOf(FITNESS), turn.facts, "what was sent can be read back")
        assertEquals(1, state.questions)
        val expected = chatCostNanoUsd(ChatUsage(inputTokens = 1_000)) + chatCostNanoUsd(ChatUsage(outputTokens = 100))
        assertEquals(expected, state.spentNanoUsd)
        assertEquals(expected, state.nextQuestionNanoUsd)
        assertContains(env.llm.bodies.first().toString(), "one to three short sentences")
    }

    @Test
    fun aRedFlagSendsNothingAndHaltsForTheDay() = runTest(main.testDispatcher) {
        val env = Env(checkIn = FakeCheckIn(reasons = listOf("Stop training today."))).turnedOn()
        val vm = env.vm()
        ask(vm, "I had chest pain today, can I still do my intervals?")
        assertTrue(env.llm.bodies.isEmpty())
        assertTrue(env.source.calls.isEmpty())
        assertEquals(listOf(CheckInSymptom.CARDIAC), env.reported)
        val state = vm.uiState.value
        assertTrue(state.halted)
        assertEquals(ReplyKind.SAFETY, state.turns.single().kind)
        assertContains(state.turns.single().answer, "Stop training today.")

        ask(vm, "How is my fitness?")
        assertTrue(env.llm.bodies.isEmpty(), "nothing is answered while halted")

        // A new screen on the same day is still halted; the runner can clear it.
        val again = env.vm()
        assertTrue(again.uiState.first { !it.loading }.halted)
        again.onEvent(ChatEvent.ClearHalt)
        advanceUntilIdle()
        assertFalse(again.uiState.value.halted)
        assertEquals(CheckInSymptom.NONE, env.reported.last())
    }

    @Test
    fun theHaltStandsWhenTheCheckInFails() = runTest(main.testDispatcher) {
        val env = Env(checkIn = FakeCheckIn(fails = true)).turnedOn()
        val vm = env.vm()
        ask(vm, "I fainted")
        assertTrue(vm.uiState.value.halted)
        assertEquals(ReplyKind.SAFETY, vm.uiState.value.turns.single().kind)
    }

    @Test
    fun aHaltFromTheTodayScreenClosesTheChatToo() = runTest(main.testDispatcher) {
        val env = Env().turnedOn()
        env.fakeCheckIn.real.value = IllnessKind.CARDIAC
        val vm = env.vm()
        ask(vm, "How is my fitness?")
        assertTrue(vm.uiState.value.halted)
        assertTrue(env.llm.bodies.isEmpty())
    }

    @Test
    fun illnessAndPainStayOnThePhoneAndAreNeverSentLater() = runTest(main.testDispatcher) {
        val env = Env(FakeChatLlm(says("Steady."), says("Steady."))).turnedOn()
        val vm = env.vm()
        ask(vm, "My knee pain is back")
        assertTrue(env.llm.bodies.isEmpty() && env.reported.isEmpty())
        assertFalse(vm.uiState.value.halted)
        ask(vm, "How is my week?")
        assertFalse("knee" in env.llm.bodies.single().toString())

        ask(vm, "I have a fever, should I run?")
        assertEquals(listOf(CheckInSymptom.SYSTEMIC), env.reported)
        assertEquals(ReplyKind.SAFETY, vm.uiState.value.turns.last().kind)
        assertEquals(IllnessKind.SYSTEMIC, vm.uiState.value.hold)
        ask(vm, "How is my fitness?")
        assertEquals(1, env.llm.bodies.size, "no training talk while ill")

        vm.onEvent(ChatEvent.ClearHalt)
        advanceUntilIdle()
        ask(vm, "How is my fitness?")
        assertFalse("fever" in env.llm.bodies.last().toString())
        assertEquals(2, env.llm.bodies.size)
    }

    /** Every kind of check-in, in demo mode too, and on a screen that has not heard of it yet. */
    @Test
    fun noAnswerWhileACheckInHolds() = runTest(main.testDispatcher) {
        for (kind in IllnessKind.entries.filter { it != IllnessKind.NONE }) {
            for (demo in listOf(false, true)) {
                var now = IllnessKind.NONE
                val checkIn = object : CoachCheckIn {
                    override val demo = demo
                    override val hold = flowOf(IllnessKind.NONE)

                    override suspend fun current() = now

                    override suspend fun report(symptom: CheckInSymptom) = emptyList<String>()
                }
                val env = Env(checkIn = checkIn, preview = PendingPlanPreview()).turnedOn()
                env.prefs.setDemoMode(demo)
                val vm = env.vm()
                vm.uiState.first { !it.loading }
                now = kind
                ask(vm, "Can I move my long run?")
                assertTrue(env.llm.bodies.isEmpty() && env.source.calls.isEmpty(), "$kind, demo $demo")
                assertTrue(vm.uiState.value.turns.isEmpty() && vm.uiState.value.pending == null)
            }
        }
    }

    @Test
    fun aCheckInMadeMeanwhileEndsTheAnswer() = runTest(main.testDispatcher) {
        val checkIn = FakeCheckIn()
        val env = Env(checkIn = checkIn).turnedOn()
        env.llm.endless = flow {
            emit(ChatLlmEvent.Text("Your fitness is 52.4. "))
            delay(1_000)
            checkIn.real.value = IllnessKind.ABOVE_NECK
            says("Go and run hard.").forEach { emit(it) }
        }
        val vm = env.vm()
        ask(vm, "How is my fitness?")
        assertTrue(vm.uiState.value.halted)
        assertNull(vm.uiState.value.pending)
        assertTrue(vm.uiState.value.turns.isEmpty())
    }

    @Test
    fun demoModeNeverUsesTheNetworkOrTheKey() = runTest(main.testDispatcher) {
        val env = Env().turnedOn()
        env.demo(true)
        val vm = env.vm()
        ask(vm, "How is my fitness?")
        vm.onEvent(ChatEvent.Suggested(CoachQuestion.PACES, "What are my training paces?"))
        advanceUntilIdle()
        ask(vm, "Tell me a joke")
        assertTrue(env.llm.bodies.isEmpty())
        val turns = vm.uiState.value.turns
        assertEquals(3, turns.size)
        assertTrue(turns.all { it.kind == ReplyKind.DEMO })
        assertContains(turns.first().answer, "52.4")
        assertEquals(0, vm.uiState.value.questions)
        assertTrue(env.store.stored.first().real.turns.isEmpty(), "the demo's conversation is kept apart")

        ask(vm, "I had chest pain")
        assertTrue(vm.uiState.value.halted, "the safety screen runs in demo mode too")
    }

    /** Whether the check-in takes the answer or not, and after a restart (a new screen over the same files). */
    @Test
    fun aStopInADemoStaysInThatDemo() = runTest(main.testDispatcher) {
        for (fails in listOf(false, true)) {
            val env = Env(FakeChatLlm(says("Steady.")), checkIn = FakeCheckIn(fails = fails)).turnedOn()
            val before = env.realFile()
            env.demo(true)
            val vm = env.vm()
            ask(vm, "I had chest pain")
            assertTrue(vm.uiState.value.halted, "fails $fails")
            val restarted = env.vm()
            assertTrue(restarted.uiState.first { !it.loading }.halted, "the demo is still on after a restart")
            assertEquals(1, restarted.uiState.value.turns.size)
            assertEquals(before, env.realFile(), "nothing of a demo is written to the runner's own file")

            env.demo(false)
            for (real in listOf(vm, env.vm())) {
                val state = real.uiState.first { !it.loading && !it.demo }
                assertFalse(state.halted, "fails $fails")
                assertTrue(state.turns.isEmpty() && state.pending == null)
            }
            ask(vm, "How is my week?")
            assertEquals(ReplyKind.COACH, vm.uiState.value.turns.single().kind)
        }
    }

    @Test
    fun aRealStopIsNeitherClearedNorHiddenByADemo() = runTest(main.testDispatcher) {
        for (fails in listOf(false, true)) {
            val env = Env(checkIn = FakeCheckIn(fails = fails)).turnedOn()
            val vm = env.vm()
            ask(vm, "I fainted")
            assertTrue(vm.uiState.value.halted)

            env.demo(true)
            assertFalse(vm.uiState.first { it.demo }.halted, "the demo is not the runner")
            assertTrue(vm.uiState.value.turns.isEmpty(), "nor shows what they wrote")
            ask(vm, "How is my fitness?")
            assertEquals(ReplyKind.DEMO, vm.uiState.value.turns.single().kind)
            // Stopped and cleared in the demo: only the demo's.
            ask(vm, "I had chest pain")
            vm.onEvent(ChatEvent.ClearHalt)
            vm.onEvent(ChatEvent.DeleteConversation)
            advanceUntilIdle()

            env.demo(false)
            assertTrue(vm.uiState.first { !it.demo }.halted, "fails $fails")
            val restarted = env.vm()
            assertTrue(restarted.uiState.first { !it.loading }.halted, "after a restart, fails $fails")
            assertEquals("I fainted", restarted.uiState.value.turns.single().question)
            ask(restarted, "How is my fitness?")
            assertTrue(env.llm.bodies.isEmpty())
        }
    }

    @Test
    fun theNextDemoStartsWithItsOwnEmptyChat() = runTest(main.testDispatcher) {
        val env = Env(checkIn = FakeCheckIn(fails = true))
        env.demo(true)
        val vm = env.vm()
        ask(vm, "I had chest pain")
        val old = env.store.stored.first().space(demoMode = true)
        vm.onEvent(ChatEvent.InputChanged("half a question"))
        assertTrue(vm.uiState.value.halted)

        env.store.startDemo()
        advanceUntilIdle()
        val state = vm.uiState.value
        assertFalse(state.halted)
        assertTrue(state.turns.isEmpty() && state.input.isEmpty())
        // An answer still on its way in the demo before it goes nowhere.
        env.store.add(ChatTurn(day = CHAT_TODAY, question = "late", answer = "a", kind = ReplyKind.DEMO), old)
        env.store.setHaltedOn(CHAT_TODAY, old)
        assertEquals(ChatConversation(), env.store.stored.first().demo)
    }

    @Test
    fun aDemoNeitherShowsNorChangesTheRunnersChatSettings() = runTest(main.testDispatcher) {
        val env = Env(FakeChatLlm(says("Steady."))).turnedOn()
        env.store.setStyle(AnswerStyle.BRIEF)
        val vm = env.vm()
        ask(vm, "How is my week?")
        val mine = vm.uiState.value
        assertTrue(mine.questions == 1 && mine.spentNanoUsd > 0)
        val before = env.realFile()

        env.demo(true)
        val state = vm.uiState.first { it.demo }
        assertFalse(state.enabled)
        assertEquals(AnswerStyle.NORMAL, state.style)
        assertTrue(state.questions == 0 && state.spentNanoUsd == 0L && state.turns.isEmpty())
        vm.onEvent(ChatEvent.StyleChosen(AnswerStyle.DETAILED))
        vm.onEvent(ChatEvent.Accepted(true))
        vm.onEvent(ChatEvent.TurnOn)
        vm.onEvent(ChatEvent.TurnOff)
        ask(vm, "How is my fitness?")
        assertEquals(before, env.realFile())
        assertEquals("sk-ant-1", env.secrets.anthropicKey())

        env.demo(false)
        val back = vm.uiState.first { !it.demo }
        assertEquals(listOf(mine.turns, mine.style, mine.questions), listOf(back.turns, back.style, back.questions))
        assertTrue(back.enabled)
    }

    /** `DemoMode` opens the demo's data some seconds before it changes the setting. */
    @Test
    fun aStopWhileADemoOpensIsKeptForTheRunner() = runTest(main.testDispatcher) {
        val env = Env().turnedOn()
        val vm = env.vm()
        vm.uiState.first { it.enabled }
        env.fakeCheckIn.side.value = true
        ask(vm, "How is my fitness?")
        assertTrue(env.llm.bodies.isEmpty() && env.source.calls.isEmpty(), "never the demo's data with the runner's key")
        vm.onEvent(ChatEvent.DismissError)
        ask(vm, "I fainted")
        assertTrue(env.reported.isEmpty(), "not the demo's check-in")
        env.demo(true)
        assertFalse(vm.uiState.first { it.demo }.halted)
        env.demo(false)
        assertTrue(vm.uiState.first { !it.demo }.halted)
    }

    @Test
    fun entryFactsGoWithTheQuestion() = runTest(main.testDispatcher) {
        val env = Env(FakeChatLlm(says("A steady run."))).turnedOn()
        val vm = env.vm()
        vm.setEntry(ChatEntry.of(activityId = 42, metricId = null, sessionDate = null))
        advanceUntilIdle()
        assertEquals(CoachQuestion.THIS_RUN, vm.uiState.value.suggestions.first())
        ask(vm, "What does this run tell me?")
        assertEquals(listOf<CoachToolCall>(CoachToolCall.OneActivity(42)), env.source.calls)
        val sent = env.llm.bodies.single().toString()
        assertContains(sent, "fitness_ctl")
        assertFalse("42" in sent, "the activity id stays on the phone")
        assertEquals(ChatEntry(), ChatEntry.of(null, "nope", "someday"))
        assertEquals(listOf<CoachToolCall>(CoachToolCall.Day("2026-11-03")), ChatEntry.of(null, null, "2026-11-03").calls)
    }

    @Test
    fun anUnverifiableAnswerBecomesTheFacts() = runTest(main.testDispatcher) {
        val env = Env(FakeChatLlm(calls("get_training_load"), says("Run 95 km. Your marathon will be 3:05:00."))).turnedOn()
        val vm = env.vm()
        ask(vm, "How is my fitness?")
        val turn = vm.uiState.value.turns.single()
        assertEquals(ReplyKind.FACTS, turn.kind)
        assertContains(turn.answer, "52.4")
        assertFalse("95" in turn.answer || "3:05" in turn.answer)
    }

    @Test
    fun errorsKeepTheQuestionForRetry() = runTest(main.testDispatcher) {
        val limited = listOf<ChatLlmEvent>(ChatLlmEvent.Failed(CoachLlmError.RateLimited, 20))
        val offline = listOf<ChatLlmEvent>(ChatLlmEvent.Failed(CoachLlmError.Network))
        val env = Env(FakeChatLlm(limited, offline, says("Steady."))).turnedOn()
        val vm = env.vm()
        ask(vm, "How is my week?")
        assertEquals(R.plurals.chat_error_wait, vm.uiState.value.pending?.error?.res)
        vm.onEvent(ChatEvent.RetryQuestion)
        advanceUntilIdle()
        assertEquals(CoachLlmError.Network.message, vm.uiState.value.pending?.error)
        vm.onEvent(ChatEvent.RetryQuestion)
        advanceUntilIdle()
        assertNull(vm.uiState.value.pending)
        assertEquals("How is my week?", vm.uiState.value.turns.single().question)
    }

    @Test
    fun cancelStopsTheAnswerAndGivesTheQuestionBack() = runTest(main.testDispatcher) {
        var cancelled = false
        val env = Env().turnedOn()
        env.llm.endless = flow {
            emit(ChatLlmEvent.Usage(ChatUsage(inputTokens = 1_000)))
            emit(ChatLlmEvent.Text("Good week. And"))
            try {
                awaitCancellation()
            } finally {
                cancelled = true
            }
        }
        val vm = env.vm()
        ask(vm, "How is my week?")
        assertEquals("Good week.", vm.uiState.value.pending?.text)
        vm.onEvent(ChatEvent.Cancel)
        advanceUntilIdle()
        assertTrue(cancelled)
        val state = vm.uiState.value
        assertNull(state.pending)
        assertEquals("How is my week?", state.input)
        assertTrue(state.turns.isEmpty())
        assertEquals(1, state.questions, "what was already billed still counts")
    }

    @Test
    fun aProposalOnlyOpensTheEditorWhenItStillFits() = runTest(main.testDispatcher) {
        val preview = PendingPlanPreview()
        val env = Env(preview = preview).turnedOn()
        val vm = env.vm()
        vm.uiState.first { it.enabled }
        val proposal = PlanProposal(PlanProposalKind.SKIP_SESSION, "2026-11-02")
        env.source.problem = "That day is in the past."
        vm.onEvent(ChatEvent.OpenProposal(proposal))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.proposalGone)
        assertNull(preview.take())

        env.source.problem = null
        vm.onEvent(ChatEvent.OpenProposal(proposal))
        assertEquals(OpenPlanEditor, vm.effects.first())
        assertEquals(proposal, preview.take())
    }

    @Test
    fun theConversationIsKeptAndCanBeDeleted() = runTest(main.testDispatcher) {
        val env = Env(FakeChatLlm(says("Steady."))).turnedOn()
        ask(env.vm(), "How is my week?")
        val vm = env.vm()
        assertEquals(1, vm.uiState.first { !it.loading }.turns.size)
        vm.onEvent(ChatEvent.DeleteConversation)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.turns.isEmpty())
        assertTrue(env.store.stored.first().consent, "deleting the conversation keeps the settings")
        env.store.clean()
        assertEquals(ChatStored(), env.store.stored.first())
    }

    @Test
    fun historyIsTodaysAnswersOnlyAndTheStoreIsCapped() = runTest(main.testDispatcher) {
        fun turn(day: String, kind: ReplyKind, q: String) = ChatTurn(day = day, question = q, answer = "a", kind = kind)
        val turns = listOf(turn("2026-10-31", ReplyKind.COACH, "old"), turn(CHAT_TODAY, ReplyKind.SAFETY, "ill")) +
            (1..6).map { turn(CHAT_TODAY, ReplyKind.COACH, "q$it") }
        assertEquals(listOf("q3", "q4", "q5", "q6"), ChatViewModel.history(turns, CHAT_TODAY).map { it.question })

        val store = ChatStore(InMemoryPreferences(), InMemoryPreferences())
        repeat(ChatStore.MAX_TURNS + 5) { store.add(turn(CHAT_TODAY, ReplyKind.COACH, "q$it"), ChatSpace.Real) }
        val stored = store.stored.first().real.turns
        assertEquals(ChatStore.MAX_TURNS, stored.size)
        assertEquals(stored.size, stored.map { it.id }.distinct().size)
        assertEquals("q5", stored.first().question)
    }

    @Test
    fun theExampleShowsTheExactFacts() = runTest(main.testDispatcher) {
        val env = Env()
        val vm = env.vm()
        vm.uiState.first { !it.loading }
        vm.onEvent(ChatEvent.ShowExample)
        advanceUntilIdle()
        assertContains(assertNotNull(vm.uiState.value.example), "\"fitness_ctl\": 52.4")
        assertTrue(CoachToolCall.Simple(CoachTool.TRAINING_LOAD) in env.source.calls)
        assertTrue(env.llm.bodies.isEmpty())
    }
}
