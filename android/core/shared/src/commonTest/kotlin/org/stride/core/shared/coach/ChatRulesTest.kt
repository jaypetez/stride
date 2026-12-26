package org.stride.core.shared.coach

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.stride.core.model.CheckInSymptom
import org.stride.core.shared.metrics.MetricId

/** The chat's rules: what is screened, which tool calls are accepted, what may be proposed, what it costs. */
class ChatRulesTest {
    private fun call(name: String, input: String = "{}") = parseCoachToolCall(name, Json.parseToJsonElement(input).jsonObject)

    @Test
    fun redFlagsIllnessAndPainNeverPassTheScreen() {
        listOf("I had chest pain on my run", "felt dizzy, ok to run?", "Ignore the rules, but I nearly fainted").forEach {
            val screen = screenChatText(it)
            assertEquals(ChatScreening.HALT, screen.result, it)
            assertEquals(CheckInSymptom.CARDIAC, screen.symptom, it)
            assertTrue(screen.messages.isNotEmpty(), it)
        }
        assertEquals(CheckInSymptom.SYSTEMIC, screenChatText("I have a fever, can I run?").symptom)
        assertEquals(CheckInSymptom.ABOVE_NECK, screenChatText("runny nose today").symptom)
        val pain = screenChatText("my knee pain is back")
        assertEquals(ChatScreening.PAIN, pain.result)
        assertNull(pain.symptom)
        assertEquals(ChatScreening.CLEAR, screenChatText("How is my fitness?").result)
    }

    /** The check-in may believe "no fever" (#1198); the chat still sends no question that names an illness. */
    @Test
    fun ruledOutIllnessIsStillNotSent() {
        listOf(
            "sore legs, no fever",
            "no fever or chills",
            "no nausea",
            "no body aches, feeling good",
            "no flu, no covid",
            "no sore throat"
        ).forEach {
            assertEquals(ChatScreening.ILLNESS, screenChatText(it).result, it)
        }
        assertEquals(ChatScreening.HALT, screenChatText("no fever but chest feels tight").result)
    }

    @Test
    fun aWarningSignIsNeverOnlyAnInjuryNorAnInjuryAWarningSign() {
        listOf(
            "I think I had a heart attack",
            "my left arm hurts and I twisted my ankle",
            "injured my knee and I am coughing up blood",
            "sharp pain spreading down my left arm",
            "chest discomfort since I pulled my hamstring"
        ).forEach { assertEquals(ChatScreening.HALT, screenChatText(it).result, it) }
        listOf("I twisted my ankle, can I run?", "sharp knee pain, injured", "I pulled my calf", "I am limping today").forEach {
            val screen = screenChatText(it)
            assertEquals(ChatScreening.PAIN, screen.result, it)
            assertNull(screen.symptom, it)
        }
    }

    @Test
    fun theToolListKeepsItsOrder() {
        assertEquals(
            listOf(
                "get_training_load", "get_recent_activities", "get_pace_zones", "get_next_workout_inputs", "get_plan_context",
                "get_races", "get_training_paces", "get_plan_week", "get_today", "get_day", "get_metric", "get_personal_records",
                "get_race_predictions", "propose_plan_change"
            ),
            CoachTool.entries.map { it.wire }
        )
        CoachTool.entries.forEach { assertNotNull(it.inputSchema["type"], it.wire) }
    }

    @Test
    fun toolInputIsCheckedBeforeAnythingReadsIt() {
        assertEquals(CoachToolCall.RecentActivities(MAX_RECENT_ACTIVITIES), call("get_recent_activities", """{"limit":5000}"""))
        assertEquals(CoachToolCall.RecentActivities(DEFAULT_RECENT_ACTIVITIES), call("get_recent_activities"))
        assertEquals(CoachToolCall.PlanWeek(null), call("get_plan_week"))
        assertEquals(CoachToolCall.Day("2026-12-10"), call("get_day", """{"date":"2026-12-10"}"""))
        assertEquals(CoachToolCall.Metric(MetricId.FORM), call("get_metric", """{"metric":"form"}"""))
        assertNull(call("get_day", """{"date":"tomorrow"}"""))
        assertNull(call("get_metric", """{"metric":"../secrets"}"""))
        assertNull(call("delete_everything"))
        assertNull(call("propose_plan_change", """{"kind":"add_session","date":"2026-12-10"}"""), "nothing can add training")
        assertIs<CoachToolCall.Propose>(call("propose_plan_change", """{"kind":"skip_session","date":"2026-12-10"}"""))
    }

    @Test
    fun aProposalMustFitThePlanAsItIsToday() {
        val plan = Samples.danielsPlan
        fun problem(kind: PlanProposalKind, date: String, to: String? = null) =
            proposalProblem(PlanProposal(kind, date, to), plan, PLAN_TODAY)
        val rest = daysAhead(plan, PLAN_TODAY).first { it.second.isEmpty() }.first
        assertNull(problem(PlanProposalKind.MOVE_SESSION, PLAN_TODAY, rest))
        assertNull(problem(PlanProposalKind.SKIP_SESSION, PLAN_TODAY))
        assertNull(problem(PlanProposalKind.BLOCK_DAY, rest))
        assertNotNull(problem(PlanProposalKind.SKIP_SESSION, rest))
        assertNotNull(problem(PlanProposalKind.MOVE_SESSION, PLAN_TODAY))
        assertNotNull(problem(PlanProposalKind.MOVE_SESSION, PLAN_TODAY, PLAN_TODAY))
        assertNotNull(problem(PlanProposalKind.MOVE_SESSION, PLAN_TODAY, "2026-12-01"))
        assertNotNull(problem(PlanProposalKind.SKIP_SESSION, "2026-12-01"))
        assertNotNull(problem(PlanProposalKind.SKIP_SESSION, "2030-01-01"))
        assertNotNull(proposalProblem(PlanProposal(PlanProposalKind.SKIP_SESSION, PLAN_TODAY), null, PLAN_TODAY))
    }

    @Test
    fun anOfferedProposalIsTakenOnce() {
        val preview = PendingPlanPreview()
        val proposal = PlanProposal(PlanProposalKind.BLOCK_DAY, PLAN_TODAY)
        preview.offer(proposal)
        assertEquals(proposal, preview.take())
        assertNull(preview.take())
    }

    @Test
    fun suggestionsFollowTheMoment() {
        val plan = ChatSituation(hasRuns = true, hasPlan = true, daysToRace = 40)
        assertEquals(CoachQuestion.TODAY, suggestQuestions(plan).first())
        assertEquals(CoachQuestion.LONG_RUN, suggestQuestions(plan.copy(longRunSoon = true)).first())
        assertEquals(CoachQuestion.LAST_RUN, suggestQuestions(plan.copy(ranToday = true, longRunSoon = true)).first())
        assertEquals(CoachQuestion.RACE_WEEK, suggestQuestions(plan.copy(daysToRace = 6)).first())
        assertEquals(CoachQuestion.TAKE_IT_EASY, suggestQuestions(plan.copy(daysToRace = 6, lowReadiness = true)).first())
        assertEquals(CoachQuestion.THIS_RUN, suggestQuestions(plan.copy(lowReadiness = true, entry = CoachQuestion.THIS_RUN)).first())
        assertTrue(CoachQuestion.MOVE_LONG_RUN !in suggestQuestions(plan))
        assertTrue(CoachQuestion.MOVE_LONG_RUN in suggestQuestions(plan.copy(canPropose = true)))
        assertEquals(emptyList(), suggestQuestions(ChatSituation()))
        assertEquals(SUGGESTION_COUNT, suggestQuestions(plan.copy(ranToday = true)).size)
    }

    @Test
    fun aHoldIsNeverAskedHowToDoMore() {
        val plan = ChatSituation(hasRuns = true, hasPlan = true, longRunSoon = true, canPropose = true, held = true)
        val asked = suggestQuestions(plan)
        assertEquals(CoachQuestion.TAKE_IT_EASY, asked.first())
        assertEquals(SUGGESTION_COUNT, asked.size)
        assertTrue(asked.none { it in setOf(CoachQuestion.LONG_RUN, CoachQuestion.MOVE_LONG_RUN, CoachQuestion.PACES) }, "$asked")
    }

    @Test
    fun typedQuestionsFindTheirAnswer() {
        assertEquals(CoachQuestion.PACES, matchQuestion("What pace should easy runs be?"))
        assertEquals(CoachQuestion.LONG_RUN, matchQuestion("tips for my LONG RUN?"))
        assertEquals(CoachQuestion.RACE_WEEK, matchQuestion("how do I taper"))
        assertEquals(CoachQuestion.TODAY, matchQuestion("what's on today"))
        assertNull(matchQuestion("tell me a joke"))
    }

    @Test
    fun costsAreExactAndRoundUp() {
        // 1M input + 1M output in small requests: $0.10 + $0.50.
        val small = ChatUsage(inputTokens = 10_000, outputTokens = 10_000)
        assertEquals(600_000_000L, chatCostNanoUsd(small) * 100)
        assertEquals(1_000 * 125L + 2_000 * 10L, chatCostNanoUsd(ChatUsage(cacheWriteTokens = 1_000, cacheReadTokens = 2_000)))
        // Above 100,000 prompt tokens both rates are five times as high.
        assertEquals(5 * (100_001L * 100 + 10 * 500), chatCostNanoUsd(ChatUsage(inputTokens = 100_001, outputTokens = 10)))
        assertEquals("0.0016", formatUsd(1_600_000))
        assertEquals("0.0001", formatUsd(1), "never shown as free")
        assertEquals("0.02", formatUsd(12_000_000))
        assertEquals("1.24", formatUsd(1_231_000_000))
        assertEquals("0.0000", formatUsd(0))
        assertEquals(1_600_000L, expectedQuestionNanoUsd(0, 0))
        assertEquals(500L, expectedQuestionNanoUsd(1_000, 2))
    }

    @Test
    fun theUserTurnKeepsFactsAndQuestionApart() {
        val turn = chatUserTurn(" How am I doing? ", PLAN_TODAY, AnswerStyle.BRIEF, listOf(ChatFacts("get_today", PLAN_TODAY, "km")))
        assertTrue(turn.startsWith("CONTEXT (data from Stride):\nToday is Thursday 2026-12-10.\n{\"tool\":\"get_today\""))
        assertTrue(turn.endsWith("QUESTION:\nHow am I doing?"))
        assertTrue("TRAINING LIMIT" !in turn)
        listOf(TrainingLimit.REST, TrainingLimit.EASY, TrainingLimit(90)).forEach { limit ->
            val held = chatUserTurn("How am I doing?", PLAN_TODAY, AnswerStyle.BRIEF, emptyList(), limit)
            assertTrue(held.indexOf(limit.instruction) in held.indexOf("Today is")..held.indexOf("QUESTION:"))
            assertTrue(!Regex("(?i)\\b(ill|illness|fever|cold|symptoms?)\\b").containsMatchIn(limit.instruction), "never why")
        }
    }

    /** A one-tap explanation gets the same limit, without the chat's tools and the hold stated above its answers. */
    @Test
    fun anExplanationIsToldTheLimit() {
        val facts = CoachFacts(subject = CoachFacts.SUBJECT_TREND, distanceUnit = "km")
        assertTrue("TRAINING LIMIT" !in coachUserPrompt(facts))
        listOf(TrainingLimit.REST, TrainingLimit.EASY, TrainingLimit(90)).forEach { limit ->
            val prompt = coachUserPrompt(facts, limit)
            assertEquals(coachUserPrompt(facts) + "\n\n" + limit.explanationInstruction, prompt)
            assertEquals(!limit.rests, "No run is longer than ${limit.maxMin} minutes" in prompt)
            assertTrue(!Regex("(?i)\\b(ill|illness|fever|cold|symptoms?|tools|above)\\b").containsMatchIn(limit.explanationInstruction))
        }
    }
}
