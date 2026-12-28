package org.stride.core.shared.race

import kotlin.math.abs
import kotlinx.serialization.Serializable
import org.stride.core.model.RaceGoal as ProfileGoal
import org.stride.core.model.UnitSystem
import org.stride.core.science.coach.resolveRaceDistanceM
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.pacing.ElevationPoint
import org.stride.core.shared.runs.RunsFormat
import org.stride.core.shared.today.TodayFormat

/** A point of [CoursePicture]'s hills: 0 to 1 along the course, and 0 to 1 of the hills' height. */
@Serializable
data class HillPoint(val x: Double, val height: Double)

/** One split's planned pace: where it ends, 0 to 1 along the course, and 0 to 1, faster is higher. */
@Serializable
data class PaceStep(val end: Double, val height: Double)

/** The course as a hill profile, with the planned pace per split as a stepped line. An app only scales it to its picture. */
@Serializable
data class CoursePicture(
    val hills: List<HillPoint>,
    /** Empty when it is too hot to pace. */
    val pace: List<PaceStep>,
    val lowText: String,
    val highText: String,
    /** Null without [pace]. */
    val slowestText: String?,
    val fastestText: String?
) {
    companion object {
        /** A nearly flat course must not look like a mountain: the height spans at least this much. */
        private const val MIN_SPAN_M = 40.0

        /** Splits closer together than this, in s/m, are one pace. */
        private const val FLAT = 1e-4
        private const val MIDDLE = 0.5

        /** Null for a course of no length. */
        fun of(course: List<ElevationPoint>, model: RaceDayModel?, imperial: Boolean): CoursePicture? {
            if (course.size < 2) return null
            val units = if (imperial) UnitSystem.IMPERIAL else UnitSystem.METRIC
            val low = course.minOf { it.elevationM }
            val high = course.maxOf { it.elevationM }
            val start = course.first().distanceM
            val length = (course.last().distanceM - start).coerceAtLeast(1.0)
            val span = maxOf(high - low, MIN_SPAN_M)
            val splits = model?.takeUnless { it.byEffort }?.splits.orEmpty()
            val pace = steps(splits)
            return CoursePicture(
                hills = course.map { HillPoint((it.distanceM - start) / length, (it.elevationM - low) / span) },
                pace = pace,
                lowText = RunsFormat.elevation(low, units),
                highText = RunsFormat.elevation(high, units),
                slowestText = pace.indices.minByOrNull { pace[it].height }?.let { splits[it].paceText },
                fastestText = pace.indices.maxByOrNull { pace[it].height }?.let { splits[it].paceText }
            )
        }

        private fun steps(splits: List<RaceDaySplit>): List<PaceStep> {
            var from = 0.0
            val slowness = splits.map { split ->
                val metres = (split.endM - from).coerceAtLeast(1.0)
                from = split.endM
                split.timeSec / metres
            }
            val fast = slowness.minOrNull() ?: return emptyList()
            val slow = slowness.max()
            // A flat plan runs through the middle.
            return splits.mapIndexed { i, split ->
                PaceStep(split.endM / from, if (slow - fast < FLAT) MIDDLE else (slow - slowness[i]) / (slow - fast))
            }
        }
    }
}

/** The forecast's two steppers: what they show, and what to store for one degree less or more. Null is a step that cannot be taken. */
@Serializable
data class WeatherSteps(
    val tempText: String,
    val dewText: String,
    val cooler: ExpectedConditions?,
    val warmer: ExpectedConditions?,
    val drier: ExpectedConditions?,
    val moreHumid: ExpectedConditions?
) {
    companion object {
        /** Where the steppers start, an ordinary cool spring morning; the runner then sets the forecast. */
        val FIRST = ExpectedConditions(tempC = 12.0, dewPointC = 7.0)

        fun of(now: ExpectedConditions): WeatherSteps {
            val (temp, dew) = now
            return WeatherSteps(
                tempText = degrees(temp),
                dewText = degrees(dew),
                // The dew point can never be above the temperature.
                cooler = usable(temp - 1, minOf(dew, temp - 1)),
                warmer = usable(temp + 1, dew),
                drier = usable(temp, dew - 1),
                moreHumid = usable(temp, dew + 1)
            )
        }

        private fun usable(tempC: Double, dewPointC: Double) =
            ExpectedConditions(tempC, dewPointC).takeIf { HeatViews.problem(it) == null }

        private fun degrees(celsius: Double) = "${TodayFormat.number(celsius, 0)} °C"
    }
}

/** [RaceDayModel.bandText] in the parts the printed band is laid out from. */
@Serializable
data class PaceBand(val title: String, val strategyText: String, val rows: List<Row>) {
    /** "5 km" and the clock there, "24:37". */
    @Serializable
    data class Row(val label: String, val timeText: String)

    companion object {
        private const val GAP = "  "

        /** Null when it is too hot to pace: there is nothing to print. */
        fun of(model: RaceDayModel): PaceBand? {
            if (model.byEffort) return null
            val lines = model.bandText.lines()
            return PaceBand(
                title = lines[0],
                strategyText = lines[1],
                rows = lines.drop(2).map { Row(it.substringBefore(GAP), it.substringAfter(GAP)) }
            )
        }
    }
}

/** What a target, a course and saved splits were made for: the race of one distance. */
object RaceDistances {
    /** The profile's half is 21,097.5 m and a plan's 21,097: within a metre it is the same race. */
    private const val SAME_M = 1.0

    /**
     * Saving [next] gives the race on its day another distance than it had, so that what was entered for the old one is
     * forgotten: the target, the course and the saved splits. The start time and the forecast belong to the day. [before] is the saved plan, else the one just deleted; [profile] is the
     * runner's own goal, which outlives a plan. False for a day without a race until now.
     */
    fun changed(next: TrainingPlan, before: TrainingPlan?, profile: ProfileGoal?): Boolean {
        val date = next.goal.date.takeIf { next.kind != PlanKind.BUILD } ?: return false
        val had = before?.goal?.takeIf { it.date == date }?.let(::resolveRaceDistanceM)
            ?: profile?.takeIf { it.date == date }?.distanceM
            ?: return false
        return abs(had - resolveRaceDistanceM(next.goal)) >= SAME_M
    }
}
