package org.stride.core.shared.coach

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.makeSession
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.shared.plan.PlanEditor
import org.stride.core.shared.today.CheckInAnswer
import org.stride.core.shared.today.CheckInHold
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.TodayAnswer
import org.stride.core.shared.today.TodayAnswerKind
import org.stride.core.shared.today.answerAfterPain
import org.stride.core.shared.today.checkInHold
import org.stride.core.shared.today.sessionView
import org.stride.core.shared.today.suggestionInHold

/** On an easy day the coach allows the run Today shows: no longer one, and no shorter one either. */
class EasyLimitTest {
    private fun run(minutes: Int, type: WorkoutType = WorkoutType.EASY) = makeSession(type, minutes.toDouble(), THRESHOLD_MPS, date = DAY)

    private fun shows(vararg sessions: WorkoutSuggestion): TodayAnswer {
        val views = sessions.mapIndexed { i, s -> sessionView(s, i, null, false) }
        return TodayAnswer(TodayAnswerKind.SESSION, DAY, session = views.first(), others = views.drop(1))
    }

    /** What Today shows of [answer] once mild pain is reported. */
    private fun sore(answer: TodayAnswer): TodayAnswer {
        val report = PainReport(PainArea.KNEE, PainSeverity.MILD, changesStride = false)
        return answerAfterPain(answer, PlanEditor.painWithoutPlan(report, DAY), false)
    }

    private fun ill(symptom: IllnessKind, answered: String): CheckInHold =
        assertNotNull(checkInHold(CheckInAnswer(symptom, answered, answered), DAY))

    /** The model is told [minutes], may quote them, and its words are held to them. */
    private fun assertLimit(minutes: Int, limit: TrainingLimit, vararg tooLong: String) {
        assertEquals(minutes, limit.maxMin)
        assertTrue("No run is longer than $minutes minutes" in limit.instruction, limit.instruction)
        val reply = "Run $minutes minutes easy today."
        assertTrue(keepsToLimit(reply, limit), reply)
        assertEquals(reply, checkChatReply(reply, listOf(ChatFacts("get_today", DAY, "km")), limit).text)
        for (said in tooLong.toList() + "Run ${minutes + 1} minutes easy today.") assertFalse(keepsToLimit(said, limit), said)
    }

    @Test
    fun mildPainAllowsWhatTodayShows() {
        val limit = easyLimit(sore(shows(run(120))), hold = null)
        assertLimit(90, limit, "Run easy for 2 hours today.", "Run easy for 120 minutes today.")
        assertTrue(keepsToLimit("90 minutes easy.", limit))
    }

    @Test
    fun afterAFeverItIsNeverOverFortyFiveMinutes() {
        val hold = ill(IllnessKind.SYSTEMIC, FEVER_DAY)
        assertEquals(CheckInPhase.EASY, hold.phase)
        val eased = assertNotNull(IllnessKind.SYSTEMIC.suggestionInHold(run(97), hold.phase))
        assertLimit(45, easyLimit(shows(eased), hold), "Run easy for 97 minutes today.", "Run easy for an hour today.")
        // Even if Today ever showed more.
        assertLimit(45, easyLimit(shows(run(97)), hold))
        assertLimit(20, easyLimit(shows(run(20)), hold), "Run easy for 45 minutes today.")
    }

    @Test
    fun aHeadColdFollowsTodayToo() {
        val hold = ill(IllnessKind.ABOVE_NECK, DAY)
        assertLimit(45, easyLimit(shows(assertNotNull(IllnessKind.ABOVE_NECK.suggestionInHold(run(97), hold.phase))), hold))
        assertLimit(30, easyLimit(shows(run(30)), hold), "Run easy for 45 minutes today.")
    }

    @Test
    fun aShortDayStaysShort() = assertLimit(30, easyLimit(shows(run(30)), hold = null), "Run easy for 45 minutes today.")

    /** Meant: the illness's cap and then pain's share of it, the more careful result. Not just the stricter of the two. */
    @Test
    fun illnessAndMildPainTogetherAreCappedAndThenShared() {
        val hold = ill(IllnessKind.ABOVE_NECK, DAY)
        val capped = shows(assertNotNull(IllnessKind.ABOVE_NECK.suggestionInHold(run(120), hold.phase)))
        assertLimit(34, easyLimit(sore(capped), hold), "Run easy for 45 minutes today.")
    }

    @Test
    fun withoutARunOrItsLengthItIsFortyFiveMinutes() {
        val done = PlanProgressEntry(
            key = "$DAY.0",
            date = DAY,
            index = 0,
            status = PlanSessionStatus.COMPLETED,
            source = PlanProgressSource.MATCHER
        )
        val cases = mapOf(
            "rest" to TodayAnswer(TodayAnswerKind.REST, DAY),
            "a rest session" to shows(run(0, WorkoutType.REST)),
            "no plan and no data" to TodayAnswer(TodayAnswerKind.NONE, DAY),
            "no length" to shows(run(90).copy(targetDurationSec = null)),
            "one of two without a length" to shows(run(90), run(30).copy(targetDurationSec = null)),
            "already run" to TodayAnswer(TodayAnswerKind.DONE, DAY, session = sessionView(run(90), 0, done, false))
        )
        for ((case, answer) in cases) {
            assertEquals(TrainingLimit.EASY, easyLimit(answer, hold = null), case)
            // On a day of a pain stage the coach allows no run that Today does not have.
            val sore = if ("without a length" in case || case == "no length") TrainingLimit.EASY else TrainingLimit.REST
            assertEquals(sore, easyLimit(answer, hold = null, painHeld = true), "$case, a pain day")
        }
        assertLimit(30, easyLimit(shows(run(30)), hold = null, painHeld = true))
        assertLimit(45, TrainingLimit.EASY)
        assertLimit(40, easyLimit(shows(run(25), run(40)), hold = null))
    }

    @Test
    fun aRestDayBlocksEveryRun() {
        assertTrue(TrainingLimit.REST.rests)
        assertFalse("minutes" in TrainingLimit.REST.instruction)
        for (minutes in listOf(1, 10, 30, 45, 90)) {
            assertFalse(keepsToLimit("Run $minutes minutes easy today.", TrainingLimit.REST), "$minutes")
        }
        assertTrue(keepsToLimit("Rest today.", TrainingLimit.REST))
    }

    private companion object {
        const val THRESHOLD_MPS = 4.0
        const val DAY = "2026-12-10"

        /** Two days of rest, so [DAY] is its first easy one. */
        const val FEVER_DAY = "2026-12-08"
    }
}
