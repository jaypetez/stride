package org.stride.core.shared.race

import kotlin.math.roundToInt
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.coach.applyHeatToWorkout
import org.stride.core.science.heat.heatAdjustPace
import org.stride.core.science.heat.heatAdjustmentPct
import org.stride.core.science.heat.heatConditionsError
import org.stride.core.science.model.HeatAdjustment
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.shared.today.TodayFormat

/** The weather a race or session is expected in, °C. */
@Serializable
data class ExpectedConditions(val tempC: Double, val dewPointC: Double)

@Serializable
enum class HeatStatus {
    @SerialName("ok")
    OK,

    @SerialName("slower")
    SLOWER,

    /** Over the table: run by effort, no hard running. */
    @SerialName("too_hot")
    TOO_HOT
}

/** What the weather does to running pace. */
@Serializable
data class HeatView(
    val status: HeatStatus,
    val statusText: String,
    /** "24°C, dew point 18°C". */
    val conditionsText: String,
    /** The slowdown in percent; null when [HeatStatus.TOO_HOT]. */
    val slowdownPct: Double?,
    val slowdownText: String?,
    val note: String
)

/** A pace allowed for the weather. The adjusted pace is never faster than the planned one. */
@Serializable
data class HeatPaceView(
    val heat: HeatView,
    val plannedPaceText: String,
    /** Null when too hot for a pace target. */
    val adjustedPaceSecPerKm: Double?,
    val adjustedPaceText: String?
)

/** A session allowed for the weather: slower paces, or a short easy run by effort in place of a hard one. */
@Serializable
data class HeatSessionView(
    val heat: HeatView,
    /** The session to run (the engine's `applyHeatToWorkout`). */
    val session: WorkoutSuggestion,
    /** True when the planned session was replaced by an easier one. */
    val swapped: Boolean,
    val plannedTitle: String,
    val title: String,
    val plannedPaceText: String?,
    val paceText: String?,
    val note: String
)

/**
 * Heat for the screens (RACE-022): the engine's temperature + dew point table as words and formatted paces. Conditions
 * are °C for both distance units. Every function throws [IllegalArgumentException] with [problem]'s message.
 */
object HeatViews {
    /** Why the conditions are unusable (shown as is), or null. */
    fun problem(c: ExpectedConditions): String? = heatConditionsError(c.tempC, c.dewPointC)

    fun conditions(c: ExpectedConditions): HeatView = view(heatAdjustmentPct(c.tempC, c.dewPointC))

    /** A target pace, race pace included. */
    fun pace(secPerKm: Double, c: ExpectedConditions, imperial: Boolean): HeatPaceView {
        val adjusted = heatAdjustPace(secPerKm, c.tempC, c.dewPointC).paceSecPerKm
        return HeatPaceView(
            heat = conditions(c),
            plannedPaceText = RaceText.pace(secPerKm, imperial),
            adjustedPaceSecPerKm = adjusted,
            adjustedPaceText = adjusted?.let { RaceText.pace(it, imperial) }
        )
    }

    fun session(planned: WorkoutSuggestion, c: ExpectedConditions, imperial: Boolean): HeatSessionView {
        val heat = heatAdjustmentPct(c.tempC, c.dewPointC)
        val session = applyHeatToWorkout(planned, heat)
        val swapped = session.type != planned.type
        val view = view(heat)
        return HeatSessionView(
            heat = view,
            session = session,
            swapped = swapped,
            plannedTitle = planned.title,
            title = session.title,
            plannedPaceText = planned.targetPaceSecPerKm?.let { RaceText.pace(it, imperial) },
            paceText = session.targetPaceSecPerKm?.let { RaceText.pace(it, imperial) },
            note = if (swapped) "Too hot for ${planned.title}. Run a short easy session by feel instead." else view.note
        )
    }

    internal fun view(h: HeatAdjustment): HeatView {
        val pct = h.pct
        val status = when {
            h.notRecommended || pct == null -> HeatStatus.TOO_HOT
            pct > 0 -> HeatStatus.SLOWER
            else -> HeatStatus.OK
        }
        val text = pct?.let(RaceText::percent)
        return HeatView(
            status = status,
            statusText = when (status) {
                HeatStatus.OK -> "Good conditions"
                HeatStatus.SLOWER -> "Slower in the heat"
                HeatStatus.TOO_HOT -> "Too hot to push"
            },
            conditionsText = "${degrees(h.tempC)}, dew point ${degrees(h.dewPointC)}",
            slowdownPct = pct,
            slowdownText = text,
            note = when (status) {
                HeatStatus.OK -> "No change to your paces."
                HeatStatus.SLOWER -> "Run about $text slower than planned for the same effort, and drink to thirst."
                HeatStatus.TOO_HOT -> "Forget pace: keep it easy by feel, stay cool, or move it to a cooler time or indoors."
            }
        )
    }

    /** A temperature in the runner's units, "24 °C" or "75 °F"; the engine works in °C. */
    fun temperature(celsius: Double, imperial: Boolean): String =
        if (imperial) "${(celsius * 9 / 5 + 32).roundToInt()} °F" else "${celsius.roundToInt()} °C"

    private fun degrees(c: Double): String = "${TodayFormat.number(c, 1).removeSuffix(".0")}°C"
}
