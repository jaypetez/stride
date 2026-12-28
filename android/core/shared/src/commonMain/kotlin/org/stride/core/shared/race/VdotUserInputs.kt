package org.stride.core.shared.race

import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable
import org.stride.core.science.heat.heatConditionsError
import org.stride.core.science.plan.GivenVdot
import org.stride.core.science.race.ResolvedRaceResult
import org.stride.core.science.run.RunConditions
import org.stride.core.science.util.jsMathRound
import org.stride.core.science.vdot.VDOT_MAX_DISTANCE_M
import org.stride.core.science.vdot.VDOT_MAX_DURATION_SEC
import org.stride.core.science.vdot.VDOT_MIN_DISTANCE_M
import org.stride.core.science.vdot.VDOT_MIN_DURATION_SEC
import org.stride.core.science.vdot.VdotRaceInput
import org.stride.core.science.vdot.VdotResolution
import org.stride.core.science.vdot.VdotSource
import org.stride.core.science.vdot.VdotTimeTrial

/** What a race was run in: altitude, m, and temperature with its dew point, °C. The VDOT resolver allows for them. */
@Serializable
data class RaceConditions(val altitudeM: Double? = null, val tempC: Double? = null, val dewPointC: Double? = null) {
    val isEmpty: Boolean get() = altitudeM == null && tempC == null && dewPointC == null

    /** The weather for the heat table, which needs both numbers; null when either is missing, so heat is not known. */
    fun weather(): RunConditions? = if (tempC != null && dewPointC != null) RunConditions(tempC, dewPointC) else null
}

/**
 * What the athlete typed in that the VDOT resolver reads: time trials, and race conditions by activity id. The default
 * is nothing recorded, which resolves exactly as before.
 */
@Serializable
data class VdotUserInputs(
    val timeTrials: List<VdotTimeTrial> = emptyList(),
    val raceConditions: Map<String, RaceConditions> = emptyMap()
)

/** This race as the resolver reads it, with the conditions recorded for it. */
fun ResolvedRaceResult.toVdotInput(user: VdotUserInputs = VdotUserInputs()): VdotRaceInput {
    val c = user.raceConditions[activityId]
    return VdotRaceInput(
        activityId = activityId,
        date = date,
        distance = distance,
        movingTime = movingTime,
        vdot = vdot,
        isRace = isRace,
        altitudeM = c?.altitudeM,
        tempC = c?.tempC,
        dewPointC = c?.dewPointC
    )
}

/**
 * The VDOT a new plan is built at when a time trial is the resolver's current source; null otherwise, so a plan
 * without one is built from the profile and recent training as before.
 */
fun planVdotFrom(resolution: VdotResolution): GivenVdot? =
    if (resolution.source == VdotSource.TIME_TRIAL) GivenVdot(resolution.vdot, resolution.source) else null

/** A time trial as the form sends it. */
@Serializable
data class TimeTrialEntry(
    /** YYYY-MM-DD. */
    val date: String,
    val distanceM: Double,
    val timeSec: Double,
    val conditions: RaceConditions = RaceConditions()
)

/** A checked time trial, or why it cannot be saved (shown as is). */
sealed interface TimeTrialOutcome {
    data class Valid(val trial: VdotTimeTrial) : TimeTrialOutcome

    data class Invalid(val message: String) : TimeTrialOutcome
}

/** The rules for typed-in time trials and race conditions, as core `buildTimeTrial` and the `TimeTrial` schema check them. */
object TimeTrials {
    private const val MIN_ALTITUDE_M = -500.0
    private const val MAX_ALTITUDE_M = 9000.0

    /** Why a trial that is changed into one already stored is refused. */
    const val ALREADY_STORED = "You already logged this time trial."

    /** A stable id: the same effort recorded twice is one trial. Mirrors time-trials.ts#timeTrialId. */
    fun id(date: String, distanceM: Double, timeSec: Double): String = "tt-$date-${whole(distanceM)}m-${whole(timeSec)}s"

    /** Why [c] cannot be saved, or null. */
    fun conditionsProblem(c: RaceConditions): String? {
        val altitude = c.altitudeM
        val temp = c.tempC
        val dew = c.dewPointC
        return when {
            altitude != null && altitude !in MIN_ALTITUDE_M..MAX_ALTITUDE_M -> "Altitude must be between -500 and 9000 m."
            dew != null && temp == null -> "A dew point needs a temperature too."
            temp != null -> heatConditionsError(temp, dew ?: temp)
            else -> null
        }
    }

    /** Checks [entry] as of [today] (YYYY-MM-DD). */
    fun build(entry: TimeTrialEntry, today: String): TimeTrialOutcome {
        val problem = when {
            runCatching { LocalDate.parse(entry.date) }.isFailure -> "Pick a date."
            entry.date > today -> "A time trial cannot be dated after today ($today)."
            !(entry.distanceM in VDOT_MIN_DISTANCE_M..VDOT_MAX_DISTANCE_M) -> "The distance must be between 1.5 km and 44.3 km."
            !(entry.timeSec in VDOT_MIN_DURATION_SEC..VDOT_MAX_DURATION_SEC) -> "The time must be between 3:30 and 5:00:00."
            else -> conditionsProblem(entry.conditions)
        }
        if (problem != null) return TimeTrialOutcome.Invalid(problem)
        val c = entry.conditions
        return TimeTrialOutcome.Valid(
            VdotTimeTrial(
                id = id(entry.date, entry.distanceM, entry.timeSec),
                date = entry.date,
                distanceM = entry.distanceM,
                timeSec = entry.timeSec,
                altitudeM = c.altitudeM,
                tempC = c.tempC,
                dewPointC = c.dewPointC
            )
        )
    }

    private fun whole(x: Double): Long = jsMathRound(x).toLong()
}
