package org.stride.core.shared.plan

import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.RaceDistance

/** A marathon whose runner may have the longer long runs (#1219). */
object LongerLongRuns {
    val marathon = PlanFormRequest(distance = RaceDistance.MARATHON, raceDate = "2027-04-18")

    /** Four weeks of [weekKm] km, a third of it in Sunday's run, before Monday 2026-12-14. */
    fun context(weekKm: Double) = PlanBuildContext(
        today = "2026-12-13",
        createdAt = "2026-12-13T08:00:00Z",
        planId = "p",
        profile = AthleteProfile(vdot = 50.0),
        activities = (0..3).flatMap { week ->
            listOf(8 to 0.25, 10 to 0.25, 11 to 0.2, 13 to 0.3).map { (day, share) ->
                val date = "2026-${if (day - week * 7 > 0) 12 else 11}-" +
                    (if (day - week * 7 > 0) day - week * 7 else day - week * 7 + 30).toString().padStart(2, '0')
                val m = weekKm * share * 1000
                PlanActivityRow("$week-$day", date, "RUN", m, m / 3)
            }
        }
    )

    fun built(asks: Boolean = true): PlanBuildOutcome.Built =
        PlanBuilder.build(marathon.copy(preferences = PlanPreferences(extraLongRuns = asks)), context(70.0)) as PlanBuildOutcome.Built
}
