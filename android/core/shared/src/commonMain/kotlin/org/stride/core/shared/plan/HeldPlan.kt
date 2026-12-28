package org.stride.core.shared.plan

import kotlin.math.roundToInt
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.PlanHold
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.asShown
import org.stride.core.science.plan.danielsWeekTotals
import org.stride.core.science.plan.hasHardWork
import org.stride.core.science.plan.holdOn
import org.stride.core.science.plan.planDayDate
import org.stride.core.science.plan.planSessions
import org.stride.core.science.plan.validatePlan
import org.stride.core.shared.today.CheckInHold
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.EASY_FOR_NOW
import org.stride.core.shared.today.NO_RUNNING_FOR_NOW
import org.stride.core.shared.today.easyMaxMin
import org.stride.core.shared.today.leaves
import org.stride.core.shared.today.painShare
import org.stride.core.shared.today.phaseOn
import org.stride.core.shared.today.planInHold
import org.stride.core.shared.today.ranKeys
import org.stride.core.shared.today.sessionInHold
import org.stride.core.shared.today.shareLeft
import org.stride.core.shared.today.withRacesHeld

/** One day a check-in holds: what the plan has on it, and what is left of that. */
data class HeldDay(
    val date: String,
    val planned: List<WorkoutSuggestion>,
    val now: List<WorkoutSuggestion>,
    /** The longest easy run an illness allows, in minutes; null when only pain holds the day, whose runs are a share of the plan's. */
    val maxMin: Int? = null,
    /** A check-in holds the day; false when only another rule changed it (low readiness, a return after a break). */
    val byCheckIn: Boolean = true,
    /** [planned] by the names the plan's screens show ([asShown]): for words only. */
    val names: List<WorkoutSuggestion> = planned
) {
    /** The plan had a run on it, and now it rests. */
    val rests: Boolean get() = now.all { it.type == WorkoutType.REST } && !planned.all { it.type == WorkoutType.REST }

    /**
     * A check-in holds a race on it. Nothing takes a race out of the plan, but it has no targets and no workout while held.
     * After a break the race is still run, at the targets the break leaves.
     */
    val race: Boolean get() = byCheckIn && now.any { it.type == WorkoutType.RACE }

    /** The planned minutes of session [index] when it is the same easy run, cut to [maxMin]; null for any other change. */
    fun cutFrom(index: Int): Int? = cutFrom(names[index], now[index], maxMin)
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
    /** The days held from today on, by date; the ones the plan leaves free too. Today also when another rule alone eased it. */
    val days: Map<String, HeldDay> = emptyMap(),
    /** The illness hold behind them; null without one. */
    val hold: CheckInHold? = null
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
    if (hold == null || until == null) return HeldPlan(saved).withEasedToday(saved, progress, today, view)
    val safe = planInHold(saved, hold, today, ranKeys(saved, progress)).byDate()
    val other = view?.takeIf { it.id == saved.id }?.byDate().orEmpty()
    val names = saved.asShown(progress).byDate()
    val held = saved.byDate().filterKeys { it in today..until }.mapValues { (date, planned) ->
        val rule = safe[date] ?: planned
        val now = other[date]?.takeIf { it.easesOn(rule) } ?: rule
        // A pain check-in saved in the plan lowers the illness's minutes: they no longer say how long the run is.
        val maxMin = hold.symptom.easyMaxMin.takeIf { saved.painShare(date) == 1.0 }
        heldDay(date, planned, now, maxMin, names.getValue(date))
    }
    return HeldPlan(saved.withDays(held), until = until, days = held, hold = hold)
}

/**
 * No check-in holds [today], and [view] still made its run easier (low readiness, a return after a break): that is the run
 * to show, so the Plan tab, the calendar, the watch and the coach give the one Today does. A race the break leaves at a
 * slower pace is eased too. The saved plan stays as it is.
 */
private fun HeldPlan.withEasedToday(saved: TrainingPlan, progress: PlanProgress?, today: String, view: TrainingPlan?): HeldPlan {
    val planned = saved.byDate()[today] ?: return this
    val now = view?.takeIf { it.id == saved.id }?.byDate()?.get(today)
        ?.takeIf { !it.runsAs(planned) && it.easesOn(planned, slowerRace = true) } ?: return this
    val names = saved.asShown(progress).byDate().getValue(today)
    val day = heldDay(today, planned, now, maxMin = null, names).copy(byCheckIn = false)
    return copy(plan = saved.withDays(mapOf(today to day)), days = mapOf(today to day))
}

/**
 * This plan with a pain answer the runner has not confirmed: on each day of its [stages] rest or easy running, and after
 * them what the engine's own proposal ([eased]) changed to keep the week in its limits. [view] is as in [heldPlan]. On a
 * day an illness holds too the run is the one saving the eased plan would leave: the stage's share of what is planned, and
 * at most that share of the illness's minutes. So saving never makes a run longer. [saved] stays as it is.
 */
fun HeldPlan.withPain(
    saved: TrainingPlan,
    stages: List<PlanHold>,
    eased: TrainingPlan?,
    progress: PlanProgress?,
    today: String,
    view: TrainingPlan? = null
): HeldPlan {
    val last = stages.maxOfOrNull { it.to }
    if (stopped || last == null || last < today) return this
    val ran = ranKeys(saved, progress)
    val run = planSessions(saved).filter { it.key in ran }.map { it.date }.toSet()
    val proposed = eased?.takeIf { it.id == saved.id }?.byDate().orEmpty()
    val seen = view?.takeIf { it.id == saved.id }?.byDate().orEmpty()
    val names = saved.asShown(progress).byDate()
    val more = saved.byDate().filterKeys { it >= today }.mapNotNull { (date, planned) ->
        val stage = holdOn(stages, date)
        val now = when {
            date in run -> planned.takeIf { stage != null && date !in days }

            stage == null -> proposed[date]?.takeIf { it != planned && it.size == planned.size && date !in days }

            else -> {
                val left = stage.shareLeft(saved, date)
                val rule = planned.map { stage.leaves(it, left) }
                val given = proposed[date]?.takeIf { it.easesOn(rule) } ?: rule
                val ill = hold?.takeIf { date in days }
                if (ill != null) {
                    days.getValue(date).with(given, ill, minOf(stage.share ?: 1.0, saved.painShare(date)))
                } else {
                    seen[date]?.takeIf { it.size == given.size }?.zip(given) { was, g -> stage.strictest(was, g, left) } ?: given
                }
            }
        }
        // Pain shortened the run further: the illness's minutes no longer say how long it is.
        val maxMin = days[date]?.takeIf { it.now == now }?.maxMin
        now?.let { date to heldDay(date, planned, it, maxMin, names.getValue(date)) }
    }
    val all = days + more
    return copy(plan = saved.withDays(all), until = maxOf(until ?: last, last), days = all)
}

/** This plan with the races on days of a pain stage in the [saved] plan held too ([TrainingPlan.withRacesHeld]). */
fun HeldPlan.withRacesHeld(saved: TrainingPlan, progress: PlanProgress?, today: String): HeldPlan {
    if (stopped) return this
    val before = plan.byDate()
    val now = plan.withRacesHeld(saved, today, ranKeys(saved, progress))
    val held = now.byDate().filter { (date, sessions) -> sessions != before[date] }
    if (held.isEmpty()) return this
    val planned = saved.byDate()
    val names = saved.asShown(progress).byDate()
    val more = held.mapValues { (date, left) ->
        HeldDay(date, planned.getValue(date), left, days[date]?.maxMin, names = names.getValue(date))
    }
    return copy(plan = now, days = days + more)
}

/**
 * This plan, about to be saved over the one that shows [shown] on [today], with no run today longer than there: low readiness
 * can have swapped today's session for a shorter easy run, which the saved plan would not know. What only an [illness]'s own
 * limit cut stays out, as that ends with the illness.
 */
fun TrainingPlan.noLongerThan(shown: TrainingPlan, today: String, illness: IllnessKind?): TrainingPlan {
    val now = shown.byDate()[today] ?: return this
    val illnessMax = illness?.let { it.easyMaxMin * painShare(today) * SECONDS_PER_MINUTE }
    fun keep(s: WorkoutSuggestion, was: WorkoutSuggestion): WorkoutSuggestion {
        val most = was.targetDurationSec ?: return s
        val longer = isAdaptable(s) && !hasHardWork(was) && most < (s.targetDurationSec ?: 0.0)
        return if (longer && (illnessMax == null || most in 1.0..<illnessMax)) was.copy(rationale = s.rationale) else s
    }
    return copy(
        weeks = weeks.map { w ->
            val days = w.days.map { d ->
                val held = planDayDate(this, w, d) == today && d.sessions.size == now.size
                if (held) d.copy(sessions = d.sessions.zip(now, ::keep)) else d
            }
            if (days == w.days) w else danielsWeekTotals(w.copy(days = days))
        }
    )
}

/**
 * This plan, about to be saved over the one every screen shows as [shown], with today no longer than there ([noLongerThan])
 * while that passes its limits. Itself while training is stopped.
 */
fun AdaptPlan.noLongerToday(shown: HeldPlan, today: String, illness: IllnessKind?): AdaptPlan {
    if (shown.stopped) return this
    val kept = plan.noLongerThan(shown.plan, today, illness)
    return if (kept != plan && validatePlan(kept, context).valid) copy(plan = kept) else this
}

private fun isAdaptable(s: WorkoutSuggestion) = s.type != WorkoutType.REST && s.type != WorkoutType.RACE

/** This day of an illness's [hold] with a pain stage on it too, which leaves [eased] of the plan: each limit once, [share] on both. */
private fun HeldDay.with(eased: List<WorkoutSuggestion>, hold: CheckInHold, share: Double): List<WorkoutSuggestion> {
    val both = eased.map { sessionInHold(it, hold.symptom, hold.phaseOn(date), share) }
    return now.zip(both) { was, b -> was.takeIf { listOf(was).easesOn(listOf(b)) } ?: b }
}

/** What an earlier rule left of a session ([before]) after this stage too, or the plain [rule] when that is less. */
private fun PlanHold.strictest(before: WorkoutSuggestion, rule: WorkoutSuggestion, left: Double): WorkoutSuggestion {
    val both = leaves(before, left)
    return if (before.type == WorkoutType.RACE || listOf(both).easesOn(listOf(rule))) both else rule
}

/**
 * The same sessions to run. After a break the view notes the runner's fitness of now on every session; a race still to be run
 * at its own pace over its own distance is the planned one.
 */
internal fun List<WorkoutSuggestion>.runsAs(planned: List<WorkoutSuggestion>): Boolean =
    size == planned.size && zip(planned).all { (s, was) ->
        s == was || (was.type == WorkoutType.RACE && s == was.copy(vdot = s.vdot, thresholdSpeedMps = s.thresholdSpeedMps))
    }

/**
 * Every session runs as the [rule]'s own, is a rest, or an easy run that is provably no longer. With [slowerRace] also the
 * same race at a slower pace. A shorter time never eases a race: that is a faster one.
 */
private fun List<WorkoutSuggestion>.easesOn(rule: List<WorkoutSuggestion>, slowerRace: Boolean = false): Boolean =
    size == rule.size && zip(rule).all { (s, r) ->
        val time = s.targetDurationSec
        val most = r.targetDurationSec
        val rests = s.type == WorkoutType.REST && r.type != WorkoutType.RACE
        val isRun = s.type != WorkoutType.RACE && r.type != WorkoutType.REST
        val shorter = isRun && !hasHardWork(s) && time != null && most != null && time <= most
        listOf(s).runsAs(listOf(r)) || rests || shorter || (slowerRace && s.isSlowerRaceThan(r))
    }

/** The race of [planned] over the same distance, at a slower pace. */
private fun WorkoutSuggestion.isSlowerRaceThan(planned: WorkoutSuggestion): Boolean {
    val pace = targetPaceSecPerKm ?: return false
    val was = planned.targetPaceSecPerKm ?: return false
    val sameRace = type == WorkoutType.RACE && planned.type == WorkoutType.RACE && targetDistanceM == planned.targetDistanceM
    return sameRace && pace > was && (targetDurationSec ?: 0.0) >= (planned.targetDurationSec ?: 0.0)
}

private fun cutFrom(was: WorkoutSuggestion, now: WorkoutSuggestion, maxMin: Int?): Int? =
    was.targetDurationSec?.let { (it / SECONDS_PER_MINUTE).roundToInt() }
        ?.takeIf { maxMin != null && it > maxMin && now.type != WorkoutType.REST && PlanModels.titleOf(was) == PlanModels.titleOf(now) }

private fun heldDay(
    date: String,
    planned: List<WorkoutSuggestion>,
    now: List<WorkoutSuggestion>,
    maxMin: Int?,
    names: List<WorkoutSuggestion>
) = HeldDay(date, planned, planned.indices.map { words(planned[it], now[it], maxMin, names[it]) }, maxMin, names = names)

/** What was planned and why it changed. The calendar shows it to other apps, so it names no illness. */
private fun words(was: WorkoutSuggestion, now: WorkoutSuggestion, maxMin: Int?, name: WorkoutSuggestion): WorkoutSuggestion {
    if (now == was || now.type == WorkoutType.RACE) return now
    val title = PlanModels.titleOf(name)
    val minutes = cutFrom(name, now, maxMin)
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

/** No run moves onto or off a day the check-in holds. */
fun PlanWeekModel.under(held: HeldPlan): PlanWeekModel =
    if (held.days.isEmpty()) this else copy(days = days.map { if (held.holds(it.date)) it.copy(canEdit = false) else it })
