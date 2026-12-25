package org.stride.core.shared.plan

import kotlin.math.roundToInt
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.danielsWeekTotals
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.science.plan.planDayDate
import org.stride.core.shared.today.CheckInHold
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.EASY_FOR_NOW
import org.stride.core.shared.today.NO_RUNNING_FOR_NOW
import org.stride.core.shared.today.easyMaxMin
import org.stride.core.shared.today.planInHold

/** One day a check-in holds: what the plan has on it, and what is left of that. */
data class HeldDay(
    val date: String,
    val planned: List<WorkoutSuggestion>,
    val now: List<WorkoutSuggestion>,
    /** The longest easy run the check-in allows, in minutes. */
    val maxMin: Int = 0
) {
    /** The plan had a run on it, and now it rests. */
    val rests: Boolean get() = now.all { it.type == WorkoutType.REST } && !planned.all { it.type == WorkoutType.REST }

    /** A race falls on it. Nothing takes a race out of the plan, but it has no targets and no workout while held. */
    val race: Boolean get() = now.any { it.type == WorkoutType.RACE }

    /** The planned minutes of session [index] when it is the same easy run, cut to [maxMin]; null for any other change. */
    fun cutFrom(index: Int): Int? = cutFrom(planned[index], now[index], maxMin)
}

/**
 * The saved plan as a kept check-in leaves it, for everything that draws, exports or sends it. The saved plan itself
 * never changes: when the hold ends or is taken back, [plan] is the saved plan again.
 */
data class HeldPlan(
    /** The plan to show: the held days rested or eased, every other day as saved. */
    val plan: TrainingPlan,
    /** No training at all: show no targets, export and send nothing, and offer no change that adds training. */
    val stopped: Boolean = false,
    /** The last day held; null without a hold or while [stopped]. */
    val until: String? = null,
    /** The days held from today on, by date; the ones the plan leaves free too. */
    val days: Map<String, HeldDay> = emptyMap()
) {
    fun holds(date: String): Boolean = date in days

    /** [other] (the same plan after other rules) with the held days as here. */
    fun over(other: TrainingPlan): TrainingPlan = other.withDays(days)
}

/**
 * [saved] under [hold] on [today]. The days come from the hold's own rule ([planInHold]), never from a view that may not
 * be worked out yet. [view] is today's plan after every rule (readiness can shorten a day further): its version of
 * a held day is used only when it is no longer and has no hard session, so this can only ease. [stopped] holds without
 * a [hold] too (a saved answer that cannot be read).
 */
fun heldPlan(
    saved: TrainingPlan,
    progress: PlanProgress?,
    hold: CheckInHold?,
    stopped: Boolean,
    today: String,
    view: TrainingPlan? = null
): HeldPlan {
    val until = hold?.until
    if (stopped || hold?.phase == CheckInPhase.STOPPED) return HeldPlan(saved, stopped = true)
    if (hold == null || until == null) return HeldPlan(saved)
    val run = progress?.takeIf { it.planId == saved.id }?.entries.orEmpty().filter { it.status in RUN }.map { it.key }.toSet()
    val safe = planInHold(saved, hold, today, run).byDate()
    val other = view?.takeIf { it.id == saved.id }?.byDate().orEmpty()
    val held = saved.byDate().filterKeys { it in today..until }.mapValues { (date, planned) ->
        val rule = safe[date] ?: planned
        val now = other[date]?.takeIf { it.easesOn(rule) } ?: rule
        HeldDay(date, planned, planned.zip(now) { was, s -> words(was, s, hold.symptom.easyMaxMin) }, hold.symptom.easyMaxMin)
    }
    return HeldPlan(saved.withDays(held), until = until, days = held)
}

/** Already run, in whole or in part: it stays as it was planned. */
private val RUN = setOf(PlanSessionStatus.COMPLETED, PlanSessionStatus.PARTIAL)

/** Every session is the [rule]'s own, a rest, or an easy run that is provably no longer. */
private fun List<WorkoutSuggestion>.easesOn(rule: List<WorkoutSuggestion>): Boolean = size == rule.size && zip(rule).all { (s, r) ->
    val time = s.targetDurationSec
    val most = r.targetDurationSec
    val rests = s.type == WorkoutType.REST && r.type != WorkoutType.RACE
    val shorter = r.type != WorkoutType.REST && !isPlannedQuality(s) && time != null && most != null && time <= most
    s == r || rests || shorter
}

private fun cutFrom(was: WorkoutSuggestion, now: WorkoutSuggestion, maxMin: Int): Int? =
    was.targetDurationSec?.let { (it / SECONDS_PER_MINUTE).roundToInt() }
        ?.takeIf { it > maxMin && now.type != WorkoutType.REST && PlanModels.titleOf(was) == PlanModels.titleOf(now) }

/** What was planned and why it changed. The calendar shows it to other apps, so it names no illness. */
private fun words(was: WorkoutSuggestion, now: WorkoutSuggestion, maxMin: Int): WorkoutSuggestion {
    if (now == was || now.type == WorkoutType.RACE) return now
    val title = PlanModels.titleOf(was)
    val minutes = cutFrom(was, now, maxMin)
    val why = when {
        now.type == WorkoutType.REST -> "$title. $NO_RUNNING_FOR_NOW"

        // An easy run stays one: what changed is its length.
        minutes != null -> "$title, $minutes minutes. Up to $maxMin minutes for now."

        else -> "$title. $EASY_FOR_NOW"
    }
    return now.copy(rationale = "Planned: $why")
}

private const val SECONDS_PER_MINUTE = 60

private fun TrainingPlan.byDate(): Map<String, List<WorkoutSuggestion>> =
    weeks.flatMap { w -> w.days.map { planDayDate(this, w, it) to it.sessions } }.toMap()

private fun TrainingPlan.withDays(held: Map<String, HeldDay>): TrainingPlan = copy(
    weeks = weeks.map { w ->
        val days = w.days.map { d -> held[planDayDate(this, w, d)]?.let { d.copy(sessions = it.now) } ?: d }
        if (days == w.days) w else danielsWeekTotals(w.copy(days = days))
    }
)
