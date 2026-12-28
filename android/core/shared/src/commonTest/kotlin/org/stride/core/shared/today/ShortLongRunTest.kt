package org.stride.core.shared.today

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.planDayDate

/** A long run cut under the easy runs of its week is an easy run on every surface (#1223), and still a long run in the plan. */
internal class ShortLongRunTest : DayGoldenCases() {
    /** The plan with [DAY]'s session as a long run cut to 20 minutes, less than the easy runs of its week (#1223). */
    private val shortLongRun: TrainingPlan = plan.copy(
        weeks = plan.weeks.map { w ->
            w.copy(
                days = w.days.map { d ->
                    if (planDayDate(plan, w, d) != DAY) return@map d
                    val s = WorkoutSuggestion(
                        date = DAY,
                        type = WorkoutType.LONG,
                        title = "Long run (20 min)",
                        description = "Run easy.",
                        rationale = "The long run builds endurance.",
                        targetDurationSec = 1200.0,
                        targetDistanceM = 3400.0
                    )
                    d.copy(sessions = listOf(s))
                }
            )
        }
    )

    /** Every surface calls it an easy run, and the plan that is kept still has the long run the rules read. */
    @Test
    fun aShortLongRunIsAnEasyRunEverywhere() {
        val c = Case(DAY)
        val day = read(c, shortLongRun)
        val report = day.report()
        val said = mapOf(
            "today" to report.answer.session?.title,
            "session page" to day.session(DAY, 0).model?.detail?.title,
            "plan page" to day.planPage()?.weeks?.flatMap { it.week.days }?.first { it.date == DAY }?.sessions?.single()?.title,
            "week row" to day.planWeek(null)?.days?.first { it.date == DAY }?.sessions?.single()?.title,
            "session" to day.planSession("$DAY.0")?.title,
            "widget" to day.widget().sessions.first().title,
            "calendar" to day.ics("UTC", NOW),
            "calendar events" to day.exportedPlan()?.let(golden::sessions)?.getValue(DAY)?.single()?.title,
            "watch" to day.watchWeek().first { it.date == DAY }.workout.displayName,
            "coach" to day.coachPlanFacts()?.plan?.today?.single()?.title,
            "morning report" to day.morningReport().toString()
        )
        for ((where, text) in said) {
            assertTrue(assertNotNull(text, where).contains("Easy run"), "$where: $text")
            if (where != "calendar") assertFalse(text.contains("long run", ignoreCase = true), "$where: $text")
        }
        assertNull(report.answer.change, "nothing was changed today")
        val model = assertNotNull(day.session(DAY, 0).model)
        assertFalse(model.needsFuel)
        assertTrue(day.session(DAY, 0).onWatch, "the watch has the run the page shows")
        val page = assertNotNull(day.planPage()).weeks.first { w -> w.week.days.any { it.date == DAY } }
        assertTrue(assertNotNull(page.caps).rows.none { it.letter == null && !it.easy }, "no long run to hold to its limit")
        assertTrue(model.moveDays.isNotEmpty(), "it can still be moved")
        assertEquals(WorkoutType.LONG, golden.sessions(assertNotNull(day.plan)).getValue(DAY).single().type)
    }

    /** What a check-in or tiredness leaves of it is named the same in the plan and on Today. */
    @Test
    fun aShortLongRunUnderACheckIn() {
        val steps = listOf(
            emptyList(),
            listOf(ill(IllnessKind.ABOVE_NECK)),
            listOf(sore(PainSeverity.MILD)),
            listOf(sore(PainSeverity.SEVERE)),
            listOf(ill(IllnessKind.SYSTEMIC)),
            listOf(ill(IllnessKind.ABOVE_NECK), sore(PainSeverity.MODERATE))
        )
        for (s in steps) {
            for (reading in listOf(null, tired)) {
                val day = read(Case(DAY, s, reading = reading), shortLongRun)
                val answer = day.report().answer
                val at = "$s $reading"
                val texts = listOfNotNull(answer.session?.title, answer.change?.planned, answer.change?.sentence, answer.why) +
                    day.planWeek(null)?.days.orEmpty().first { it.date == DAY }.sessions.map { it.title } +
                    listOfNotNull(day.planSession("$DAY.0")?.why) +
                    day.planPage()?.weeks.orEmpty().mapNotNull { it.held["$DAY.0"]?.planned }
                assertFalse(texts.any { "Long run" in it }, "$at: $texts")
            }
        }
    }
}
