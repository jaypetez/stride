package org.stride.core.shared.today

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.resolveRaceDistanceM
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PlannedSession
import org.stride.core.science.plan.planSessions
import org.stride.core.shared.race.RaceFinishes
import org.stride.core.shared.race.raceDate

/*
 * When a race counts as run (#1275), so that no check-in ends with a warm-up or with a run of another day. The one copy both
 * apps use. [over], [holdingRaces], [planInHold] and [shown] ask for the distance themselves.
 */

/**
 * A plan's progress twice: [all] as it is stored, for showing, and [ran] for what a check-in may still hold. A run of the
 * day before can be matched to a race, and a race can be marked done early: [ran] has no such race.
 */
data class PlanDone(val all: PlanProgress?, val ran: PlanProgress?)

fun TrainingPlan.raceSessions(): List<PlannedSession> = planSessions(this).filter { it.session.type == WorkoutType.RACE }

private val DONE = setOf(PlanSessionStatus.COMPLETED, PlanSessionStatus.PARTIAL)

/**
 * This without the races of [plan] that are not run on [today]. A race is run from its own day on, and only when the runner
 * said so on that day or later, or when its run started on that day ([startedOn]: local start dates by activity id). A race
 * that stands on its run alone is the matcher's, so that a hold can ask for its distance ([wholeRaces]).
 */
fun PlanProgress.racesRun(plan: TrainingPlan, today: String, zone: TimeZone, startedOn: Map<String, String>): PlanProgress {
    val races = plan.raceSessions().mapTo(mutableSetOf()) { it.key }
    fun saidSo(race: PlanProgressEntry) = overrides.any {
        it.key == race.key && it.action == PlanProgressAction.DONE &&
            it.setAt.localDate(zone).let { day -> day != null && day >= race.date }
    }
    return copy(
        entries = entries.mapNotNull { e ->
            when {
                e.key !in races || e.status !in DONE -> e
                today < e.date -> null
                saidSo(e) -> e
                startedOn[e.activityId] == e.date -> e.copy(source = PlanProgressSource.MATCHER)
                else -> null
            }
        }
    )
}

private fun String.localDate(zone: TimeZone): String? =
    runCatching { kotlin.time.Instant.parse(this).toLocalDateTime(zone).date.toString() }.getOrNull()

/**
 * This without the races of [saved] that were run over less than their distance, by the race page's rule, unless the runner
 * said they are done: a warm-up does not end a hold.
 */
fun PlanProgress.wholeRaces(saved: TrainingPlan): PlanProgress {
    val short = saved.raceSessions().associate { race ->
        val metres = if (race.date == saved.raceDate()) resolveRaceDistanceM(saved.goal) else race.session.targetDistanceM
        race.key to (metres ?: 0.0) * RaceFinishes.MIN_DISTANCE_SHARE
    }
    return copy(
        entries = entries.filterNot { e ->
            val least = short[e.key]
            least != null && e.status in DONE && e.source == PlanProgressSource.MATCHER && (e.actualDistanceM ?: 0.0) < least
        }
    )
}

/** [wholeRaces], and no race of a day after [today]: what every hold reads, also when it is handed the stored progress. */
internal fun PlanProgress.racesFor(saved: TrainingPlan, today: String): PlanProgress {
    val ahead = saved.raceSessions().filter { it.date > today }.mapTo(mutableSetOf()) { it.key }
    val whole = wholeRaces(saved)
    if (whole.entries.none { it.key in ahead && it.status in DONE }) return whole
    return whole.copy(entries = whole.entries.filterNot { it.key in ahead && it.status in DONE })
}

/** What was run of [saved] while this holds anything today or its race: then a race takes its whole distance. [ran]: [PlanDone.ran]. */
fun CheckInHoldState.ranUnder(saved: TrainingPlan?, ran: PlanProgress?, today: String): PlanProgress? {
    if (saved == null) return ran
    val holds = stopped || illness != IllnessKind.NONE || painPhase != null
    val race = saved.raceDate()?.let { raceHold(saved, it, today) }?.coversRace == true
    return if (holds || race) ran?.wholeRaces(saved) else ran
}

/** The race of this saved plan was run, by the rule that leaves a day already run out of a hold ([ranKeys]). [ran] as in [ranUnder]. */
fun TrainingPlan.raceRun(ran: PlanProgress?): Boolean {
    val date = raceDate() ?: return false
    val keys = ranKeys(this, ran)
    return raceSessions().any { it.date == date && it.key in keys }
}

/** A check-in holds a race on [raceDate] that is still to be run: no surface sends the runner to it. [saved] as in [raceHold]. */
fun CheckInHoldState.holdsRace(saved: TrainingPlan?, ran: PlanProgress?, raceDate: String, today: String): Boolean {
    val run = saved?.raceDate() == raceDate && saved.raceRun(ran?.wholeRaces(saved))
    return !run && raceHold(saved, raceDate, today)?.coversRace == true
}
