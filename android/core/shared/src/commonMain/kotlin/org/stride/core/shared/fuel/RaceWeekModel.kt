package org.stride.core.shared.fuel

import kotlinx.serialization.Serializable
import org.stride.core.science.fuel.FuelSchedule
import org.stride.core.science.fuel.HydrationGuide
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.RaceChecklistEdit
import org.stride.core.science.plan.RaceWeekParams
import org.stride.core.science.plan.RaceWeekPhase
import org.stride.core.science.plan.RaceWeekView
import org.stride.core.science.plan.RaceWeekViewSession
import org.stride.core.science.plan.raceWeekView
import org.stride.core.science.plan.sessionKey
import org.stride.core.shared.plan.PlanModels
import org.stride.core.shared.race.RaceText

/** Race week and race day on one screen, all from stored rows (it works offline). */
@Serializable
data class RaceWeekModel(
    /** The goal's name, when the runner gave one. */
    val raceName: String? = null,
    val week: RaceWeekView,
    /** The race itself, from the plan. */
    val race: RaceWeekViewSession? = null,
    /** When to take fuel in the race; null when hidden for health reasons, or without a race time. */
    val fuel: FuelSchedule? = null,
    val hydration: HydrationGuide,
    /** Health flags hide fuel targets: point to a professional instead. */
    val seeProfessional: Boolean
) {
    /** Today is in the seven days before the race, or race day. */
    val isRaceWeek: Boolean get() = week.phase == RaceWeekPhase.RACE_WEEK || week.phase == RaceWeekPhase.RACE_DAY
}

object RaceWeekScreens {
    /** The race week of [plan]'s goal race; null without a race date (a fitness build has none). */
    fun build(today: String, plan: TrainingPlan, edits: List<RaceChecklistEdit>, fuel: FuelScreenModel): RaceWeekModel? {
        val raceDate = plan.goal.date?.takeIf { plan.kind != PlanKind.BUILD } ?: return null
        val week = raceWeekView(RaceWeekParams(raceDate, today, plan, edits))
        return RaceWeekModel(
            raceName = plan.goal.name,
            week = week,
            race = week.days.last().sessions.firstOrNull { it.type == WorkoutType.RACE },
            fuel = fuel.raceSchedule,
            hydration = fuel.hydration,
            seeProfessional = fuel.seeProfessional
        )
    }

    /**
     * The planned sessions of [week] by date, in the words of the plan's own pages (never the plan's notation). A race
     * shows its distance only: the time to run it in is the pacing page's.
     */
    fun sessions(plan: TrainingPlan, progress: PlanProgress?, week: RaceWeekView, today: String, imperial: Boolean) =
        week.days.associate { day ->
            day.date to day.sessions.mapIndexedNotNull { i, s ->
                PlanModels.session(plan, progress, sessionKey(day.date, i), today, imperial)?.copy(totalsText = totals(s, imperial))
            }
        }

    private fun totals(s: RaceWeekViewSession, imperial: Boolean): String? = listOfNotNull(
        s.targetDurationSec?.takeIf { it > 0 && s.type != WorkoutType.RACE }?.let(RaceText::shortDuration),
        s.targetDistanceM?.takeIf { it > 0 }?.let { RaceText.distance(it, imperial) }
    ).joinToString(" · ").ifEmpty { null }
}
