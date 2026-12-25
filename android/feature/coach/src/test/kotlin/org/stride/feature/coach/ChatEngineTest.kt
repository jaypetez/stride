package org.stride.feature.coach

import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import org.stride.core.shared.coach.CHAT_SYSTEM_PROMPT
import org.stride.core.shared.coach.ChatFacts
import org.stride.core.shared.coach.CoachTool
import org.stride.core.shared.coach.CoachToolCall
import org.stride.core.shared.coach.PaceFact
import org.stride.core.shared.coach.PaceFacts
import org.stride.core.shared.coach.PlanDayFacts
import org.stride.core.shared.coach.PlanProposal
import org.stride.core.shared.coach.PlanProposalKind
import org.stride.core.shared.coach.SessionFacts
import org.stride.core.shared.coach.TrainingLimit

/** The tool loop (RVP): what is sent, what the model can do with it, and what reaches the screen. */
class ChatEngineTest {
    private val ask = ChatAsk(apiKey = "sk-ant-test", question = "How is my fitness?", today = CHAT_TODAY)

    private fun JsonObject.messages() = getValue("messages").jsonArray.map { it.jsonObject }

    private fun JsonObject.toolNames() = getValue("tools").jsonArray.map { it.jsonObject.text("name") }

    @Test
    fun readsFactsThenAnswersFromThem() = runTest {
        val llm = FakeChatLlm(calls("get_training_load"), says("Your fitness is 52.4. That is a solid base."))
        val source = FakeChatFacts()
        val progress = ChatEngine(llm, source).ask(ask).toList()

        val answered = assertIs<ChatProgress.Answered>(progress.last())
        assertEquals("Your fitness is 52.4. That is a solid base.", answered.reply.text)
        assertEquals(listOf(FITNESS), answered.facts)
        assertTrue(ChatProgress.Reading in progress)
        assertEquals(listOf<CoachToolCall>(CoachToolCall.Simple(CoachTool.TRAINING_LOAD)), source.calls)

        // Append-only: the assistant's blocks go back exactly as they came, then the tool result.
        val (first, second) = llm.bodies
        assertEquals(first.messages(), second.messages().take(1))
        val assistant = second.messages()[1]
        assertEquals("sig-1", assistant.getValue("content").jsonArray[0].jsonObject.text("signature"))
        val result = second.messages()[2].getValue("content").jsonArray.single().jsonObject
        assertEquals("tool_result", result.text("type"))
        assertEquals(FITNESS.toJson(), result.text("content"))
        assertEquals(CHAT_SYSTEM_PROMPT, first.text("system"))
        assertEquals(OkHttpAnthropicClient.DEFAULT_MODEL, first.text("model"))
        assertFalse(first.toString().contains("sk-ant"), "the key is never in the body")
    }

    @Test
    fun inventedNumbersNeverReachTheScreen() = runTest {
        val llm = FakeChatLlm(calls("get_training_load"), says("Your fitness is 52.4. Run 95 km next week. Keep it easy."))
        val progress = ChatEngine(llm, FakeChatFacts()).ask(ask).toList()
        val answered = assertIs<ChatProgress.Answered>(progress.last())
        assertEquals("Your fitness is 52.4. Keep it easy.", answered.reply.text)
        assertEquals(listOf("Run 95 km next week."), answered.reply.removed)
        assertTrue(progress.filterIsInstance<ChatProgress.Writing>().none { "95" in it.text })
    }

    @Test
    fun numbersTheRunnerTypedAreNotFacts() = runTest {
        val llm = FakeChatLlm(says("Yes, 37 km is fine for you."))
        val answered = ChatEngine(llm, FakeChatFacts()).ask(ask.copy(question = "Is 37 km ok?")).toList().last()
        assertTrue(assertIs<ChatProgress.Answered>(answered).reply.rejected)
    }

    @Test
    fun anEarlierAnswersNumbersMayBeQuotedAgain() = runTest {
        val llm = FakeChatLlm(says("As before, your fitness is 52.4."))
        val history = listOf(ChatExchange("How fit am I?", "Your fitness is 52.4.", listOf(FITNESS)))
        val answered = assertIs<ChatProgress.Answered>(ChatEngine(llm, FakeChatFacts()).ask(ask.copy(history = history)).toList().last())
        assertFalse(answered.reply.rejected)
        assertTrue(answered.facts.isEmpty(), "nothing new was sent")
        val messages = llm.bodies.single().messages()
        assertEquals(listOf("user", "assistant", "user"), messages.map { it.text("role") })
        assertEquals("Your fitness is 52.4.", messages[1].text("content"))
    }

    @Test
    fun unknownToolsAndBadInputAreRefused() = runTest {
        val source = FakeChatFacts()
        val llm = FakeChatLlm(calls("delete_plan"), calls("get_day", """{"date":"soon"}"""), says("I could not find that."))
        ChatEngine(llm, source).ask(ask).toList()
        assertTrue(source.calls.isEmpty())
        val last = llm.bodies.last().messages()
        listOf(last[2], last[4]).forEach {
            assertEquals("true", it.getValue("content").jsonArray.single().jsonObject.text("is_error"))
        }
    }

    @Test
    fun withoutAPlanEditorNoChangeCanBeProposed() = runTest {
        val propose = calls("propose_plan_change", """{"kind":"skip_session","date":"2026-11-02"}""")
        val llm = FakeChatLlm(propose, says("Please edit it in your plan."))
        val answered = assertIs<ChatProgress.Answered>(ChatEngine(llm, FakeChatFacts()).ask(ask).toList().last())
        assertNull(answered.proposal)
        assertFalse("propose_plan_change" in llm.bodies.first().toolNames())
    }

    @Test
    fun aCheckedProposalBecomesACardAndNothingElse() = runTest {
        val propose = calls("propose_plan_change", """{"kind":"move_session","date":"2026-11-02","to_date":"2026-11-03"}""")
        val can = ask.copy(canPropose = true)
        val llm = FakeChatLlm(propose, says("Open the card to decide."))
        val answered = assertIs<ChatProgress.Answered>(ChatEngine(llm, FakeChatFacts()).ask(can).toList().last())
        assertEquals(PlanProposal(PlanProposalKind.MOVE_SESSION, "2026-11-02", "2026-11-03"), answered.proposal)
        assertTrue("propose_plan_change" in llm.bodies.first().toolNames())

        val refusing = FakeChatLlm(propose, says("That does not work."))
        val refused = ChatEngine(refusing, FakeChatFacts(problem = "That day is in the past.")).ask(can).toList().last()
        assertNull(assertIs<ChatProgress.Answered>(refused).proposal)
    }

    @Test
    fun theLoopEndsAndTheLastRoundCannotCallTools() = runTest {
        val load = calls("get_training_load")
        val llm = FakeChatLlm(load, load, load, says("Your fitness is 52.4."))
        assertIs<ChatProgress.Answered>(ChatEngine(llm, FakeChatFacts()).ask(ask).toList().last())
        assertEquals(ChatEngine.MAX_ROUNDS, llm.bodies.size)
        assertTrue(llm.bodies.dropLast(1).all { "tool_choice" !in it })
        assertEquals("none", llm.bodies.last().getValue("tool_choice").jsonObject.text("type"))
        // The tools stay listed, so the cached prefix is the same in every round.
        assertEquals(1, llm.bodies.map { it.toolNames() }.distinct().size)
    }

    @Test
    fun refusalsCutOffsAndErrorsAreHandled() = runTest {
        suspend fun last(vararg rounds: List<ChatLlmEvent>) = ChatEngine(FakeChatLlm(*rounds), FakeChatFacts()).ask(ask).toList().last()
        assertEquals(CoachLlmError.Refused, assertIs<ChatProgress.Failed>(last(says("", stop = "refusal"))).error)
        assertEquals(
            ChatProgress.Failed(CoachLlmError.RateLimited, 9),
            last(listOf(ChatLlmEvent.Failed(CoachLlmError.RateLimited, 9)))
        )
        val cut = assertIs<ChatProgress.Answered>(last(says("Good week. Your form is", stop = "max_tokens")))
        assertEquals("Good week.", cut.reply.text)
        assertIs<ChatProgress.Failed>(last(says("Your form", stop = "max_tokens")))
    }

    @Test
    fun aToolThatCannotBeReadIsAnErrorNotAnInvention() = runTest {
        val llm = FakeChatLlm(calls("get_races"), says("Stride could not read your races."))
        ChatEngine(llm, FakeChatFacts(facts = null)).ask(ask).toList()
        val result = llm.bodies.last().messages().last().getValue("content").jsonArray.single().jsonObject
        assertEquals("true", result.text("is_error"))
    }

    /** Sentence by sentence: nothing that may go beyond the hold is ever passed on, nor anything after it. */
    @Test
    fun underAHoldOnlyWordsThatKeepToItAreShown() = runTest {
        val written = listOf("Your fitness ", "is 52.4. Do your inter", "vals today. ", "Then rest well. ")
        val said = says(written.joinToString(""))
        val stream = listOf(said.first()) + written.map { ChatLlmEvent.Text(it) } + said.last()
        for (limit in listOf(TrainingLimit.REST, TrainingLimit.EASY, TrainingLimit(90))) {
            val progress = ChatEngine(FakeChatLlm(stream), FakeChatFacts()).ask(ask.copy(context = listOf(FITNESS), limit = limit)).toList()
            assertEquals(listOf("Your fitness is 52.4.", ""), progress.filterIsInstance<ChatProgress.Writing>().map { it.text }, "$limit")
            assertEquals(ChatProgress.OverLimit(listOf(FITNESS)), progress.last(), "$limit")
        }
        val free = ChatEngine(FakeChatLlm(stream), FakeChatFacts()).ask(ask.copy(context = listOf(FITNESS))).toList()
        assertContains(assertIs<ChatProgress.Answered>(free.last()).reply.text, "intervals", message = "without a hold")
    }

    /** The easy pace is read once, and only when the answer has a pace in it. */
    @Test
    fun anEasyDaysPacesAreComparedWithTheEasyOne() = runTest {
        val e = PaceFacts("/km", listOf(PaceFact("E", "6:03–5:23", "2:25–2:09")))
        val paces = ChatFacts("get_training_paces", CHAT_TODAY, "km", paces = e)
        suspend fun answer(text: String, facts: ChatFacts?): Pair<ChatProgress, Int> {
            val source = FakeChatFacts(facts)
            val easy = ask.copy(context = listOf(paces, FITNESS), limit = TrainingLimit.EASY)
            return ChatEngine(FakeChatLlm(says(text)), source).ask(easy).toList().last() to source.calls.size
        }
        assertEquals(0, answer("Your fitness is 52.4.", paces).second)
        val (easy, reads) = answer("Keep it easy at 5:23 /km. Take the 6:03 /km if you like.", paces)
        assertIs<ChatProgress.Answered>(easy)
        assertEquals(1, reads)
        assertIs<ChatProgress.OverLimit>(answer("Keep it easy at 5:22 /km.", paces).first)
        assertIs<ChatProgress.OverLimit>(answer("Keep it easy at 5:23 /km.", null).first, "the easy pace cannot be read")
    }

    /** The original plan's minutes were read as a fact, which does not make them today's. */
    @Test
    fun aRunLongerThanTheHoldAllowsIsRefusedEvenWhenItsLengthIsAFact() = runTest {
        val planned = SessionFacts(type = "easy", title = "Easy run (97 min)", distance = 16.0, durationMin = 97.0)
        val week = PlanDayFacts("2026-11-03", "Tuesday", listOf(planned))
        val easy = ask.copy(context = listOf(FITNESS.copy(day = week)), limit = TrainingLimit.EASY)
        suspend fun answer(text: String, limit: TrainingLimit? = TrainingLimit.EASY) =
            ChatEngine(FakeChatLlm(says(text)), FakeChatFacts()).ask(easy.copy(limit = limit)).toList().last()
        assertIs<ChatProgress.OverLimit>(answer("Run easy for 97 minutes today."))
        assertFalse(assertIs<ChatProgress.Answered>(answer("Run easy for 97 minutes today.", limit = null)).reply.rejected)
        assertEquals("Run easy for up to 45 minutes.", assertIs<ChatProgress.Answered>(answer("Run easy for up to 45 minutes.")).reply.text)
    }
}
