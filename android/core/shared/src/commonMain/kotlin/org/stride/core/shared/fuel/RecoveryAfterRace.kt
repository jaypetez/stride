package org.stride.core.shared.fuel

import kotlinx.datetime.TimeZone
import org.stride.core.model.Activity
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.RECOVERY_MAX_DAYS
import org.stride.core.science.plan.RecoveryRun
import org.stride.core.science.plan.planSessions
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.metrics.localDate
import org.stride.core.shared.race.RaceFinish
import org.stride.core.shared.race.RaceFinishes
import org.stride.core.shared.race.RaceOutcome
import org.stride.core.shared.race.RacePlanInputs
import org.stride.core.shared.today.CheckInHoldState
import org.stride.core.shared.today.signals

/*
 * Whether the plan's race was run, and the recovery block after it. The one copy both apps use, so the suggestion for a day
 * after the race is never harder on one of them.
 */

/** One run that Records calls a race. */
class RaceRun(val seconds: Double, val metres: Double)

/**
 * The run of [plan]'s race: the longest of [races], the ones Records has on race day, else the run matched to the plan's race
 * session in [done]. Null without one.
 */
fun raceFinish(plan: TrainingPlan, races: List<RaceRun>, done: PlanProgress?, imperial: Boolean): RaceFinish? {
    val race = races.maxByOrNull { it.metres }
    if (race != null) return RaceFinishes.build(plan, race.seconds, race.metres, imperial)
    val key = planSessions(plan).lastOrNull { it.session.type == WorkoutType.RACE }?.key
    val entry = done?.entries?.firstOrNull { it.key == key && it.status == PlanSessionStatus.COMPLETED }
    val seconds = entry?.actualDurationSec
    val metres = entry?.actualDistanceM
    return if (seconds == null || metres == null) null else RaceFinishes.build(plan, seconds, metres, imperial)
}

/** How the race went: the runner's word, else a run of the whole distance. One that stopped short is no finish: ask. */
fun RacePlanInputs.outcomeWith(finish: RaceFinish?): RaceOutcome? =
    outcome ?: RaceOutcome.FINISHED.takeIf { finish?.fullDistance == true }

/** A race that was not finished gets a choice, never a block by itself; one that was not started needs none. */
fun RacePlanInputs.wantsBlock(finish: RaceFinish?): Boolean = when (outcomeWith(finish)) {
    RaceOutcome.FINISHED -> recoveryWanted != false
    RaceOutcome.NOT_FINISHED -> recoveryWanted == true
    RaceOutcome.NOT_STARTED, null -> false
}

/** The days since the race whose readiness can make the block longer, over twice the longest block at most. */
fun recoveryDaysToRead(raceDate: String, today: String): List<String> {
    val last = minOf(today, DateKeys.addDays(raceDate, 2 * RECOVERY_MAX_DAYS))
    return generateSequence(DateKeys.addDays(raceDate, 1)) { DateKeys.addDays(it, 1) }.takeWhile { it <= last }.toList()
}

/** The block after [plan]'s race on [raceDate], as of [today], with every stored activity and the days of [low] readiness. */
@Suppress("LongParameterList") // everything the block is worked out from
fun recoveryAfterRace(
    plan: TrainingPlan,
    raceDate: String,
    today: String,
    activities: List<Activity>,
    zone: TimeZone,
    kept: CheckInHoldState,
    low: List<String>
): RecoveryModel? {
    val runs = activities.filter { it.sport.isRun }
        .map { RecoveryRun(it.localDate(zone), (it.movingTimeSec ?: it.durationSec) / SECONDS_PER_MINUTE) }
    return RecoveryScreens.build(RecoveryInputs(today, plan, raceRun = true, runs = runs, signals = kept.signals(raceDate, today, low)))
}

private const val SECONDS_PER_MINUTE = 60.0
