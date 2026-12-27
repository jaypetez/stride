package org.stride.core.science.plan

import org.stride.core.science.coach.makeSession
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.TrainingDay
import org.stride.core.science.vdot.VdotSource

/*
 * The disruptions.json fixtures (scripts/science-golden.mts: disruptionHandPlan / disruptionLived): hand-built plans
 * of one 7-letter string per week, lived up to asOf.
 */

const val D_START = "2026-03-02"
const val HAND_THRESHOLD_MPS = 3.8

val HAND = listOf("RQEEERL", "RQEEERL", "RQEEERL", "REEEERX")

/** One 7-letter string per week (R rest, E easy 45 or [easyMin], Q threshold 50, L long 90, X race 40 min). */
fun disruptionHandPlan(spec: List<String>, phases: List<PlanPhase> = emptyList(), easyMin: Double = 45.0): TrainingPlan {
    val end = DateKeys.addDays(D_START, spec.size * 7 - 1)
    return TrainingPlan(
        id = "hand",
        createdAt = "${D_START}T00:00:00Z",
        goal = RaceGoal(distance = RaceDistance.TEN_K, name = "10k", date = end),
        startDate = D_START,
        endDate = end,
        weeks = spec.mapIndexed { wi, w ->
            danielsWeekTotals(
                PlanWeek(
                    weekNumber = wi + 1,
                    phase = phases.getOrNull(wi) ?: PlanPhase.BUILD,
                    focus = "test",
                    days = w.mapIndexed { di, c ->
                        val date = DateKeys.addDays(D_START, wi * 7 + di)
                        val session = when (c) {
                            'R' -> makeSession(WorkoutType.REST, 0.0, HAND_THRESHOLD_MPS, date = date)
                            'E' -> makeSession(WorkoutType.EASY, easyMin, HAND_THRESHOLD_MPS, date = date)
                            'Q' -> makeSession(WorkoutType.THRESHOLD, 50.0, HAND_THRESHOLD_MPS, date = date)
                            'L' -> makeSession(WorkoutType.LONG, 90.0, HAND_THRESHOLD_MPS, date = date)
                            else -> makeSession(WorkoutType.RACE, 40.0, HAND_THRESHOLD_MPS, date = date)
                        }
                        PlanDay(day = di + 1, date = date, sessions = listOf(session))
                    }
                )
            )
        }
    )
}

/** A plan lived up to asOf: its runs, daily loads and progress. */
data class DisruptionLived(val runs: List<PlanHistoryRun>, val dailyLoads: List<TrainingDay>, val progress: PlanProgress)

/** Six weeks of 5 runs a week before D_START, then every plan session before `asOf - missed` run as planned. */
@Suppress("LoopWithTooManyJumpStatements") // mirrors the generator loop
fun disruptionLived(plan: TrainingPlan, km: Double, asOf: String, missed: Int): DisruptionLived {
    val runs = mutableListOf<PlanHistoryRun>()
    for (k in 1..42) {
        val dow = k % 7
        if (dow == 0 || dow == 3) continue
        runs += PlanHistoryRun(DateKeys.addDays(D_START, -k), (if (dow == 1) km * 0.3 else km * 0.7 / 4) * 1000, "run")
    }
    val entries = mutableListOf<PlanProgressEntry>()
    val cut = DateKeys.addDays(asOf, -missed)
    for (s in planSessions(plan)) {
        if (s.date >= asOf) continue
        val planned = s.session.targetDistanceM ?: 0.0
        val base = PlanProgressEntry(s.key, s.date, s.index, PlanSessionStatus.MISSED, source = PlanProgressSource.MATCHER)
        if (s.date >= cut || planned <= 0) {
            entries += base
            continue
        }
        runs += PlanHistoryRun(s.date, planned, "run")
        entries += base.copy(status = PlanSessionStatus.COMPLETED, actualDistanceM = planned, activityId = "a-${s.key}")
    }
    return DisruptionLived(runs, runs.map { TrainingDay(it.date, 3600.0) }, PlanProgress(plan.id, asOf, entries))
}

/** The 12-week Daniels 10k (goal 40:00) the 7+ day gap cases re-plan. */
fun disruptionDanielsPlan(): TrainingPlan = buildAthletePlan(
    danielsPlanInputs(
        DanielsPlanInputsParams(
            profile = AthleteProfile(),
            runs = disruptionLived(disruptionHandPlan(HAND), 50.0, D_START, 0).runs,
            asOf = DateKeys.addDays(D_START, -1),
            currentVdot = GivenVdot(50.0, VdotSource.RACE)
        )
    ),
    AthletePlanParams(
        goal = RaceGoal(distance = RaceDistance.TEN_K, name = "10k", goalTimeSec = 2400.0, date = DateKeys.addDays(D_START, 83)),
        startDate = D_START,
        weeks = 12,
        asOf = D_START,
        planId = "p"
    )
).result.plan
