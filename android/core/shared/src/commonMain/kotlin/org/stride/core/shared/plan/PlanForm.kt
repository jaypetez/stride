package org.stride.core.shared.plan

import kotlinx.serialization.Serializable
import org.stride.core.science.coach.resolveRaceDistanceM
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.planDayDate
import org.stride.core.science.vdot.RacePredictions
import org.stride.core.shared.race.CockpitGoal
import org.stride.core.shared.race.cockpitGoal
import org.stride.core.shared.today.CheckInAnswers
import org.stride.core.shared.today.CheckInHoldState
import org.stride.core.shared.today.lastHeldDay
import org.stride.core.shared.today.over
import org.stride.core.shared.today.raceHold

/** One day of a new plan that is not as the builder first made it, because of a check-in: "Long run, 9.4 km" before. */
@Serializable
data class LightDay(
    /** YYYY-MM-DD. */
    val date: String,
    /** Null for a rest day. */
    val before: String?,
    val after: String?
)

/** What the plan of a form would be, to read before it is made. Nothing of it is saved. */
@Serializable
data class PlanFormPreview(
    /** The plan by week, as the Season view draws it once it is made; null when no plan can be made. */
    val season: PlanSeason?,
    /** The switch for longer long runs (#1219); null when the race is no marathon, or no plan can be made. */
    val longRuns: LongRunSwitch?,
    /** The goal time against the runner's fitness; null without a goal time, and for a race that a check-in holds. */
    val goal: CockpitGoal?,
    /** The days a check-in keeps short, easy or free, in order. */
    val lightDays: List<LightDay>,
    /** What the plan says on a race a check-in holds; null when it holds none, or says nothing. */
    val heldRace: String?,
    /** Why no plan can be made, in plain words; empty when one can, or when nothing more is known than that. */
    val refusals: List<String>,
    /** A plan can be made. */
    val fits: Boolean
)

/**
 * The plan form with everything a plan is made from: the history, the [kept] check-ins and the plan it replaces ([before]).
 * Without one, [deleted] is the plan deleted last: longer long runs wait for what it knows of (#1219), and no day of the new
 * plan is eased for it, as on Android. [beforeState] and [progress] are the stored adaptation and the progress of either. What
 * is shown before the plan is made ([preview]) and what is saved ([build]) come from the same steps. [log] has the days of
 * the plans before: longer long runs wait for a break it tells of too.
 */
class PlanForm(
    private val request: PlanFormRequest,
    private val context: PlanBuildContext,
    private val kept: CheckInAnswers,
    private val before: TrainingPlan? = null,
    beforeState: String? = null,
    private val progress: PlanProgress? = null,
    private val deleted: TrainingPlan? = null,
    log: PlanDayLog = PlanDayLog()
) {
    private val today = context.today
    private val held = kept.heldDays(today, before)
    private val eased: String? =
        (held.map { it.to } + listOfNotNull(kept.lastHeldDay(today), adaptationLogOrNull(beforeState)?.easedUntil)).maxOrNull()

    /** The last break in the plans' days ([lastLongRunBreak]). A deleted plan is not asked: the log has its days up to then. */
    private val broke: String? by lazy {
        val saved = before?.let { AdaptPlan(it, PlanGuardrailContext(), adaptationLogOrNull(beforeState)) }
        val runs = context.activities.filter { PlanBuilder.sportOf(it).isRun }.mapTo(mutableSetOf()) { it.localDate }
        lastLongRunBreak(log.daysWith(saved, progress, today), runs, today)
    }

    /** The last day longer long runs wait for; only a plan that asks for them waits for a break. */
    private fun PlanFormRequest.easedUntil(): String? =
        listOfNotNull(eased, if (preferences?.extraLongRuns == true) broke else null).maxOrNull()

    /**
     * The plan to save. The days the check-ins hold are eased, and get no more than [before] had on them. Longer long runs
     * wait for what the check-ins and the plan before know of a break, an illness or pain (#1219).
     */
    fun build(): PlanBuildOutcome = made(request).eased(request)

    private fun made(request: PlanFormRequest): PlanBuildOutcome =
        PlanBuilder.build(request, context, ReplacedPlan(before ?: deleted, progress, request.easedUntil()))

    private fun PlanBuildOutcome.eased(request: PlanFormRequest): PlanBuildOutcome =
        easedOn(held, before, today, request.easedUntil(), deleted)

    /**
     * What [build] would save now, as the screens would show it, with the goal time judged by [predictions]. Null while a
     * check-in has stopped training: then no plan, pace or goal time is talked about.
     */
    fun preview(imperial: Boolean, predictions: RacePredictions?): PlanFormPreview? {
        val hold = kept.state(today)
        if (hold.stopped) return null
        val longRuns = LongRunSwitch.of(request, imperial) { made(it).eased(it) }
        // As "Build my plan" asks: never for longer long runs that the switch refuses.
        val asked = if (longRuns?.available == false) request.withNormalLongRuns() else request
        val first = made(asked)
        val saved = first.eased(asked)
        val plan = (saved as? PlanBuildOutcome.Built)?.plan
        val shown = plan?.let { hold.over(it, null, today) }
        val raceDate = request.raceDate.takeIf { request.kind == PlanKind.RACE }
        return PlanFormPreview(
            season = shown?.let { PlanSeason.build(it, hold, null, today, imperial, (saved as? PlanBuildOutcome.Built)?.safety) },
            longRuns = longRuns,
            goal = goal(hold, plan, raceDate, predictions, imperial),
            lightDays = if (first is PlanBuildOutcome.Built && shown != null) lightDays(first.plan, shown.plan, imperial) else emptyList(),
            heldRace = shown?.raceWords(raceDate),
            refusals = when (saved) {
                is PlanBuildOutcome.Built -> emptyList()
                is PlanBuildOutcome.Invalid -> listOf(saved.message)
                is PlanBuildOutcome.Failed -> saved.reasons
            },
            fits = plan != null
        )
    }

    private fun PlanFormRequest.withNormalLongRuns() = copy(preferences = preferences?.copy(extraLongRuns = null))

    private fun goal(
        hold: CheckInHoldState,
        plan: TrainingPlan?,
        raceDate: String?,
        predictions: RacePredictions?,
        imperial: Boolean
    ): CockpitGoal? {
        val time = request.goalTimeSec?.takeIf { it > 0 } ?: return null
        if (raceDate == null || hold.raceHold(plan, raceDate, today)?.coversRace == true) return null
        val goal = RaceGoal(request.distance, customDistanceM = request.customDistanceM, date = raceDate, goalTimeSec = time)
        return cockpitGoal(goal, predictions, resolveRaceDistanceM(goal), imperial)
    }

    /** The days of [now] that differ from [first]. A longer long run that went away is the switch's to tell, a race its own line's. */
    private fun lightDays(first: TrainingPlan, now: TrainingPlan, imperial: Boolean): List<LightDay> {
        val after = now.weeks.flatMap { w -> w.days.map { planDayDate(now, w, it) to (w to it) } }.toMap()
        return first.weeks.flatMap { week ->
            week.days.mapNotNull { day ->
                val date = planDayDate(first, week, day)
                val (weekNow, dayNow) = after[date] ?: return@mapNotNull null
                val told = week.extraLongRun == true && weekNow.extraLongRun != true && day.sessions.any { it.type == WorkoutType.LONG }
                val race = day.sessions.any { it.type == WorkoutType.RACE }
                if (told || race || !PlanSafety.differs(day, dayNow)) return@mapNotNull null
                LightDay(date, PlanSafety.dayText(day, imperial), PlanSafety.dayText(dayNow, imperial))
            }
        }.sortedBy { it.date }
    }
}
