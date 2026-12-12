package org.stride.core.shared.metrics

import org.stride.core.science.model.Activity as SciActivity
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.SportType as SciSport
import org.stride.core.science.race.RACE_CANDIDATE_SCORE
import org.stride.core.science.race.RACE_VDOT_WINDOW_DAYS
import org.stride.core.science.race.RaceContext
import org.stride.core.science.race.RaceResult
import org.stride.core.science.race.detectRace
import org.stride.core.science.race.toRaceResult

private const val SECONDS_PER_DAY = 86_400L
private val RUN_TYPES = setOf(SciSport.RUN, SciSport.TRAIL_RUN, SciSport.TREADMILL_RUN)

/** A science activity paired with its start, so the history window is found without re-parsing ISO dates. */
data class TimedActivity(val startEpochSec: Long, val activity: SciActivity)

/**
 * Same output as core:science `detectRaceResults`, but each run only scans the activities in its 56-day
 * look-back window instead of the whole history (the scorer ignores the rest anyway), so years of runs stay
 * linear. [activities] must be oldest first. core:data's `RaceRepositoryTest` checks it against `detectRaceResults`.
 */
fun detectRaceResultsWindowed(
    activities: List<TimedActivity>,
    profile: AthleteProfile,
    overriddenIds: Set<String>,
    detectedAt: String
): List<RaceResult> {
    val window = RACE_VDOT_WINDOW_DAYS * SECONDS_PER_DAY
    var from = 0
    val out = mutableListOf<RaceResult>()
    for ((i, timed) in activities.withIndex()) {
        while (from < i && activities[from].startEpochSec < timed.startEpochSec - window) from++
        val a = timed.activity
        if (a.sportType !in RUN_TYPES) continue
        // Later runs never count (the scorer only looks back), and it skips the run itself.
        val history = activities.subList(from, i + 1).map { it.activity }
        val d = detectRace(a, RaceContext(profile = profile, history = history))
        if (d.isRace || d.score >= RACE_CANDIDATE_SCORE || a.id in overriddenIds) out += toRaceResult(a, d, detectedAt)
    }
    return out.sortedWith(compareBy<RaceResult> { it.startDate }.thenBy { it.activityId })
}
