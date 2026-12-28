package org.stride.core.shared.race

import kotlinx.serialization.Serializable
import org.stride.core.science.pacing.ElevationPoint

/** Which state the race is in, with what a check-in leaves of it: the head of every page about the race. */
@Serializable
data class RaceState(
    val kind: RacePage.Kind,
    val hasPlan: Boolean = false,
    /** Why training is stopped; empty while it is not. */
    val messages: List<String> = emptyList(),
    /** Set for [RacePage.Kind.HELD], and for [RacePage.Kind.AHEAD] when a hold ends before the race. */
    val hold: RaceHoldNote? = null
) {
    companion object {
        fun of(page: RacePage) = RaceState(page.kind, page.hasPlan, page.messages, page.hold)
    }
}

/** A time the runner can go back to with one tap. */
@Serializable
data class PacingChoice(
    /** What to store as [RacePlanInputs.targetSec]; null is the default ([RaceTargets.choose]). */
    val targetSec: Double?,
    /** Ask first: the goal is rated out of reach for now, and is only raced on purpose. */
    val ask: Boolean
)

/** The race pacing page, for the app's own screen only. */
@Serializable
data class PacingPage(
    val state: RaceState,
    /** Only for [RacePage.Kind.AHEAD]. */
    val ahead: PacingAhead? = null
)

/** The splits as the runner set them up. */
@Serializable
data class PacingAhead(
    val raceDate: String,
    val distanceM: Double,
    val goal: CockpitGoal,
    val prediction: CockpitPrediction?,
    /** The time paced for, and where it comes from; null when there is none. */
    val target: RaceTarget?,
    /** Null without a time to pace for, and when it cannot be paced ([problem]). */
    val splits: RaceDayModel?,
    /** Why it cannot be paced, shown as is. */
    val problem: String?,
    /** [RaceDayModel.splits] five at a time; null when they are few enough to show at once. */
    val brief: List<RaceDaySplit>?,
    val perMile: Boolean,
    val negativeSplit: Boolean,
    val conditions: ExpectedConditions?,
    /** What to store when the runner adds a forecast. */
    val firstConditions: ExpectedConditions,
    /** Null without [conditions]. */
    val weather: WeatherSteps?,
    val hasCourse: Boolean,
    val courseName: String?,
    /** Null without a course. */
    val coursePicture: CoursePicture?,
    /** The band to share or print; null without splits. */
    val band: PaceBand?,
    /** The runner saved their splits. */
    val ready: Boolean,
    /** Back to the goal time; null when it is the one in use, or there is none. */
    val toGoal: PacingChoice?,
    /** To the likely time; null when it is the one in use, or there is no goal to choose it over. */
    val toPrediction: PacingChoice?
) {
    companion object {
        fun of(hub: RaceHub.Ahead, imperial: Boolean): PacingAhead {
            val splits = hub.pacing
            val perMile = hub.inputs.mileSplits ?: imperial
            return PacingAhead(
                raceDate = hub.cockpit.raceDate,
                distanceM = hub.cockpit.distanceM,
                goal = hub.cockpit.goal,
                prediction = hub.cockpit.prediction,
                target = hub.target,
                splits = splits,
                problem = (hub.outcome as? RaceDayOutcome.Invalid)?.message,
                brief = splits?.let { RaceSplits.brief(it.splits, perMile) },
                perMile = perMile,
                negativeSplit = hub.inputs.negativeSplit,
                conditions = hub.inputs.conditions,
                firstConditions = WeatherSteps.FIRST,
                weather = hub.inputs.conditions?.let(WeatherSteps::of),
                hasCourse = hub.inputs.course != null,
                courseName = hub.inputs.courseName,
                coursePicture = hub.inputs.course?.let { CoursePicture.of(it, splits, imperial) },
                band = splits?.let(PaceBand::of),
                ready = hub.inputs.splitsReady,
                toGoal = hub.toGoal,
                toPrediction = hub.toPrediction
            )
        }
    }
}

/** Back to the goal time; null when it is the one in use, or there is none. */
val RaceHub.Ahead.toGoal: PacingChoice?
    get() {
        val goal = cockpit.goal.timeSec ?: return null
        if (target?.source == RaceTargetSource.GOAL) return null
        // The default is the goal, or the likely time while the goal is too fast.
        val tooFast = target?.goalTooFast == true
        return PacingChoice(targetSec = goal.takeIf { tooFast }, ask = tooFast)
    }

/** To the likely time; null when it is the one in use, or there is no goal to choose it over. */
val RaceHub.Ahead.toPrediction: PacingChoice?
    get() {
        val likely = cockpit.prediction?.medianSec ?: return null
        if (cockpit.goal.timeSec == null || target?.source == RaceTargetSource.PREDICTION) return null
        return PacingChoice(targetSec = likely.takeUnless { target?.goalTooFast == true }, ask = false)
    }

private const val SECONDS_PER_MINUTE = 60.0

/** The target [minutes] later or earlier, from what is stored, or from the time [shownSec] on screen before the first change. */
fun RacePlanInputs.steppedBy(minutes: Int, shownSec: Double?): RacePlanInputs {
    val from = targetSec ?: shownSec ?: return this
    return copy(targetSec = (from + minutes * SECONDS_PER_MINUTE).coerceAtLeast(SECONDS_PER_MINUTE))
}

/** A course file read for one race: the course, or why it is not used (shown as is). */
@Serializable
data class CourseFile(
    /** Resampled to 100 m, as it is stored. */
    val course: List<ElevationPoint>? = null,
    val problem: String? = null
)
