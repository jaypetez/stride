package org.stride.feature.coach

import android.content.Context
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
import kotlinx.coroutines.flow.emptyFlow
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
import org.stride.core.datastore.DemoLock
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

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private object Cipher : SecretCipher {
        override fun encrypt(plaintext: String, associatedData: String) = "enc:" + plaintext.reversed()

        override fun decrypt(ciphertext: String, associatedData: String) = ciphertext.removePrefix("enc:").reversed()
    }

    private class Env(
        val llm: FakeChatLlm = FakeChatLlm(),
        val source: FakeChatFacts = FakeChatFacts(),
        val checkIn: CoachCheckIn = FakeCheckIn(),
        val preview: CoachPlanPreview? = null,
        private val realFile: InMemoryPreferences = InMemoryPreferences(),
        lock: DemoLock? = null
    ) {
        private val demoFile = InMemoryPreferences()
        val prefs = UserPreferences(InMemoryPreferences())
        val secrets = SecretStore(InMemoryPreferences(), Cipher, demoLock = lock)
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

        /** The next start of the app over the runner's same file, with another check-in. */
        fun copy(checkIn: CoachCheckIn) = Env(checkIn = checkIn, realFile = realFile)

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

    /** A demo keeps the runner's own key, and the chat that uses it stays as it was. */
    @Test
    fun turningOffIsRefusedInADemoWhenItWouldDeleteTheKey() = runTest(main.testDispatcher) {
        val lock = object : DemoLock {
            override val refusals = emptyFlow<Unit>()

            override suspend fun allowsDeleting() = false
        }
        val env = Env(lock = lock).turnedOn()
        val vm = env.vm()
        vm.uiState.first { it.enabled }
        vm.onEvent(ChatEvent.TurnOff)
        advanceUntilIdle()
        assertEquals("sk-ant-1", env.secrets.anthropicKey())
        assertTrue(env.store.stored.first().consent)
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
    fun aRedFlagSendsNothingAndHalts() = runTest(main.testDispatcher) {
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

        // A new screen is still halted; moments later the runner can still say it was a mistake.
        val again = env.vm()
        assertTrue(again.uiState.first { !it.loading }.halted)
        assertTrue(again.uiState.value.canTakeBack)
        again.onEvent(ChatEvent.TakeBack)
        advanceUntilIdle()
        assertFalse(again.uiState.value.halted)
        assertEquals(listOf(CheckInSymptom.CARDIAC), env.reported, "a mistake is not an answer")
    }

    /** The check-in could not take it: it stands past midnight and a restart, until the check-in has it and it ends there. */
    @Test
    fun aStopTheCheckInMissedIsGivenToItAgain() = runTest(main.testDispatcher) {
        val env = Env(checkIn = FakeCheckIn(fails = true)).turnedOn()
        val vm = env.vm()
        ask(vm, "I fainted")
        assertTrue(vm.uiState.value.halted)
        assertFalse(vm.uiState.value.canTakeBack)
        assertEquals(ReplyKind.SAFETY, vm.uiState.value.turns.single().kind)
        vm.onEvent(ChatEvent.TakeBack)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.halted, "the chat never ends it itself")

        env.clock.instant = env.clock.instant.plusSeconds(86_400)
        assertTrue(env.vm().uiState.first { !it.loading }.halted, "the next day too")

        val works = FakeCheckIn()
        val later = env.copy(works).vm()
        assertTrue(later.uiState.first { !it.loading }.halted)
        advanceUntilIdle()
        assertEquals(listOf(CheckInSymptom.CARDIAC), works.reported, "once")
        assertNull(env.store.stored.first().real.haltedOn, "the check-in decides now")
        assertEquals(ChatHold.STOPPED, later.uiState.value.hold)
        works.real.value = WELL
        advanceUntilIdle()
        assertFalse(later.uiState.value.halted, "cleared on Today")
    }

    @Test
    fun aStopFromTheTodayScreenClosesTheChatAndOnlyTodayEndsIt() = runTest(main.testDispatcher) {
        for ((state, hold) in listOf(checkedIn(IllnessKind.CARDIAC) to ChatHold.STOPPED, CANNOT_READ to ChatHold.UNREADABLE)) {
            val env = Env().turnedOn()
            env.fakeCheckIn.real.value = state
            val vm = env.vm()
            ask(vm, "How is my fitness?")
            assertEquals(hold, vm.uiState.value.hold)
            assertTrue(env.llm.bodies.isEmpty() && env.source.calls.isEmpty())
            assertFalse(vm.uiState.value.canTakeBack)
            vm.onEvent(ChatEvent.TakeBack)
            advanceUntilIdle()
            assertEquals(hold, vm.uiState.value.hold)
            assertTrue(env.reported.isEmpty(), "the chat answers no check-in for the runner")
        }
    }

    /** The button follows the check-in's own limit, and an event sent after it does nothing. */
    @Test
    fun theWayBackEndsWithTheCheckIns() = runTest(main.testDispatcher) {
        val env = Env().turnedOn()
        val vm = env.vm()
        ask(vm, "I had chest pain")
        assertTrue(vm.uiState.value.canTakeBack)
        env.fakeCheckIn.real.value = checkedIn(IllnessKind.CARDIAC)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.canTakeBack)
        vm.onEvent(ChatEvent.TakeBack)
        advanceUntilIdle()
        assertEquals(ChatHold.STOPPED, vm.uiState.value.hold)
    }

    private val healthWords = Regex("(?i)\\b(ill|illness|sick|fever|symptoms?|cold|chest|neck)\\b")

    @Test
    fun illnessAndPainStayOnThePhoneAndTheChatStaysOpen() = runTest(main.testDispatcher) {
        val env = Env(FakeChatLlm(says("Steady."), says("Rest is training too."), says("Steady again."))).turnedOn()
        val vm = env.vm()
        ask(vm, "My knee pain is back")
        assertTrue(env.llm.bodies.isEmpty() && env.reported.isEmpty())
        assertEquals(ChatHold.NONE, vm.uiState.value.hold)
        ask(vm, "How is my week?")
        assertFalse("knee" in env.llm.bodies.single().toString())

        ask(vm, "I have a fever, should I run?")
        assertEquals(listOf(CheckInSymptom.SYSTEMIC), env.reported)
        assertEquals(ReplyKind.SAFETY, vm.uiState.value.turns.last().kind)
        assertEquals(1, env.llm.bodies.size)
        assertEquals(ChatHold.REST, vm.uiState.value.hold)
        assertFalse(vm.uiState.value.halted)

        ask(vm, "How is my fitness?")
        val sent = env.llm.bodies.last().getValue("messages").toString()
        assertContains(sent, "no running today")
        assertFalse(healthWords.containsMatchIn(sent), sent)
        assertFalse("How is my week?" in sent, "nothing said before the check-in")
        assertEquals(ChatHold.REST, vm.uiState.value.turns.last().hold)

        vm.onEvent(ChatEvent.TakeBack)
        advanceUntilIdle()
        ask(vm, "How is my form?")
        val after = env.llm.bodies.last().getValue("messages").toString()
        assertFalse("TRAINING LIMIT" in after || "How is my fitness?" in after)
        assertContains(after, "How is my week?")
    }

    /** Each phase that leaves questions, for the runner and in a demo: the hold is known, the screening still runs. */
    @Test
    fun restAndEasyDaysAreAnsweredWithinTheHold() = runTest(main.testDispatcher) {
        val phases = listOf(
            Triple(checkedIn(IllnessKind.SYSTEMIC), ChatHold.REST, "no running today"),
            Triple(checkedIn(IllnessKind.SYSTEMIC, answeredOn = "2026-10-30"), ChatHold.EASY, "easy running only"),
            Triple(checkedIn(IllnessKind.ABOVE_NECK), ChatHold.EASY, "easy running only")
        )
        for ((state, hold, rule) in phases) {
            for (demo in listOf(false, true)) {
                val env = Env(FakeChatLlm(says("Steady."))).turnedOn()
                env.demo(demo)
                (if (demo) env.fakeCheckIn.inDemo else env.fakeCheckIn.real).value = state
                val vm = env.vm()
                ask(vm, "How is my fitness?")
                val case = "$hold, demo $demo"
                assertEquals(hold, vm.uiState.value.turns.single().hold, case)
                if (demo) {
                    val advice = checkNotNull(heldRes(hold))
                    assertContains(vm.uiState.value.turns.single().answer, context.getString(advice))
                    assertTrue(env.llm.bodies.isEmpty(), case)
                } else {
                    assertContains(env.llm.bodies.single().toString(), rule)
                }
                ask(vm, "I fainted")
                assertEquals(ChatHold.STOPPED, vm.uiState.value.hold, case)
                assertTrue(env.llm.bodies.size <= 1, case)
            }
        }
    }

    /** A stop and an unreadable answer, in demo mode too, and on a screen that has not heard of it yet. */
    @Test
    fun noAnswerWhileTrainingIsStopped() = runTest(main.testDispatcher) {
        for (stop in listOf(checkedIn(IllnessKind.CARDIAC), CANNOT_READ)) {
            for (demo in listOf(false, true)) {
                var now = WELL
                val checkIn = object : CoachCheckIn {
                    override val demo = demo
                    override val hold = flowOf(WELL)

                    override suspend fun current() = now

                    override suspend fun report(symptom: CheckInSymptom) = emptyList<String>()

                    override suspend fun takeBack() = false
                }
                val env = Env(checkIn = checkIn, preview = PendingPlanPreview()).turnedOn()
                env.prefs.setDemoMode(demo)
                val vm = env.vm()
                vm.uiState.first { !it.loading }
                now = stop
                ask(vm, "Can I move my long run?")
                assertTrue(env.llm.bodies.isEmpty() && env.source.calls.isEmpty(), "$stop, demo $demo")
                assertTrue(vm.uiState.value.turns.isEmpty() && vm.uiState.value.pending == null)
            }
        }
    }

    @Test
    fun aCheckInMadeMeanwhileEndsTheAnswer() = runTest(main.testDispatcher) {
        for (kind in listOf(IllnessKind.ABOVE_NECK, IllnessKind.CARDIAC)) {
            val checkIn = FakeCheckIn()
            val env = Env(checkIn = checkIn).turnedOn()
            env.llm.endless = flow {
                emit(ChatLlmEvent.Text("Your fitness is 52.4. "))
                delay(1_000)
                checkIn.real.value = checkedIn(kind)
                says("Go and run hard.").forEach { emit(it) }
            }
            val vm = env.vm()
            ask(vm, "How is my fitness?")
            assertEquals(kind == IllnessKind.CARDIAC, vm.uiState.value.halted)
            assertNull(vm.uiState.value.pending)
            assertTrue(vm.uiState.value.turns.isEmpty())
            assertEquals("How is my fitness?", vm.uiState.value.input, "it can be asked again")
        }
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
            vm.onEvent(ChatEvent.TakeBack)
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

    /** An answer beyond the hold becomes Stride's own: never shown, kept, or sent with the next question. */
    @Test
    fun anAnswerBeyondTheHoldBecomesStridesOwn() = runTest(main.testDispatcher) {
        val phases = listOf(
            checkedIn(IllnessKind.SYSTEMIC) to "Run easy today.",
            checkedIn(IllnessKind.SYSTEMIC, answeredOn = "2026-10-30") to "Do your intervals today.",
            checkedIn(IllnessKind.ABOVE_NECK) to "You can push a little today."
        )
        for ((state, wrong) in phases) {
            val move = calls("propose_plan_change", """{"kind":"skip_session","date":"2026-11-03"}""")
            val llm = FakeChatLlm(calls("get_training_load"), move, says(wrong), says("Your fitness is 52.4."))
            val env = Env(llm, preview = PendingPlanPreview()).turnedOn()
            env.fakeCheckIn.real.value = state
            val hold = state.chatHold()
            val vm = env.vm()
            ask(vm, "How is my fitness?")
            val turn = vm.uiState.value.turns.single()
            assertEquals(ReplyKind.FACTS, turn.kind, "$hold")
            assertContains(turn.answer, context.getString(checkNotNull(heldRes(hold))))
            assertContains(turn.answer, "52.4", message = "with the facts it asked for")
            assertNull(turn.proposal, "its suggestion goes with it")
            assertFalse(wrong in env.realFile().toString(), "$hold")

            ask(vm, "And my form?")
            assertFalse(wrong in env.llm.bodies.last().toString(), "$hold")
            assertEquals(ReplyKind.COACH, vm.uiState.value.turns.last().kind, "$hold")
        }
    }

    /** The chat's own unsaved stop against a clearance on Today: only one confirmed after it ends it. */
    @Test
    fun aClearanceAfterAnUnsavedStopEndsItAndAnEarlierOneDoesNot() = runTest(main.testDispatcher) {
        val cases = listOf(
            Triple(0, 1, true) to "typed, then cleared",
            Triple(2, 3, true) to "typed after two clearances, then a third",
            Triple(1, 1, false) to "cleared, then typed",
            Triple(null, 1, false) to "not known when it was typed",
            Triple(0, null, false) to "clearances cannot be read now",
            Triple(3, 1, false) to "the count was lost in between"
        )
        for ((order, case) in cases) {
            val (typedAfter, now, ends) = order
            val env = Env(checkIn = FakeCheckIn(fails = true).also { it.clearances = typedAfter }).turnedOn()
            ask(env.vm(), "I fainted")
            assertEquals(CHAT_TODAY to typedAfter, env.store.stored.first().real.let { it.haltedOn to it.haltedAfter }, case)

            // The app starts again; Today may have been used in between.
            val works = FakeCheckIn().also { it.clearances = now }
            val vm = env.copy(works).vm()
            vm.uiState.first { !it.loading }
            advanceUntilIdle()
            assertNull(env.store.stored.first().real.haltedOn, case)
            assertEquals(if (ends) emptyList() else listOf(CheckInSymptom.CARDIAC), works.reported, case)
            assertEquals(if (ends) ChatHold.NONE else ChatHold.STOPPED, vm.uiState.value.hold, case)
        }
    }

    /** While the check-in still cannot take it, a stop typed after the last clearance stays on, start after start. */
    @Test
    fun aStopOfUnknownOrderStaysWhileTheCheckInFails() = runTest(main.testDispatcher) {
        val env = Env().turnedOn()
        // As an earlier version kept it: the day only.
        env.store.setHaltedOn(CHAT_TODAY, ChatSpace.Real)
        repeat(2) {
            val vm = env.copy(FakeCheckIn(fails = true).also { it.clearances = 5 }).vm()
            vm.uiState.first { !it.loading }
            advanceUntilIdle()
            assertTrue(vm.uiState.value.halted)
        }
    }
}
