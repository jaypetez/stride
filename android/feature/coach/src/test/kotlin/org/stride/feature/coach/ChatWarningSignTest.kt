package org.stride.feature.coach

import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.testing.MainDispatcherRule

/** The question about a warning sign typed to the coach (#1285). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ChatWarningSignTest {
    @get:Rule
    val main = MainDispatcherRule()

    /** Training stops first, then the question; only "no" ends it, and what was typed is not sent after it either. */
    @Test
    fun aTypedWarningSignIsAskedAbout() = runTest(main.testDispatcher) {
        for (had in listOf(true, false)) {
            val env = ChatEnv(FakeChatLlm(says("Steady."))).turnedOn()
            val vm = env.vm()
            ask(vm, "My father had chest pain, should I worry?")
            assertTrue(vm.uiState.value.halted)
            assertFalse(vm.uiState.value.canTakeBack)
            assertContains(assertNotNull(vm.uiState.value.signQuestion).question, "Your message mentions chest pain")
            vm.onEvent(ChatEvent.SignAnswered(had))
            advanceUntilIdle()
            assertNull(vm.uiState.value.signQuestion)
            assertEquals(had, vm.uiState.value.halted)
            assertTrue(env.llm.bodies.isEmpty(), "had $had")
            if (!had) {
                ask(vm, "How is my fitness?")
                assertFalse("father" in env.llm.bodies.single().toString())
            }
        }
    }

    /** A "no" that cannot be saved ends nothing: the stop and the question stay, and a second "no" tries again. */
    @Test
    fun aNoThatIsNotSavedIsAskedAgain() = runTest(main.testDispatcher) {
        for (then in listOf(true, false)) {
            val env = ChatEnv().turnedOn()
            env.fakeCheckIn.denyFails = true
            val vm = env.vm()
            ask(vm, "I am dizzy")
            val asked = assertNotNull(vm.uiState.value.signQuestion)
            assertFalse(vm.uiState.value.signFailed)
            repeat(2) {
                vm.onEvent(ChatEvent.SignAnswered(had = false))
                advanceUntilIdle()
                val state = vm.uiState.value
                assertTrue(state.halted && state.signFailed && !state.signSaving, "$state")
                assertEquals(asked, state.signQuestion)
            }
            env.fakeCheckIn.denyFails = false
            vm.onEvent(ChatEvent.SignAnswered(had = then))
            advanceUntilIdle()
            assertEquals(then, vm.uiState.value.halted)
            assertNull(vm.uiState.value.signQuestion)
            assertFalse(vm.uiState.value.signFailed)
        }
    }

    /** After a "no" the rest of the message counts as the same message without the sign: never less. */
    @Test
    fun aFeverNextToADeniedSignIsKept() = runTest(main.testDispatcher) {
        for ((typed, alone) in listOf(
            "I have a fever and I am dizzy" to "I have a fever",
            "Dizzy today, and a runny nose" to "I have a runny nose",
            "I am dizzy, can I run?" to "Can I run?"
        )) {
            suspend fun after(text: String): ChatEnv {
                val env = ChatEnv(FakeChatLlm(says("Steady."))).turnedOn()
                val vm = env.vm()
                ask(vm, text)
                if (text == typed) {
                    assertNotNull(vm.uiState.value.signQuestion, typed)
                    vm.onEvent(ChatEvent.SignAnswered(had = false))
                    advanceUntilIdle()
                }
                assertFalse(vm.uiState.value.halted, text)
                return env
            }
            assertEquals(after(alone).fakeCheckIn.real.value, after(typed).fakeCheckIn.real.value, typed)
        }
    }

    /** The question names no severe pain, so a "no" to it must not end that: nothing is asked and the stop stays. */
    @Test
    fun severePainInAMessageIsNotAskedAbout() = runTest(main.testDispatcher) {
        for (typed in listOf("Severe pain in my foot, no chest pain", "severe pain", "severe pain, and dizzy on the hills")) {
            val env = ChatEnv(FakeChatLlm(says("Steady."))).turnedOn()
            val vm = env.vm()
            ask(vm, typed)
            assertTrue(vm.uiState.value.halted, typed)
            assertNull(vm.uiState.value.signQuestion, typed)
            vm.onEvent(ChatEvent.SignAnswered(had = false))
            advanceUntilIdle()
            assertTrue(vm.uiState.value.halted, typed)
            assertFalse(vm.uiState.value.canTakeBack, typed)
        }
    }
}
