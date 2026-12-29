package org.stride.core.shared.race

import kotlin.math.roundToInt
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.vdot.VdotTimeTrial
import org.stride.core.shared.plan.PlanBuilder
import org.stride.core.shared.today.TodayFormat

/** The time-trial form as typed. */
@Serializable
data class TimeTrialDraft(
    /** YYYY-MM-DD. */
    val date: String,
    /** One of [TimeTrialForms.DISTANCES_M]; null for a typed distance. */
    val distanceM: Double? = TimeTrialForms.DEFAULT_DISTANCE_M,
    val customDistance: String = "",
    val time: String = "",
    /** The temperature it was run in, °C; null when the runner did not say. */
    val tempC: Int? = null,
    /** The logged trial this form changes; null while adding one. */
    val editing: VdotTimeTrial? = null
)

/** What a form cannot be saved for. */
@Serializable
enum class TimeTrialProblem {
    /** The distance cannot be read. */
    @SerialName("distance")
    DISTANCE,

    /** The time cannot be read. */
    @SerialName("time")
    TIME,

    /** The engine's own reason, in [TimeTrialCheck.message]. */
    @SerialName("rule")
    RULE
}

/** A checked form: the [trial] to store, or the [problem]. */
@Serializable
data class TimeTrialCheck(val trial: VdotTimeTrial? = null, val problem: TimeTrialProblem? = null, val message: String? = null)

/** A logged time trial as text: "5 km" and "21:50". */
@Serializable
data class TimeTrialText(val distance: String, val time: String)

/** A usual distance as the form offers it: "5 km", "12.5" track laps. */
@Serializable
data class TimeTrialDistance(val distanceM: Double, val text: String, val laps: String)

/** The time-trial form, which both apps fill and read the same way. */
object TimeTrialForms {
    /** The usual time-trial distances. */
    val DISTANCES_M = listOf(3_000.0, 5_000.0, 10_000.0)
    const val DEFAULT_DISTANCE_M = 5_000.0

    /** The temperature the form starts at once it is asked for, and how far it goes, °C. */
    const val START_TEMP_C = 20
    const val MIN_TEMP_C = -20
    const val MAX_TEMP_C = 45
    private const val TRACK_LAP_M = 400.0
    private const val METRES_PER_KM = 1_000.0

    fun distances(): List<TimeTrialDistance> = DISTANCES_M.map {
        TimeTrialDistance(it, distanceText(it, imperial = false), TodayFormat.number(it / TRACK_LAP_M, 1).removeSuffix(".0"))
    }

    fun text(trial: VdotTimeTrial, imperial: Boolean) =
        TimeTrialText(distanceText(trial.distanceM, imperial), TodayFormat.duration(trial.timeSec))

    /** A usual distance keeps its name, "5 km", in both units. */
    fun distanceText(metres: Double, imperial: Boolean): String {
        val usual = DISTANCES_M.firstOrNull { it == metres } ?: return TodayFormat.distanceWithUnit(metres, imperial, 2)
        return "${(usual / METRES_PER_KM).roundToInt()} km"
    }

    /** The form filled in from a logged trial. */
    fun draft(trial: VdotTimeTrial, imperial: Boolean): TimeTrialDraft {
        val usual = DISTANCES_M.firstOrNull { it == trial.distanceM }
        return TimeTrialDraft(
            date = trial.date,
            distanceM = usual,
            customDistance = if (usual == null) PlanBuilder.formatCustomDistance(trial.distanceM, imperial) else "",
            time = TodayFormat.duration(trial.timeSec),
            tempC = trial.tempC?.roundToInt(),
            editing = trial
        )
    }

    /** Checks [draft] as of [today]. */
    fun check(draft: TimeTrialDraft, today: String, imperial: Boolean): TimeTrialCheck {
        val distance = distance(draft, imperial) ?: return TimeTrialCheck(problem = TimeTrialProblem.DISTANCE)
        val time = time(draft, imperial) ?: return TimeTrialCheck(problem = TimeTrialProblem.TIME)
        return when (val made = TimeTrials.build(TimeTrialEntry(draft.date, distance, time, conditions(draft)), today)) {
            is TimeTrialOutcome.Valid -> TimeTrialCheck(trial = made.trial)
            is TimeTrialOutcome.Invalid -> TimeTrialCheck(problem = TimeTrialProblem.RULE, message = made.message)
        }
    }

    /** The distance, m; null when it cannot be read. One left as it was keeps the stored value: the text shown is rounded. */
    fun distance(draft: TimeTrialDraft, imperial: Boolean): Double? {
        draft.distanceM?.let { return it }
        val asSaved = draft.editing?.takeIf { t -> draft(t, imperial).run { distanceM == null && customDistance == draft.customDistance } }
        return asSaved?.distanceM ?: PlanBuilder.parseCustomDistance(draft.customDistance, imperial)
    }

    /** The time, s, as [distance]. */
    fun time(draft: TimeTrialDraft, imperial: Boolean): Double? =
        draft.editing?.takeIf { draft(it, imperial).time == draft.time }?.timeSec ?: PlanBuilder.parseGoalTime(draft.time)

    /** What the form does not show (altitude, dew point) stays as it was; a new temperature drops the old dew point. */
    fun conditions(draft: TimeTrialDraft): RaceConditions {
        val old = draft.editing
        val sameTemp = old != null && old.tempC?.roundToInt() == draft.tempC
        return RaceConditions(
            altitudeM = old?.altitudeM,
            tempC = if (sameTemp) old?.tempC else draft.tempC?.toDouble(),
            dewPointC = old?.dewPointC?.takeIf { sameTemp }
        )
    }
}
