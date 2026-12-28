package org.stride.core.shared.today

import org.stride.core.model.DailyLoadPoint
import org.stride.core.model.DailyWellness
import org.stride.core.model.FormBand
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.AcwrFlag
import org.stride.core.science.model.Readiness
import org.stride.core.science.model.Units
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.plan.RecoveryDay
import org.stride.core.science.plan.RunDistance
import org.stride.core.science.plan.RunSpike
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.easeWorkout
import org.stride.core.science.plan.recentRunSpike
import org.stride.core.science.pmc.LoadOverview
import org.stride.core.science.pmc.RUNNING_LOAD_SPORTS
import org.stride.core.science.pmc.SportLoad
import org.stride.core.science.pmc.loadOverview
import org.stride.core.science.pmc.splitLoads
import org.stride.core.science.wellness.ReadinessV2Input
import org.stride.core.science.wellness.readinessV2
import org.stride.core.shared.fuel.leaves
import org.stride.core.shared.readiness.RecoverySources

/** What the training data says of today, before any check-in. Both apps build it with [todayInsights]. */
data class TodayInsights(
    val today: String,
    val form: DailyLoadPoint?,
    val band: FormBand?,
    val acwr: Double?,
    val acwrFlag: AcwrFlag?,
    val thisWeek: TodayVolume,
    val lastWeek: TodayVolume,
    /** The suggestion, null when there is none. Show it only [inRecovery] after a race and [after] today's check-in. */
    val nextWorkout: WorkoutSuggestion?,
    /** Readiness v1's score, which the older iOS screens show; no Android screen reads it. Null without a resting HR in the last 37 days. */
    val readiness: Readiness? = null,
    /**
     * What readiness v2 reads as of today, without the illness check-in ([after] adds it and `readinessScreen` builds the
     * screen). [nextWorkout] is [suggestedWorkout] after v2, which only keeps or eases it.
     */
    val readinessInput: ReadinessV2Input = ReadinessV2Input(today, emptyList(), emptyList()),
    val suggestedWorkout: WorkoutSuggestion? = null,
    /** Total and running load side by side; null without any load. */
    val load: LoadOverview? = null,
    /** The biggest single-run spike of the last 7 days: information only. Null when there was none. */
    val runSpike: RunSpike? = null,
    /** The easy days after a fever ([after]). */
    val recovering: Boolean = false
) {
    /** The same day inside the recovery block after a race: the suggestion is what [day] of it leaves. Null changes nothing. */
    fun inRecovery(day: RecoveryDay?): TodayInsights = if (day == null) {
        this
    } else {
        copy(nextWorkout = day.leaves(nextWorkout), suggestedWorkout = day.leaves(suggestedWorkout))
    }

    /**
     * The same day after a check-in of [illness], in [phase] of its hold: readiness knows of it, and a suggestion it
     * rules out is eased or gone.
     */
    fun after(illness: IllnessKind, phase: CheckInPhase? = null): TodayInsights {
        // After a fever's rest days come easy ones; "rest until you are better" would no longer be true.
        val recovering = illness == IllnessKind.SYSTEMIC && phase == CheckInPhase.EASY
        return copy(
            nextWorkout = nextWorkout?.let { illness.suggestionInHold(it, phase) },
            suggestedWorkout = suggestedWorkout?.let { illness.suggestionInHold(it, phase) },
            readinessInput = readinessInput.copy(illness = if (recovering) IllnessKind.ABOVE_NECK else illness),
            recovering = recovering
        )
    }
}

/**
 * Today's insights from the stored [rows], every activity's load with its sport, [loads], and what readiness v2 reads,
 * [recovery]. Fatigue comes from total load; the load ratio that limits running comes from the runs alone.
 */
fun todayInsights(rows: TodayRows, loads: List<SportLoad>, recovery: RecoverySources): TodayInsights {
    val today = rows.today.toString()
    val numbers = todayNumbers(rows)
    val load = loads.takeIf { it.isNotEmpty() }?.let { loadOverview(splitLoads(it), today) }
    val readinessInput = recovery.input(today)
    val suggested = suggestWorkout(rows, numbers.form, load?.runningRatio)
    return TodayInsights(
        today = today,
        form = numbers.form,
        band = numbers.band,
        acwr = numbers.acwr?.acwr,
        acwrFlag = numbers.acwr?.flag,
        thisWeek = numbers.thisWeek,
        lastWeek = numbers.lastWeek,
        // Readiness v2 only keeps or eases the suggestion.
        nextWorkout = suggested?.let { easeWorkout(it, readinessV2(readinessInput)) },
        readiness = numbers.readiness,
        readinessInput = readinessInput,
        suggestedWorkout = suggested,
        load = load,
        runSpike = runSpike(loads, rows.profile.units, today)
    )
}

private fun runSpike(loads: List<SportLoad>, units: Units, today: String): RunSpike? =
    recentRunSpike(loads.filter { it.sportType in RUNNING_LOAD_SPORTS }.map { RunDistance(it.date, it.distanceM) }, today, units)

/**
 * [TodayData] from what Today reads, for the answer and for the shared texts built on it (the morning report, the
 * home-screen widget). [view] is today's adapted session, null without a plan. The last run is left out: none of them reads it.
 *
 * [illness] is today's check-in. The plan's view already follows it; the suggestion comes from the training data alone, so
 * it is eased or dropped for the [phase] of the hold; the readiness score knows nothing of the answer ("High" would invite
 * an ill runner out), so any illness drops it. A cardiac stop halts the day even without a plan.
 */
fun TodayInsights.toTodayData(
    view: TodayAdaptation?,
    wellness: DailyWellness?,
    illness: IllnessKind,
    phase: CheckInPhase? = null
): TodayData = TodayData(
    today = today,
    isEmpty = form == null && thisWeek.runs == 0 && lastWeek.runs == 0,
    form = form,
    band = band,
    acwr = acwr,
    acwrFlag = acwrFlag,
    lastRun = null,
    thisWeek = thisWeek,
    lastWeek = lastWeek,
    wellness = wellness,
    nextWorkout = nextWorkout?.let { illness.suggestionInHold(it, phase) },
    readiness = null,
    recovery = readinessV2(readinessInput).takeIf { illness == IllnessKind.NONE },
    hasPlan = view != null,
    // A stop holds without a plan, and before the plan's view has caught up with it.
    plan = if (illness == IllnessKind.CARDIAC && view?.halted != true) stoppedToday(today) else view?.let(::planTodayView),
    illness = illness,
    checkInPhase = phase
)
