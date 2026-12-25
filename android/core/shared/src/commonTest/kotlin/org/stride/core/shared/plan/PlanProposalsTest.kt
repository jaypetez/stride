package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.DisruptionChange
import org.stride.core.science.plan.PlanEditRequest
import org.stride.core.shared.coach.PlanProposal
import org.stride.core.shared.coach.PlanProposalKind

class PlanProposalsTest {
    private fun run(minutes: Int) =
        WorkoutSuggestion(type = WorkoutType.EASY, title = "Easy", description = "", rationale = "", targetDurationSec = minutes * 60.0)

    private val plan = TrainingPlan(
        id = "p",
        createdAt = "2026-11-01T00:00:00Z",
        goal = RaceGoal(distance = RaceDistance.TEN_K),
        startDate = "2026-11-02",
        weeks = listOf(
            PlanWeek(
                weekNumber = 1,
                phase = PlanPhase.BASE,
                focus = "",
                days = listOf(
                    PlanDay(1, "2026-11-02", listOf(run(50))),
                    PlanDay(2, "2026-11-03", emptyList()),
                    PlanDay(3, "2026-11-04", listOf(run(12)))
                )
            )
        )
    )

    @Test
    fun aRunMovesToARestDayAndSwapsWithAnotherRun() {
        assertEquals(PlanEditRequest.Move("2026-11-02", "2026-11-03"), moveRequest(plan, "2026-11-02", "2026-11-03"))
        assertEquals(PlanEditRequest.Swap("2026-11-02", "2026-11-04"), moveRequest(plan, "2026-11-02", "2026-11-04"))
    }

    @Test
    fun eachSuggestionIsAnEditThatNeverAddsLoad() {
        fun request(kind: PlanProposalKind, date: String, to: String? = null) = proposalRequest(plan, PlanProposal(kind, date, to))
        assertEquals(PlanEditRequest.Skip("2026-11-02"), request(PlanProposalKind.SKIP_SESSION, "2026-11-02"))
        assertEquals(PlanEditRequest.TimeOff("2026-11-02", "2026-11-02"), request(PlanProposalKind.BLOCK_DAY, "2026-11-02"))
        assertEquals(PlanEditRequest.Move("2026-11-02", "2026-11-03"), request(PlanProposalKind.MOVE_SESSION, "2026-11-02", "2026-11-03"))
        assertNull(request(PlanProposalKind.MOVE_SESSION, "2026-11-02"))
        // 75% of 50 min is 37.5: down to 35. A short run stays at the shortest useful one.
        assertEquals(PlanEditRequest.Shorten("2026-11-02", 35.0), request(PlanProposalKind.EASE_SESSION, "2026-11-02"))
        assertEquals(PlanEditRequest.Shorten("2026-11-04", 10.0), request(PlanProposalKind.EASE_SESSION, "2026-11-04"))
    }

    @Test
    fun movedRunsAreKeptForOneUndoAndGoneAfterARebuild() {
        val log = AdaptationLog()
        assertEquals(log, log.withMoved(emptyList()), "a log without moves is stored as before")
        val moved = log.withMoved(listOf("2026-11-04"))
        assertEquals(listOf("2026-11-04"), moved.movedFrom("2026-11-02"))
        assertEquals(emptyList(), moved.movedFrom("2026-11-05"))
        assertEquals(emptyList(), moved.afterUndo().movedFrom("2026-11-02"))
        val rebuilt = moved.withMoved(emptyList())
        assertEquals(emptyList(), rebuilt.movedFrom("2026-11-02"))
        assertEquals(listOf("2026-11-04"), rebuilt.afterUndo().movedFrom("2026-11-02"))
    }

    private fun change(key: String, date: String, vararg days: String) = AppliedAdaptation(
        key = key,
        kind = AdaptationKind.GAP,
        date = date,
        revision = 2,
        reasons = listOf("why"),
        changes = days.map { DisruptionChange(it, "a", "b", "c") }
    )

    /** Shown first for 7 days and in every week it changes; after that it is history. */
    @Test
    fun aChangeIsNewsForAWeekOrWhileItsDaysAreThisWeek() {
        val monday = "2026-11-02"
        val short = change("a", "2026-11-16", "2026-11-16", "2026-11-17")
        assertTrue(short.isNews(monday, "2026-11-16"))
        assertTrue(short.isNews(monday, "2026-11-23"), "seven days on")
        assertFalse(short.isNews(monday, "2026-11-24"))
        assertFalse(short.isNews(monday, "2026-12-25"))
        val long = change("b", "2026-11-16", "2026-11-16", "2026-11-30")
        assertTrue(long.isNews(monday, "2026-12-06"), "the Sunday of a week it changed")
        assertFalse(long.isNews(monday, "2026-12-07"))
    }

    @Test
    fun aReplacedChangeGoesIntoTheHistory() {
        val first = AdaptationLog(lastChange = change("a", "2026-11-10"))
        assertEquals(first, first.keeping(null))
        assertEquals(first, first.keeping(first), "the same change is not its own history")
        val second = first.copy(lastChange = change("b", "2026-11-12")).keeping(first)
        assertEquals(listOf("a"), second.history.map { it.key })
        val third = second.copy(lastChange = change("c", "2026-11-14")).keeping(second)
        assertEquals(listOf("b", "a"), third.history.map { it.key }, "newest first")
        assertEquals(listOf("b", "a"), third.afterUndo().history.map { it.key }, "an undone change was never kept")
        assertFalse("history" in Json.encodeToString(AdaptationLog.serializer(), first), "a log without history is stored as before")
    }
}
