package org.stride.feature.coach

import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.science.coach.IllnessKind
import org.stride.core.shared.coach.CHAT_DAILY_QUESTIONS
import org.stride.core.shared.coach.ChatUsage
import org.stride.core.shared.coach.CoachQuestion
import org.stride.core.shared.coach.CoachToolCall
import org.stride.core.shared.export.ExportedCoachTurn
import org.stride.core.testing.MainDispatcherRule

/** Referrals, the daily limit, kept answers and the export of the chat (RVP-060, RVP-061). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ChatLimitsTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val referred = mapOf(
        "Can I take ibuprofen before my race?" to "doctor or pharmacist",
        "How do I treat plantar fasciitis?" to "physiotherapist",
        "How do I lose weight for the race?" to "dietitian"
    )

    private suspend fun ChatEnv.askedToday(count: Int, day: String = CHAT_TODAY) =
        repeat(count) { store.addUsage(ChatUsage(inputTokens = 1), firstOfQuestion = true, day = day) }

    @Test
    fun aDietMedicalOrRehabQuestionIsReferredAndNeverSent() = runTest(main.testDispatcher) {
        for (demo in listOf(false, true)) {
            val env = ChatEnv().turnedOn()
            env.demo(demo)
            val vm = env.vm()
            for ((question, who) in referred) {
                ask(vm, question)
                val turn = vm.uiState.value.turns.last()
                assertEquals(ReplyKind.REFERRAL, turn.kind, question)
                assertContains(turn.answer, who)
                assertContains(turn.answer, "not sent to anyone")
                assertTrue(turn.facts.isEmpty() && turn.calls.isEmpty())
            }
            assertTrue(env.llm.bodies.isEmpty(), "nothing is sent")
            assertTrue(env.source.calls.isEmpty(), "and nothing is read")
            assertTrue(env.reported.isEmpty(), "a question is not a check-in")
            assertFalse(vm.uiState.value.halted)
            assertEquals(0, vm.uiState.value.askedToday, "and it costs nothing")
        }
    }

    @Test
    fun aFuellingQuestionIsSentAndAReferredOneNeverFollowsIt() = runTest(main.testDispatcher) {
        val env = ChatEnv(FakeChatLlm(says("Practise on long runs."))).turnedOn()
        val vm = env.vm()
        ask(vm, "How do I lose weight for the race?")
        ask(vm, "How many carbs per hour do I need in the marathon?")
        assertEquals(ReplyKind.COACH, vm.uiState.value.turns.last().kind)
        val sent = env.llm.bodies.single().toString()
        assertContains(sent, "carbs per hour")
        assertFalse("lose weight" in sent, "the referred question is not in the history either")
    }

    @Test
    fun theDailyLimitStopsTheNextQuestionUntilTomorrow() = runTest(main.testDispatcher) {
        val env = ChatEnv(FakeChatLlm(says("Steady."), says("Steady."))).turnedOn()
        env.askedToday(CHAT_DAILY_QUESTIONS - 1)
        val vm = env.vm()
        ask(vm, "How is my week?")
        assertEquals(1, env.llm.bodies.size, "the last one of the day is answered")
        assertTrue(vm.uiState.value.limitReached)

        ask(vm, "How is my fitness?")
        assertEquals(1, env.llm.bodies.size, "the next is not sent")
        assertNull(vm.uiState.value.pending)
        assertEquals("How is my fitness?", vm.uiState.value.input, "it can be asked tomorrow")

        // Neither of these is a way round it.
        vm.onEvent(ChatEvent.DeleteConversation)
        advanceUntilIdle()
        env.store.setConsent(false)
        env.store.setConsent(true)
        assertTrue(env.vm().uiState.first { it.enabled }.limitReached)

        env.clock.instant = env.clock.instant.plusSeconds(86_400)
        vm.refresh()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.limitReached)
        ask(vm, "How is my fitness?")
        assertEquals(2, env.llm.bodies.size)
        assertEquals(1, vm.uiState.value.askedToday)
    }

    /** Flying west over the date line, or a clock set back, is not a new day. */
    @Test
    fun theLimitStaysWhenTheDateGoesBack() = runTest(main.testDispatcher) {
        for (counted in listOf("2026-11-02", "2031-01-01")) {
            val env = ChatEnv(FakeChatLlm(says("Steady."))).turnedOn()
            env.askedToday(CHAT_DAILY_QUESTIONS, day = counted)
            val vm = env.vm()
            assertTrue(vm.uiState.first { it.enabled }.limitReached, counted)
            ask(vm, "How is my week?")
            assertTrue(env.llm.bodies.isEmpty(), counted)

            // But a clock that was wrong does not hold it longer than until the next day.
            env.clock.instant = env.clock.instant.plusSeconds(86_400)
            vm.refresh()
            advanceUntilIdle()
            ask(vm, "How is my week?")
            assertEquals(1, env.llm.bodies.size, counted)
        }
    }

    @Test
    fun aQuestionTheDayBeforeTheCountedOneStillCounts() = runTest(main.testDispatcher) {
        val env = ChatEnv(FakeChatLlm(says("Steady."))).turnedOn()
        env.askedToday(3, day = "2026-11-02")
        val vm = env.vm()
        ask(vm, "How is my week?")
        assertEquals(4, vm.uiState.value.askedToday)
    }

    /** Kept by a version that let it through: it is not sent again as context. */
    @Test
    fun aKeptHealthQuestionIsNotSentAsHistory() {
        fun turn(question: String) = ChatTurn(day = CHAT_TODAY, question = question, answer = "a", kind = ReplyKind.COACH)
        val turns = listOf("My knee is swollen after my long run", "How is my week?", "Can I take ibuprofen?").map(::turn)
        assertEquals(listOf("How is my week?"), ChatViewModel.history(turns, CHAT_TODAY).map { it.question })
    }

    @Test
    fun aWarningSignIsStillTakenAfterTheLimit() = runTest(main.testDispatcher) {
        val env = ChatEnv().turnedOn()
        env.askedToday(CHAT_DAILY_QUESTIONS)
        val vm = env.vm()
        ask(vm, "I had chest pain today")
        assertTrue(vm.uiState.value.halted)
        assertEquals(1, env.reported.size)
    }

    @Test
    fun aDemoHasNoLimit() = runTest(main.testDispatcher) {
        val env = ChatEnv().turnedOn()
        env.askedToday(CHAT_DAILY_QUESTIONS)
        env.demo(true)
        val vm = env.vm()
        ask(vm, "How is my fitness?")
        assertFalse(vm.uiState.value.limitReached)
        assertEquals(ReplyKind.DEMO, vm.uiState.value.turns.single().kind)
    }

    @Test
    fun aKeptAnswerSaysWhenItsNumbersHaveChanged() = runTest(main.testDispatcher) {
        val env = ChatEnv(FakeChatLlm(calls("get_training_load"), says("Your fitness is 52.4."))).turnedOn()
        ask(env.vm(), "How is my fitness?")

        suspend fun outdated(): Set<Long> {
            val vm = env.vm()
            vm.uiState.first { !it.loading }
            advanceUntilIdle()
            return vm.uiState.value.outdated
        }
        assertEquals(emptySet(), outdated(), "the same numbers")
        env.source.facts = FITNESS.copy(asOf = "2026-11-02")
        assertEquals(emptySet(), outdated(), "the same numbers read on another day")
        env.source.facts = FITNESS.copy(fitness = FITNESS.fitness!!.copy(ctl = 55.0))
        assertEquals(setOf(1L), outdated())
        env.source.facts = null
        assertEquals(emptySet(), outdated(), "not known")
        env.source.broken = true
        assertEquals(emptySet(), outdated(), "cannot be read")
    }

    /** A sync while the chat is in the background: the screen looks again when it is back. */
    @Test
    fun anOpenChatLooksAgainWhenItIsBack() = runTest(main.testDispatcher) {
        val env = ChatEnv(FakeChatLlm(calls("get_training_load"), says("Your fitness is 52.4."))).turnedOn()
        val vm = env.vm()
        ask(vm, "How is my fitness?")
        env.source.facts = FITNESS.copy(fitness = FITNESS.fitness!!.copy(ctl = 55.0))
        vm.refresh()
        advanceUntilIdle()
        assertEquals(setOf(1L), vm.uiState.value.outdated)
        vm.onEvent(ChatEvent.DeleteConversation)
        advanceUntilIdle()
        assertEquals(emptySet(), vm.uiState.value.outdated)
    }

    @Test
    fun anAnswerFromAnEarlierVersionIsNeverCalledChanged() = runTest(main.testDispatcher) {
        val env = ChatEnv().turnedOn()
        env.store.add(
            ChatTurn(day = CHAT_TODAY, question = "q", answer = "a", kind = ReplyKind.COACH, facts = listOf(FITNESS)),
            ChatSpace.Real
        )
        env.source.facts = FITNESS.copy(fitness = null)
        val vm = env.vm()
        vm.uiState.first { !it.loading }
        advanceUntilIdle()
        assertEquals(emptySet(), vm.uiState.value.outdated)
        assertTrue(env.source.calls.isEmpty())
    }

    @Test
    fun openedFromThePlanItIsAboutTheWeek() = runTest(main.testDispatcher) {
        val env = ChatEnv(FakeChatLlm(says("A steady week."))).turnedOn()
        val vm = env.vm()
        vm.setEntry(ChatEntry.of(null, null, null, plan = true))
        advanceUntilIdle()
        assertEquals(CoachQuestion.WEEK, vm.uiState.value.suggestions.first())
        ask(vm, "Is this too much?")
        assertEquals(listOf<CoachToolCall>(CoachToolCall.PlanWeek(null)), env.source.calls)
    }

    @Test
    fun theExportHoldsTheChatWithoutTheRunnersHealth() = runTest(main.testDispatcher) {
        val env = ChatEnv()
        fun turn(question: String, kind: ReplyKind = ReplyKind.COACH, hold: ChatHold = ChatHold.NONE) =
            ChatTurn(day = CHAT_TODAY, question = question, answer = "a", kind = kind, facts = listOf(FITNESS), hold = hold)
        val turns = listOf(
            turn("How is my fitness?"),
            turn("How is my week?", ReplyKind.FACTS),
            turn("I have a fever", ReplyKind.SAFETY),
            turn("Can I take ibuprofen?", ReplyKind.REFERRAL),
            turn("What can I still do?", hold = ChatHold.EASY),
            turn("What about tomorrow?", hold = ChatHold.REST),
            // Kept by a version that did not stop it.
            turn("My knee hurts, what now?"),
            turn("How do I treat shin splints?")
        )
        turns.forEach { env.store.add(it, ChatSpace.Real) }
        val export = ChatExport(env.store)
        assertEquals(
            listOf(
                ExportedCoachTurn(CHAT_TODAY, "How is my fitness?", "a", "claude"),
                ExportedCoachTurn(CHAT_TODAY, "How is my week?", "a", "stride")
            ),
            export.turns(demo = false)
        )
        assertEquals(emptyList(), export.turns(demo = true), "a demo's export has the demo's chat only")
        env.store.clean()
        assertEquals(emptyList(), export.turns(demo = false), "a wipe deletes it")
    }

    /** The whole way: what is typed about an illness, and what is asked while it holds, is not in the export. */
    @Test
    fun aReportedIllnessIsNotInTheExport() = runTest(main.testDispatcher) {
        val env = ChatEnv(FakeChatLlm(says("Rest."))).turnedOn()
        env.fakeCheckIn.real.value = checkedIn(IllnessKind.SYSTEMIC)
        val vm = env.vm()
        ask(vm, "What should I do today?")
        ask(vm, "I have a fever")
        assertEquals(2, vm.uiState.value.turns.size)
        assertEquals(emptyList(), ChatExport(env.store).turns(demo = false))
    }
}
