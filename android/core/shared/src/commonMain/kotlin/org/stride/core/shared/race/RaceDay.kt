package org.stride.core.shared.race

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.coach.resolveRaceDistanceM
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PmcPoint
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.pacing.ElevationPoint
import org.stride.core.science.pacing.PacingInput
import org.stride.core.science.pacing.PacingPlan
import org.stride.core.science.pacing.PacingSplit
import org.stride.core.science.pacing.PacingStrategy
import org.stride.core.science.pacing.RaceDayVerdict
import org.stride.core.science.pacing.pacingInputError
import org.stride.core.science.pacing.pacingPlan
import org.stride.core.science.pacing.raceDayReadiness
import org.stride.core.science.vdot.PredictionAt
import org.stride.core.shared.today.TodayFormat

/** What the race-day splits are built from. */
class RaceDayRequest(
    /** The race: its distance and name (the plan's goal, or any other). */
    val goal: RaceGoal,
    /** The finish time to pace for, s, before any heat adjustment. */
    val targetSec: Double,
    val imperial: Boolean,
    val strategy: PacingStrategy = PacingStrategy.EVEN,
    /** The course, from `parseGpxProfile`; null paces a flat one. */
    val profile: List<ElevationPoint>? = null,
    val conditions: ExpectedConditions? = null,
    /** With [form], the plan that carries form to race morning. */
    val plan: TrainingPlan? = null,
    /** Today's fitness, fatigue and form (decayed to today, as `formOnDay`). */
    val form: PmcPoint? = null,
    /** The prediction for this distance (`predictionRangeAt`); a faster target is flagged, never blocked. */
    val prediction: PredictionAt? = null
)

sealed interface RaceDayOutcome {
    data class Ready(val model: RaceDayModel) : RaceDayOutcome

    /** The input cannot be paced; [message] is shown as is. */
    data class Invalid(val message: String) : RaceDayOutcome
}

/** Race-day splits, ready to show. The split times sum to [targetSec] exactly. */
@Serializable
data class RaceDayModel(
    val raceName: String,
    val distanceM: Double,
    val distanceText: String,
    /** `even` or `negative`. */
    val strategy: String,
    val strategyText: String,
    /** The time asked for. */
    val goalSec: Double,
    val goalText: String,
    /** What the splits add up to: the goal, slowed for the heat. */
    val targetSec: Double,
    val targetText: String,
    val averagePaceText: String,
    /** True when it is too hot to pace: there are no splits, run by effort. */
    val byEffort: Boolean,
    val halves: RaceDayHalves?,
    val splits: List<RaceDaySplit>,
    val course: RaceDayCourse?,
    val heat: HeatView?,
    val form: RaceDayForm?,
    /** Plain-words cautions; empty when there are none. */
    val notes: List<CockpitNote>,
    /** A compact pace band as plain text, for sharing. */
    val bandText: String
)

@Serializable
data class RaceDayHalves(val firstSec: Double, val secondSec: Double, val text: String)

/** One km or mile (the last may be shorter). */
@Serializable
data class RaceDaySplit(
    val index: Int,
    /** "5", or the distance at the finish, "42.2". */
    val label: String,
    val endM: Double,
    val timeSec: Double,
    val timeText: String,
    val cumulativeSec: Double,
    val cumulativeText: String,
    val paceText: String,
    /** "+1.2%"; null without a course. */
    val gradeText: String?,
    val gainM: Double,
    val lossM: Double
)

@Serializable
data class RaceDayCourse(val gainM: Double, val lossM: Double, val text: String)

@Serializable
enum class RaceDayFormStatus {
    @SerialName("ready")
    READY,

    @SerialName("tired")
    TIRED,

    @SerialName("very_rested")
    VERY_RESTED
}

/** Projected form on race morning; an estimate that assumes the rest of the plan is run as written. */
@Serializable
data class RaceDayForm(val status: RaceDayFormStatus, val statusText: String, val form: Double, val formText: String, val note: String)

/** Builds [RaceDayModel] from core:science's pacing plan. */
object RaceDays {
    private const val BAND_STEP = 5
    private const val BAND_EVERY_SPLIT_MAX_M = 10_000.0

    fun build(r: RaceDayRequest): RaceDayOutcome {
        val distanceM = resolveRaceDistanceM(r.goal)
        val input = PacingInput(
            distanceM = distanceM,
            targetSec = r.targetSec,
            strategy = r.strategy.wire,
            profile = r.profile,
            tempC = r.conditions?.tempC,
            dewPointC = r.conditions?.dewPointC
        )
        pacingInputError(input)?.let { return RaceDayOutcome.Invalid(it) }
        val plan = pacingPlan(input)
        val name = RaceText.raceName(r.goal, distanceM, r.imperial)
        val splits = (if (r.imperial) plan.mile else plan.km).map { split(it, plan, r.imperial) }
        val byEffort = plan.notRecommended
        val strategyText = if (r.strategy == PacingStrategy.NEGATIVE) "Start easy, finish faster" else "Even effort"
        return RaceDayOutcome.Ready(
            RaceDayModel(
                raceName = name,
                distanceM = distanceM,
                distanceText = RaceText.distance(distanceM, r.imperial),
                strategy = plan.strategy,
                strategyText = strategyText,
                goalSec = plan.baseTargetSec,
                goalText = RaceText.time(plan.baseTargetSec),
                targetSec = plan.targetSec,
                targetText = RaceText.time(plan.targetSec),
                averagePaceText = averagePace(plan, r.imperial),
                byEffort = byEffort,
                halves = halves(plan).takeUnless { byEffort },
                splits = splits,
                course = course(plan),
                heat = plan.heat?.let(HeatViews::view),
                form = form(r),
                notes = notes(r, plan),
                bandText = if (byEffort) effortBand(name) else band(name, strategyText, plan, splits, r.imperial)
            )
        )
    }

    private fun averagePace(plan: PacingPlan, imperial: Boolean): String =
        "${RaceText.time(if (imperial) plan.avgPaceSecPerMile else plan.avgPaceSecPerKm)} ${TodayFormat.paceUnit(imperial)}"

    private fun split(s: PacingSplit, plan: PacingPlan, imperial: Boolean) = RaceDaySplit(
        index = s.index,
        label = TodayFormat.distance(s.endM, imperial, 1).removeSuffix(".0"),
        endM = s.endM,
        timeSec = s.timeSec,
        timeText = RaceText.time(s.timeSec),
        cumulativeSec = s.cumulativeSec,
        cumulativeText = RaceText.time(s.cumulativeSec),
        paceText = "${RaceText.time(if (imperial) s.paceSecPerMile else s.paceSecPerKm)} ${TodayFormat.paceUnit(imperial)}",
        gradeText = if (plan.hasProfile) "${TodayFormat.signed(s.gradePct, 1)}%" else null,
        gainM = s.gainM,
        lossM = s.lossM
    )

    private fun halves(plan: PacingPlan) = RaceDayHalves(
        plan.firstHalfSec,
        plan.secondHalfSec,
        "First half ${RaceText.time(plan.firstHalfSec)}, second half ${RaceText.time(plan.secondHalfSec)}"
    )

    private fun course(plan: PacingPlan): RaceDayCourse? {
        if (!plan.hasProfile || plan.notRecommended) return null
        val up = TodayFormat.number(plan.totalGainM, 0)
        val down = TodayFormat.number(plan.totalLossM, 0)
        return RaceDayCourse(plan.totalGainM, plan.totalLossM, "$up m up, $down m down")
    }

    private fun form(r: RaceDayRequest): RaceDayForm? {
        if (r.plan == null || r.form == null) return null
        val p = raceDayReadiness(r.plan, listOf(r.form))
        val tsb = p.projectedTsb ?: return null
        val today = p.daysToRace == 0
        val (status, word, note) = when (p.verdict) {
            RaceDayVerdict.IN_WINDOW ->
                Triple(
                    RaceDayFormStatus.READY,
                    "Fresh and ready",
                    if (today) "You are rested for today." else "Follow the plan and you should be rested on race morning."
                )

            RaceDayVerdict.TOO_FATIGUED ->
                Triple(
                    RaceDayFormStatus.TIRED,
                    "Still tired",
                    if (today) {
                        "You may be a little tired today."
                    } else {
                        "You may be a little tired on race day. Keep the last days short and easy."
                    }
                )

            RaceDayVerdict.TOO_FRESH ->
                Triple(
                    RaceDayFormStatus.VERY_RESTED,
                    "Very rested",
                    if (today) "You are well rested for today." else "You will be well rested. Keep to the short runs in your plan."
                )

            RaceDayVerdict.UNKNOWN -> return null
        }
        return RaceDayForm(status, word, tsb, TodayFormat.signed(tsb), note)
    }

    private fun notes(r: RaceDayRequest, plan: PacingPlan): List<CockpitNote> = buildList {
        val low = r.prediction?.lowSec
        if (low != null && r.targetSec < low) {
            add(
                CockpitNote(
                    "faster_than_predicted",
                    "This target is faster than the quick end of your prediction, ${RaceText.time(low)}. " +
                        "A slower start is safer."
                )
            )
        }
        val added = plan.targetSec - plan.baseTargetSec
        when {
            plan.notRecommended ->
                add(CockpitNote("too_hot", "It is too hot to race for a time. Run by feel, walk when you need to, and stay cool."))

            added >= 1 -> add(
                CockpitNote("slowed_for_heat", "The splits are ${RaceText.time(added)} slower than your target to allow for the heat.")
            )
        }
        add(CockpitNote("general", "General information, not medical advice. Slow down or stop if you feel unwell."))
    }

    /** Every split up to 10 km, else every fifth, with halfway and the finish. */
    private fun band(name: String, strategyText: String, plan: PacingPlan, splits: List<RaceDaySplit>, imperial: Boolean): String {
        val unit = TodayFormat.distanceUnit(imperial)
        val every = if (plan.distanceM <= BAND_EVERY_SPLIT_MAX_M) 1 else BAND_STEP
        val half = plan.distanceM / 2
        val rows = splits.dropLast(1).filter { it.index % every == 0 }.map { it.endM to "${it.label} $unit  ${it.cumulativeText}" }
        val halfway = (half to "Half  ${RaceText.time(plan.firstHalfSec)}").takeIf { every > 1 }
        return buildList {
            add("$name ${RaceText.time(plan.targetSec)}")
            add("$strategyText, ${averagePace(plan, imperial)}")
            (rows + listOfNotNull(halfway)).sortedBy { it.first }.forEach { add(it.second) }
            add("Finish  ${RaceText.time(plan.targetSec)}")
        }.joinToString("\n")
    }

    private fun effortBand(name: String) = "$name\nToo hot to pace: run by feel."
}

/** The race named by [plan]'s goal, for [RaceDayRequest.goal]; null for a fitness build. */
fun raceDayGoal(plan: TrainingPlan): RaceGoal? =
    plan.goal.takeIf { plan.kind != PlanKind.BUILD && !it.date.isNullOrEmpty() }
