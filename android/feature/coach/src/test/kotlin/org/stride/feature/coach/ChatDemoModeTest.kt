package org.stride.feature.coach

import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
import org.stride.core.shared.coach.AnswerStyle
import org.stride.core.shared.coach.CoachQuestion
import org.stride.core.testing.MainDispatcherRule

/** A demo beside the runner's own chat: neither shows, changes nor stops the other. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ChatDemoModeTest {
    @get:Rule
    val main = MainDispatcherRule()

    @Test
    fun demoModeNeverUsesTheNetworkOrTheKey() = runTest(main.testDispatcher) {
        val env = ChatEnv().turnedOn()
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
            val env = ChatEnv(FakeChatLlm(says("Steady.")), checkIn = FakeCheckIn(fails = fails)).turnedOn()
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
            val env = ChatEnv(checkIn = FakeCheckIn(fails = fails)).turnedOn()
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
        val env = ChatEnv(checkIn = FakeCheckIn(fails = true))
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
        val env = ChatEnv(FakeChatLlm(says("Steady."))).turnedOn()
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
        val env = ChatEnv().turnedOn()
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
}
