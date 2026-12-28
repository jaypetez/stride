package org.stride.feature.plan

import java.time.LocalDate
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.RaceDistance
import org.stride.core.shared.plan.PlanActivityRow
import org.stride.core.shared.plan.PlanBuildContext
import org.stride.core.shared.plan.PlanBuildOutcome
import org.stride.core.shared.plan.PlanBuilder
import org.stride.core.shared.plan.PlanFormRequest

/** An 18-week marathon plan with longer long runs (#1219), after four weeks of 70 km. */
internal object LongerLongRunsPlan {
    private val sunday = LocalDate.parse("2026-11-01")
    private val runs = (0L..3L).flatMap { week ->
        listOf(5L to 17_500.0, 3L to 17_500.0, 2L to 14_000.0, 0L to 21_000.0).map { (back, metres) ->
            val day = "${sunday.minusDays(week * 7 + back)}"
            PlanActivityRow(day, day, "RUN", metres, metres / 3)
        }
    }

    val built = PlanBuilder.build(
        PlanFormRequest(
            distance = RaceDistance.MARATHON,
            raceDate = "2027-03-07",
            preferences = PlanPreferences(extraLongRuns = true)
        ),
        PlanBuildContext(
            today = "$sunday",
            createdAt = "${sunday}T08:00:00Z",
            planId = "longer",
            profile = AthleteProfile(vdot = 50.0),
            activities = runs
        )
    ) as PlanBuildOutcome.Built
}
