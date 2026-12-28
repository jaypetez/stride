package org.stride.core.shared.load

import kotlinx.serialization.Serializable
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.Units
import org.stride.core.science.plan.RUN_SPIKE_EVIDENCE
import org.stride.core.science.plan.RunDistance
import org.stride.core.science.plan.RunSpike
import org.stride.core.science.plan.longestRunCheck
import org.stride.core.science.pmc.LoadOverview
import org.stride.core.science.pmc.RUNNING_LOAD_SPORTS
import org.stride.core.science.pmc.RUNNING_LOAD_TEXT
import org.stride.core.science.pmc.SportLoad
import org.stride.core.science.pmc.TOTAL_LOAD_TEXT
import org.stride.core.science.pmc.loadOverview
import org.stride.core.science.pmc.splitLoads
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.fitness.AxisTick
import org.stride.core.shared.fitness.FitnessFormat
import org.stride.core.shared.metrics.METRIC_EMPTY_TEXT
import org.stride.core.shared.metrics.METRIC_WEEK_DAYS
import org.stride.core.shared.metrics.MetricEmptyReason
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.metrics.MetricRange
import org.stride.core.shared.metrics.MetricTone
import org.stride.core.shared.metrics.metricStatusWord
import org.stride.core.shared.metrics.metricTone
import org.stride.core.shared.metrics.weeklyLoadSplit

/** Weeks of running load the Progress hub's tile draws. */
const val LOAD_TILE_WEEKS = 12

private const val AXIS_STEPS = 3

/** What Stride says about the method of the running-load page. */
const val RUNNING_LOAD_METHOD = "$TOTAL_LOAD_TEXT $RUNNING_LOAD_TEXT"

/** The last 7 days: running load, the total it is part of, and how running compares with usual (null when that is not known yet). */
@Serializable
data class RunningLoadHeadline(
    val valueText: String,
    val totalText: String,
    /** The load ratio's status word and its tone. */
    val statusWord: String? = null,
    val tone: MetricTone = MetricTone.NEUTRAL
)

/** The load of the 7 days [from]..[to]: a bar of [running] and [other], and its numbers as text. */
@Serializable
data class RunningLoadWeek(
    val from: String,
    val to: String,
    val running: Double,
    val other: Double,
    val runningText: String,
    val totalText: String
)

/** What the longest-run check of the last week found: the biggest jump, or with [jumped] false a run nothing can be compared with yet. */
@Serializable
data class RunningLoadSpike(val word: String, val sentence: String, val jumped: Boolean)

/** The running-load tile of the Progress hub. */
@Serializable
data class RunningLoadTile(
    /** Null without any load: [emptyText] says why. */
    val headline: RunningLoadHeadline? = null,
    /** Running load of up to [LOAD_TILE_WEEKS] weeks, oldest first. */
    val weeks: List<Double> = emptyList(),
    val emptyText: String? = null
)

/** The running-load page as text and bars: a screen draws it and computes nothing. Dates stay YYYY-MM-DD. */
@Serializable
data class RunningLoadPage(
    /** Null without any load: [emptyText] says why and nothing else is set. */
    val headline: RunningLoadHeadline? = null,
    val emptyText: String? = null,
    /** 7-day weeks ending today, oldest first. */
    val weeks: List<RunningLoadWeek> = emptyList(),
    val ticks: List<AxisTick> = emptyList(),
    /** What the last 7 days add up to. */
    val sentence: String? = null,
    /** This week's running against the usual, "1.12"; null with too few weeks. */
    val ratioText: String? = null,
    /** Null only when no run was longer than usual. */
    val spike: RunningLoadSpike? = null,
    val spikeEvidence: String = RUN_SPIKE_EVIDENCE,
    val method: String = RUNNING_LOAD_METHOD
)

/** Running load beside total load, from every activity's stored load. The one copy both apps' pages use. */
object RunningLoads {
    /** How the last 7 days split; null without any load. */
    fun overview(loads: List<SportLoad>, today: String): LoadOverview? =
        if (loads.isEmpty()) null else loadOverview(splitLoads(loads), today)

    /** The 7-day weeks [range] asks for, part of one counting as a whole one. */
    fun weeksIn(range: MetricRange, loads: List<SportLoad>, today: String): Int {
        val days = range.days ?: loads.minOfOrNull { it.date }?.let { DateKeys.daysBetween(it, today) + 1 } ?: 0
        return (days + METRIC_WEEK_DAYS - 1) / METRIC_WEEK_DAYS
    }

    /**
     * The [longestRunCheck] of the last week, without advice when a check-in leaves today [resting]. Without a jump it can still be
     * a run with nothing to compare it with yet; null only when no run was longer than usual.
     */
    fun spike(loads: List<SportLoad>, today: String, units: UnitSystem, resting: Boolean): RunSpike? = longestRunCheck(
        loads.filter { it.sportType in RUNNING_LOAD_SPORTS }.map { RunDistance(it.date, it.distanceM) },
        today,
        if (units == UnitSystem.IMPERIAL) Units.IMPERIAL else Units.METRIC,
        resting = resting
    )

    fun tile(loads: List<SportLoad>, today: String): RunningLoadTile {
        val overview = overview(loads, today) ?: return RunningLoadTile(emptyText = NO_LOAD)
        return RunningLoadTile(headline(overview), weeklyLoadSplit(splitLoads(loads), today, LOAD_TILE_WEEKS).map { it.running })
    }

    fun page(loads: List<SportLoad>, range: MetricRange, today: String, units: UnitSystem, resting: Boolean): RunningLoadPage {
        val overview = overview(loads, today) ?: return RunningLoadPage(emptyText = NO_LOAD)
        val weeks = weeklyLoadSplit(splitLoads(loads), today, weeksIn(range, loads, today))
        val headline = headline(overview)
        return RunningLoadPage(
            headline = headline,
            weeks = weeks.map { RunningLoadWeek(it.from, it.to, it.running, it.other, whole(it.running), whole(it.total)) },
            ticks = if (weeks.isEmpty()) emptyList() else FitnessFormat.ticks(0.0, weeks.maxOf { it.total }, AXIS_STEPS),
            sentence = overview.sentence,
            ratioText = overview.runningRatio?.acwr?.takeIf { headline.statusWord != null }?.let { FitnessFormat.number(it, 2) },
            spike = spike(loads, today, units, resting)?.let { RunningLoadSpike(it.word, it.sentence, it.status.isSpike) }
        )
    }

    private val NO_LOAD: String get() = METRIC_EMPTY_TEXT.getValue(MetricEmptyReason.NO_ACTIVITIES)

    private fun whole(load: Double): String = FitnessFormat.number(load, 0)

    private fun headline(overview: LoadOverview): RunningLoadHeadline {
        val key = overview.runningRatio?.flag?.name?.lowercase()
        val word = metricStatusWord(MetricId.LOAD_RATIO, key)
        return RunningLoadHeadline(whole(overview.running7), whole(overview.total7), word, metricTone(MetricId.LOAD_RATIO, key))
    }
}
