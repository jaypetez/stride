package org.stride.core.science.pacing

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.model.LoadMethod
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PmcPoint
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.planDayDate
import org.stride.core.science.pmc.PmcOptions
import org.stride.core.science.pmc.buildPmcSeries
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsString
import org.stride.core.science.util.toFixed

/** Race-day form window for a well-timed taper: +5 .. +25. */
const val TAPER_TSB_MIN = 5
const val TAPER_TSB_MAX = 25

/** Mirrors pacing.ts#RaceDayVerdict. */
@Serializable
enum class RaceDayVerdict {
    @SerialName("in-window")
    IN_WINDOW,

    @SerialName("too-fatigued")
    TOO_FATIGUED,

    @SerialName("too-fresh")
    TOO_FRESH,

    @SerialName("unknown")
    UNKNOWN
}

@Serializable
data class TsbWindow(val min: Int = TAPER_TSB_MIN, val max: Int = TAPER_TSB_MAX)

/** Projected race-morning form. Mirrors pacing.ts#RaceDayReadiness. */
@Serializable
data class RaceDayReadiness(
    val raceDate: String? = null,
    val asOfDate: String? = null,
    val daysToRace: Int? = null,
    val projectedTsb: Double? = null,
    val projectedCtl: Double? = null,
    val projectedAtl: Double? = null,
    val window: TsbWindow = TsbWindow(),
    val verdict: RaceDayVerdict,
    val inWindow: Boolean,
    val message: String
)

/** The verdict on race morning, when no advice about the taper helps any more. */
private fun raceMorning(tsb: Double): Pair<RaceDayVerdict, String> {
    val form = "Your form today, ${jsString(tsb)}, is"
    return when {
        tsb < TAPER_TSB_MIN -> RaceDayVerdict.TOO_FATIGUED to "$form below +$TAPER_TSB_MIN: you may still be a little tired."
        tsb > TAPER_TSB_MAX -> RaceDayVerdict.TOO_FRESH to "$form above +$TAPER_TSB_MAX: you are very well rested."
        else -> RaceDayVerdict.IN_WINDOW to "$form inside the +$TAPER_TSB_MIN to +$TAPER_TSB_MAX taper window."
    }
}

/** The verdict on the form projected for a race still ahead. */
private fun projectedForm(tsb: Double): Pair<RaceDayVerdict, String> {
    val form = "Projected race-day form ${jsString(tsb)} is"
    return when {
        tsb < TAPER_TSB_MIN ->
            RaceDayVerdict.TOO_FATIGUED to
                "$form below +$TAPER_TSB_MIN: you may still be tired on race day. Consider a longer or deeper taper."

        tsb > TAPER_TSB_MAX ->
            RaceDayVerdict.TOO_FRESH to
                "$form above +$TAPER_TSB_MAX: the taper may be too long and cost fitness. Consider keeping a little more volume."

        else -> RaceDayVerdict.IN_WINDOW to "$form inside the +$TAPER_TSB_MIN to +$TAPER_TSB_MAX taper window."
    }
}

/**
 * Projected race-morning form: the PMC (last point = today) carried through the plan's remaining days, checked against
 * [TAPER_TSB_MIN]..[TAPER_TSB_MAX]. It is an estimate and only reports. Mirrors pacing.ts#raceDayReadiness.
 */
fun raceDayReadiness(plan: TrainingPlan, pmc: List<PmcPoint>): RaceDayReadiness {
    val last = pmc.lastOrNull()
    val raceDate = (if (plan.kind == PlanKind.BUILD) null else plan.goal.date ?: plan.endDate)
        ?.takeIf { it.isNotEmpty() }?.let(DateKeys::toDateKey)
    fun unknown(message: String) = RaceDayReadiness(
        raceDate = raceDate,
        asOfDate = last?.date,
        verdict = RaceDayVerdict.UNKNOWN,
        inWindow = false,
        message = message
    )
    if (raceDate == null) return unknown("This plan has no race day to taper for.")
    if (last == null) return unknown("No training history yet, so race-day form cannot be projected.")
    val daysToRace = DateKeys.daysBetween(last.date, raceDate)
    if (daysToRace < 0) return unknown("The race day has already passed.")

    val tssByDate = HashMap<String, Double>()
    for (week in plan.weeks) {
        for (day in week.days) {
            val date = DateKeys.toDateKey(planDayDate(plan, week, day))
            tssByDate[date] = (tssByDate[date] ?: 0.0) + day.sessions.sumOf { it.targetTss ?: 0.0 }
        }
    }
    val dailies = (1..daysToRace).map { d ->
        val date = DateKeys.addDays(last.date, d)
        DailyLoad(date, if (date == raceDate) 0.0 else tssByDate[date] ?: 0.0, 0.0, 0.0, LoadMethod.NONE)
    }
    val series = buildPmcSeries(dailies, PmcOptions(seedCtl = last.ctl, seedAtl = last.atl))
    val today = daysToRace == 0
    // On race day itself today's point already is the form the runner starts with (its TSB comes from yesterday's CTL
    // and ATL), whatever was run today (#1155).
    val prev = if (today) pmc.getOrNull(pmc.size - 2) ?: last else series.getOrNull(series.size - 2) ?: last
    val tsb = toFixed((series.lastOrNull() ?: last).tsb, 1)
    val (verdict, message) = if (today) raceMorning(tsb) else projectedForm(tsb)
    return RaceDayReadiness(
        raceDate = raceDate,
        asOfDate = last.date,
        daysToRace = daysToRace,
        projectedTsb = tsb,
        projectedCtl = toFixed(prev.ctl, 1),
        projectedAtl = toFixed(prev.atl, 1),
        verdict = verdict,
        inWindow = verdict == RaceDayVerdict.IN_WINDOW,
        message = message
    )
}
