package org.stride.core.shared.plan

import kotlinx.serialization.Serializable
import org.stride.core.science.heat.heatAdjustPace
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.Units
import org.stride.core.science.plan.PaceLane
import org.stride.core.science.plan.VisualZone
import org.stride.core.science.plan.formatPaceRange
import org.stride.core.science.plan.paceLadder
import org.stride.core.science.vdot.VdotResolution
import org.stride.core.science.vdot.VdotSource
import org.stride.core.shared.race.ExpectedConditions
import org.stride.core.shared.race.HeatView
import org.stride.core.shared.race.HeatViews
import org.stride.core.shared.race.RaceText
import org.stride.core.shared.today.TodayFormat

/* The Plan tab's Paces view, which both apps draw: the five training paces, the same paces in the heat, and where the
   fitness score comes from. */

/** One training pace: its range per km or mile and per 400 m, and the same range in the entered weather. */
@Serializable
data class PlanPace(
    val zone: VisualZone,
    val zoneIndex: Int,
    /** "5:43–5:04", slowest first. */
    val range: String,
    /** "2:17–2:02 /400 m". */
    val per400: String,
    /** The lane on the shared axis, 0 slow .. 1 fast. */
    val from: Double,
    val to: Double,
    /** The range allowed for the heat, never a faster one; null without weather, when too hot, or when it changes nothing. */
    val inHeat: String? = null
)

/** The weather the paces are allowed for, and which way it can still be moved. */
@Serializable
data class PaceWeather(
    val conditions: ExpectedConditions,
    val tempText: String,
    val dewPointText: String,
    val canCool: Boolean,
    val canWarm: Boolean,
    val canDry: Boolean,
    val canDampen: Boolean,
    /** What it does to the paces. */
    val heat: HeatView
)

/** The paces at one fitness score. */
@Serializable
data class PlanPaces(
    /** The score the paces come from: [PlanPacing.build] takes it again with other weather. */
    val vdot: Double,
    /** "45.3". */
    val vdotText: String,
    /** "/km" or "/mi". */
    val unit: String,
    val rows: List<PlanPace>,
    /** Null while no weather is entered. */
    val weather: PaceWeather? = null
)

object PlanPacing {
    /** The VDOT the plan trains at on [today]: the next paced session's, else the last one's; null for a legacy plan. */
    fun trainingVdot(plan: TrainingPlan, today: String): Double? {
        val paced = plan.weeks.flatMap { it.days }.flatMap { d -> d.sessions.mapNotNull { s -> s.vdot?.let { (d.date ?: "") to it } } }
        return (paced.firstOrNull { it.first >= today } ?: paced.lastOrNull())?.second
    }

    /** The paces at [vdot], each allowed for [conditions] when they are given. */
    fun build(vdot: Double, imperial: Boolean, conditions: ExpectedConditions? = null): PlanPaces {
        val ladder = paceLadder(vdot, if (imperial) Units.IMPERIAL else Units.METRIC)
        val usable = conditions?.takeIf { HeatViews.problem(it) == null }
        return PlanPaces(
            vdot = vdot,
            vdotText = TodayFormat.number(ladder.vdot, 1),
            unit = ladder.unit,
            rows = ladder.lanes.map { l ->
                PlanPace(
                    zone = l.zone,
                    zoneIndex = l.zoneIndex,
                    range = l.label,
                    per400 = "${l.per400Label} ${ladder.per400Unit}",
                    from = l.from,
                    to = l.to,
                    inHeat = usable?.let { heatRange(l, it) }?.takeIf { it != l.label }
                )
            },
            weather = usable?.let { HeatSteps.weather(it, imperial) }
        )
    }

    /**
     * The seconds [lane] shows, slowed by the heat and rounded as [lane] is. The heat takes a share of a pace, so it is the
     * same per km and per mile, and working from the shown seconds never makes the pace in the heat look the faster one.
     */
    private fun heatRange(lane: PaceLane, c: ExpectedConditions): String? {
        val (slow, fast) = listOf(lane.slowSec, lane.fastSec).map { heatAdjustPace(it, c.tempC, c.dewPointC).paceSecPerKm }
        return if (slow == null || fast == null) null else formatPaceRange(slow, fast)
    }
}

/** The weather a runner types in: where it starts and how far it goes, °C. */
object HeatSteps {
    /** A warm summer day. */
    val START = ExpectedConditions(tempC = 25.0, dewPointC = 16.0)
    const val MIN_TEMP_C = 10.0
    const val MAX_TEMP_C = 45.0
    const val MIN_DEW_C = -10.0

    fun withTemp(c: ExpectedConditions, tempC: Double): ExpectedConditions {
        val temp = tempC.coerceIn(MIN_TEMP_C, MAX_TEMP_C)
        return ExpectedConditions(temp, minOf(c.dewPointC, temp))
    }

    /** The dew point is never above the temperature. */
    fun withDewPoint(c: ExpectedConditions, dewPointC: Double): ExpectedConditions =
        c.copy(dewPointC = dewPointC.coerceIn(MIN_DEW_C, c.tempC))

    internal fun weather(c: ExpectedConditions, imperial: Boolean) = PaceWeather(
        conditions = c,
        tempText = HeatViews.temperature(c.tempC, imperial),
        dewPointText = HeatViews.temperature(c.dewPointC, imperial),
        canCool = c.tempC > MIN_TEMP_C,
        canWarm = c.tempC < MAX_TEMP_C,
        canDry = c.dewPointC > MIN_DEW_C,
        canDampen = c.dewPointC < c.tempC,
        heat = HeatViews.conditions(c)
    )
}

/** The runner's fitness score as of today and what it was measured by. The plan's own paces can still be from an older one. */
@Serializable
data class FitnessSource(
    /** "45.3". */
    val vdotText: String,
    val source: VdotSource,
    /** The day of the race or time trial, YYYY-MM-DD; null for the profile's score and one estimated from training. */
    val date: String? = null,
    /** "5 km" and "21:50", of a race or a time trial. */
    val distanceText: String? = null,
    val timeText: String? = null
)

fun VdotResolution.fitnessSource(imperial: Boolean): FitnessSource? {
    val score = vdot ?: return null
    val from = source ?: return null
    val used = candidates.firstOrNull { it.used }?.takeIf { from == VdotSource.RACE || from == VdotSource.TIME_TRIAL }
    return FitnessSource(
        vdotText = TodayFormat.number(score, 1),
        source = from,
        date = used?.date?.take(DATE_LENGTH),
        distanceText = used?.distanceM?.let { RaceText.distance(it, imperial) },
        timeText = used?.timeSec?.let(RaceText::time)
    )
}

private const val DATE_LENGTH = 10
