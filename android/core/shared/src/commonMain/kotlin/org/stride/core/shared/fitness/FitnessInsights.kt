package org.stride.core.shared.fitness

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import org.stride.core.model.Activity
import org.stride.core.model.ActivityStreams
import org.stride.core.model.DailyLoadPoint
import org.stride.core.science.anchors.resolveLthr
import org.stride.core.science.anchors.resolveMaxHr
import org.stride.core.science.anchors.resolveThresholdSpeed
import org.stride.core.science.calendar.CalendarHeatmap
import org.stride.core.science.calendar.CalendarHeatmapOptions
import org.stride.core.science.calendar.Streaks
import org.stride.core.science.calendar.calendarHeatmap
import org.stride.core.science.calendar.streaks
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.model.HrZone
import org.stride.core.science.model.LoadMethod
import org.stride.core.science.model.PaceZone
import org.stride.core.science.model.PmcPoint
import org.stride.core.science.model.RhrTrend
import org.stride.core.science.model.WellnessDay
import org.stride.core.science.model.ZoneDistribution
import org.stride.core.science.pmc.rampRatePerWeek
import org.stride.core.science.wellness.RHR_BASELINE_DAYS
import org.stride.core.science.wellness.RHR_RECENT_DAYS
import org.stride.core.science.wellness.restingHrTrend
import org.stride.core.science.wellness.wellnessWindow
import org.stride.core.science.zones.computeHrZones
import org.stride.core.science.zones.computePaceZones
import org.stride.core.science.zones.zoneDistribution
import org.stride.core.shared.metrics.localDate
import org.stride.core.shared.metrics.toScience
import org.stride.core.shared.metrics.whileStopped

/*
 * The Fitness screen's insights (MVP-016, RACE-020, RACE-024), shared by Android's InsightsRepository and the iOS
 * Fitness screen (IOS-044, ADR 0012) so both apps show the same numbers for the same stored rows. Pure functions over
 * what the recompute pipeline stored: the daily series, the activities and their streams, the wellness readings.
 */

/** ACWR sweet spot and spike threshold (GOAL.md §7; the flag logic is core:science `buildAcwrSeries`). */
const val ACWR_SWEET_SPOT_MIN = 0.8
const val ACWR_SWEET_SPOT_MAX = 1.3
const val ACWR_SPIKE = 1.5

/** Seiler's polarized target: about 80 % of running time easy. */
const val POLARIZED_EASY_TARGET_PCT = 80.0

/** Weeks of intensity split on Fitness, this week included. */
const val ZONE_WEEKS = 12

/** Heatmap width on a phone: half a year of Monday-start weeks keeps each day tappable-sized. */
const val CALENDAR_WEEKS = 26

/** A ramp rate needs more than a week of the series. */
private const val RAMP_MIN_POINTS = 7

/**
 * The resting-HR trend for the Fitness chart (RACE-024): [days] are the readings inside the 37-day window
 * (30-day baseline + 7 recent days) ending on [trend].asOf, oldest first.
 */
data class RestingHrInsights(val days: List<WellnessDay>, val trend: RhrTrend)

/** One Monday week's easy / moderate / hard running time. */
data class WeeklyZones(val weekStart: String, val distribution: ZoneDistribution)

/** The Monday on or before [date]. */
fun mondayOf(date: LocalDate): LocalDate = date.minus(DatePeriod(days = date.dayOfWeek.ordinal - DayOfWeek.MONDAY.ordinal))

/** The first day of the resting-HR window ending on [today]. */
fun restingHrWindowStart(today: LocalDate): LocalDate = today.minus(RHR_RECENT_DAYS + RHR_BASELINE_DAYS - 1, DateTimeUnit.DAY)

/**
 * Garmin resting HR over the 37-day readiness window ending on [today], with its trend; null without a reading in the
 * window. [readings] may hold any days: those outside the window are ignored.
 */
fun restingHrInsights(readings: List<WellnessDay>, today: LocalDate): RestingHrInsights? {
    val asOf = today.toString()
    val from = restingHrWindowStart(today).toString()
    val days = readings.filter { it.date in from..asOf }.sortedBy { it.date }
    if (days.isEmpty()) return null
    return RestingHrInsights(days = wellnessWindow(days, asOf), trend = restingHrTrend(days, asOf))
}

/**
 * The weekly easy / moderate / hard split of the runs in the last [ZONE_WEEKS] Monday weeks through [today], oldest
 * week first; weeks without a run are left out. [streams] gives a run's streams (null without them).
 */
fun weeklyZones(
    activities: List<Activity>,
    streams: (Long) -> ActivityStreams?,
    profile: AthleteProfile,
    today: LocalDate,
    zone: TimeZone
): List<WeeklyZones> {
    val firstWeek = zoneWeeksStart(today)
    return activities
        .filter { it.sport.isRun }
        .groupBy { mondayOf(LocalDate.parse(it.localDate(zone))) }
        .filterKeys { it >= firstWeek }
        .entries
        .sortedBy { it.key }
        .map { (week, runs) ->
            val science = runs.map { a -> a.toScience(if (a.hasStreams) streams(a.id) else null, zone) }
            WeeklyZones(week.toString(), zoneDistribution(science, profile))
        }
}

/** The Monday the weekly split starts from. */
fun zoneWeeksStart(today: LocalDate): LocalDate = mondayOf(today).minus(ZONE_WEEKS - 1, DateTimeUnit.WEEK)

/** The runs [weeklyZones] reads streams for: runs with streams in its weeks. */
fun zoneRunIds(activities: List<Activity>, today: LocalDate, zone: TimeZone): List<Long> {
    val firstWeek = zoneWeeksStart(today)
    return activities
        .filter { it.sport.isRun && it.hasStreams && mondayOf(LocalDate.parse(it.localDate(zone))) >= firstWeek }
        .map { it.id }
}

/** The stored daily series as core:science daily loads: the days with load (the calendar and streaks). */
fun loadDays(series: List<DailyLoadPoint>): List<DailyLoad> = series
    .filter { it.load > 0 }
    .map { DailyLoad(date = it.date, tss = it.load, durationSec = 0.0, distanceM = 0.0, method = LoadMethod.RTSS) }

/** The last [CALENDAR_WEEKS] weeks of daily load as a heatmap through [today] (RACE-020). */
fun fitnessCalendar(series: List<DailyLoadPoint>, today: LocalDate): CalendarHeatmap =
    calendarHeatmap(loadDays(series), CalendarHeatmapOptions(weeks = CALENDAR_WEEKS.toDouble(), throughDate = today.toString()))

/** Run-day and active-week streaks as of [today] (RACE-020). */
fun fitnessStreaks(series: List<DailyLoadPoint>, today: LocalDate): Streaks = streaks(loadDays(series), today.toString())

/** CTL change per week over the series; null until it is more than a week long. */
fun fitnessRampRate(series: List<DailyLoadPoint>): Double? =
    if (series.size > RAMP_MIN_POINTS) rampRatePerWeek(series.map { PmcPoint(it.date, it.ctl, it.atl, it.tsb) }) else null

/** Friel HR zones from the resolved LTHR; empty without one. */
fun fitnessHrZones(profile: AthleteProfile): List<HrZone> =
    resolveLthr(profile)?.let { computeHrZones(it, resolveMaxHr(profile)) }.orEmpty()

/** Daniels pace zones from the resolved threshold speed; empty without one. */
fun fitnessPaceZones(profile: AthleteProfile): List<PaceZone> = resolveThresholdSpeed(profile)?.let { computePaceZones(it) }.orEmpty()

/** The last [days] days of [pmc], ending at its newest point. */
fun pmcWindow(pmc: List<DailyLoadPoint>, days: Int): List<DailyLoadPoint> {
    val last = pmc.lastOrNull() ?: return emptyList()
    val from = LocalDate.parse(last.date).minus(days - 1, DateTimeUnit.DAY).toString()
    return pmc.filter { it.date >= from }
}

/** One point per calendar day of the resting-HR window (oldest first); null where Garmin has no resting HR. */
fun restingHrChartDays(rhr: RestingHrInsights): List<Pair<String, Double?>> {
    val end = LocalDate.parse(rhr.trend.asOf)
    val byDate = rhr.days.associate { it.date to it.restingHr }
    val span = RHR_RECENT_DAYS + RHR_BASELINE_DAYS
    return (span - 1 downTo 0).map { back ->
        val date = end.minus(back, DateTimeUnit.DAY).toString()
        date to byDate[date]
    }
}

/** Every number on the Fitness screen except the VDOT card, from the stored rows. */
data class FitnessData(
    /** The whole stored daily series (oldest first). */
    val pmc: List<DailyLoadPoint>,
    val weeklyZones: List<WeeklyZones>,
    val hrZones: List<HrZone>,
    val paceZones: List<PaceZone>,
    val rampRatePerWeek: Double?,
    val restingHr: RestingHrInsights?,
    val calendar: CalendarHeatmap,
    val streaks: Streaks,
    /** The VDOT card's numbers (IOS-045); null when the session was given none. */
    val vdot: FitnessVdot? = null
)

/** What was measured, without a pace or a race time: what the screen shows while a check-in stops training. */
fun FitnessData.whileStopped(): FitnessData =
    copy(paceZones = emptyList(), vdot = vdot?.copy(predictions = emptyList(), history = vdot.history.whileStopped()))

/** [FitnessData] for [today]; [streams] gives a run's streams for the weekly split. */
@Suppress("LongParameterList") // the stored rows the screen reads, one argument each
fun fitnessData(
    series: List<DailyLoadPoint>,
    activities: List<Activity>,
    streams: (Long) -> ActivityStreams?,
    readings: List<WellnessDay>,
    profile: AthleteProfile,
    today: LocalDate,
    zone: TimeZone
): FitnessData = FitnessData(
    pmc = series,
    weeklyZones = weeklyZones(activities, streams, profile, today, zone),
    hrZones = fitnessHrZones(profile),
    paceZones = fitnessPaceZones(profile),
    rampRatePerWeek = fitnessRampRate(series),
    restingHr = restingHrInsights(readings, today),
    calendar = fitnessCalendar(series, today),
    streaks = fitnessStreaks(series, today)
)
