package org.stride.core.shared.fuel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.makeSession
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.GapBand
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.TrainingGap

/** Race week names a short long run as every other page does (#1223). */
class RaceWeekWordsTest {
    private val today = "2026-12-15"
    private val easy = makeSession(WorkoutType.EASY, 45.0, 3.3)
    private val shortLong = makeSession(WorkoutType.LONG, 30.0, 3.3)
    private val realLong = makeSession(WorkoutType.LONG, 90.0, 3.3)

    private fun plan(second: WorkoutSuggestion) = TrainingPlan(
        id = "p",
        createdAt = "2026-12-10T12:00:00Z",
        goal = RaceGoal(distance = RaceDistance.TEN_K),
        startDate = "2026-12-14",
        weeks = listOf(
            PlanWeek(
                weekNumber = 1,
                phase = PlanPhase.TAPER,
                focus = "",
                days = listOf(PlanDay(1, "2026-12-14", listOf(easy)), PlanDay(2, today, listOf(second)))
            )
        )
    )

    private fun changedFrom(saved: WorkoutSuggestion, now: WorkoutSuggestion?): String? = RaceWeekScreens.changedFrom(
        TodayAdaptation(
            date = today,
            planned = listOf(saved),
            today = listOfNotNull(now),
            plan = null,
            gap = TrainingGap(days = 0, band = GapBand.NONE, firstDay = null, lastDay = null, ongoing = false, missedKeys = emptyList()),
            illness = IllnessKind.NONE,
            deferred = null,
            deload = false,
            halted = false,
            reasons = emptyList(),
            changes = emptyList(),
            vdot = null,
            predictionWidenPct = 0
        ),
        saved = plan(saved),
        shown = plan(now ?: makeSession(WorkoutType.REST, 0.0, 3.3)),
        progress = null,
        imperial = false
    )

    @Test
    fun aShortLongRunIsAnEasyRun() {
        val was = changedFrom(shortLong, null).orEmpty()
        assertTrue(was.startsWith("Easy") && "Long" !in was, was)
        assertTrue(changedFrom(realLong, null).orEmpty().startsWith("Long"))
    }

    @Test
    fun aNameAloneIsNoChange() {
        assertNull(changedFrom(shortLong, shortLong))
        assertNull(changedFrom(realLong, realLong))
        assertEquals(changedFrom(realLong, null), changedFrom(realLong, shortLong), "a real cut still says what was planned")
    }
}
