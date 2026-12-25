package org.stride.core.shared.today

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import org.stride.core.model.Activity
import org.stride.core.model.ActivityStreams
import org.stride.core.model.DailyLoadPoint
import org.stride.core.model.FormBand
import org.stride.core.science.coach.proposeNextWorkout
import org.stride.core.science.model.AcwrPoint
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.CoachContext
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.model.LoadMethod
import org.stride.core.science.model.PmcPoint
import org.stride.core.science.model.Readiness
import org.stride.core.science.model.RecentActivity
import org.stride.core.science.model.WellnessDay
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.pmc.AcwrOptions
import org.stride.core.science.pmc.buildAcwrSeries
import org.stride.core.science.wellness.readiness
import org.stride.core.science.wellness.restingHrTrend
import org.stride.core.science.zones.activityZoneSeconds
import org.stride.core.science.zones.zoneDistribution
import org.stride.core.shared.metrics.formOnDay
import org.stride.core.shared.metrics.localDate
import org.stride.core.shared.metrics.toScience

/*
 * Today's numbers, worked out once for both apps (RVP-020): iOS through [TodaySession], Android from its Room rows
 * (`InsightsRepository.today`). What differs between the apps, readiness v1 or v2, stays with the caller.
 */

/** The newest runs the next-workout planner reads. */
const val RECENT_COUNT = 14

/** How far back the week's intensity split reads, in seconds. */
const val TODAY_WEEK_SEC = 7L * 24 * 3600
private const val DAYS_PER_WEEK = 7

/** The Monday before this week's: the first day [todayNumbers] counts volume from. */
fun lastWeekStart(today: LocalDate): LocalDate = weekStart(today).minus(DAYS_PER_WEEK, DateTimeUnit.DAY)

private fun weekStart(today: LocalDate): LocalDate = today.minus(today.dayOfWeek.isoDayNumber - 1, DateTimeUnit.DAY)

/** The stored rows today is worked out from. */
class TodayRows(
    /** Every activity, or at least those from [lastWeekStart], the newest [RECENT_COUNT] and the last [TODAY_WEEK_SEC]. */
    activities: List<Activity>,
    /** The stored load of each of [activities]. */
    val loads: Map<Long, Double>,
    /** The stored daily series. */
    dailyLoads: List<DailyLoadPoint>,
    /** Resting HR inside the readiness window, oldest first; empty without readings. */
    val restingHr: List<WellnessDay>,
    val profile: AthleteProfile,
    val today: LocalDate,
    /** The current instant, ISO-8601. */
    val now: String,
    /** Dates an activity that has no zone of its own. */
    val zone: TimeZone,
    /** The streams of the last week's activities, for the intensity split. */
    val streams: (Long) -> ActivityStreams?
) {
    val activities: List<Activity> = activities.sortedWith(compareBy<Activity> { it.startEpochSec }.thenBy { it.id })
    val dailyLoads: List<DailyLoadPoint> = dailyLoads.sortedBy { it.date }
    internal val weekFromSec: Long = kotlin.time.Instant.parse(now).epochSeconds - TODAY_WEEK_SEC
}

/** Form, workload, volume and readiness v1 as of today. */
data class TodayNumbers(
    /** Today's form, with the rest days since the last recompute carried forward (#916). */
    val form: DailyLoadPoint?,
    val band: FormBand?,
    val acwr: AcwrPoint?,
    val thisWeek: TodayVolume,
    val lastWeek: TodayVolume,
    /** From resting HR, form and workload (RACE-024); null without resting HR. */
    val readiness: Readiness?
)

fun todayNumbers(rows: TodayRows): TodayNumbers {
    val today = rows.today.toString()
    val form = rows.dailyLoads.lastOrNull { it.date <= today }?.let { row ->
        val p = formOnDay(row.date, row.ctl, row.atl, row.tsb, today)
        if (p.date == row.date) row else DailyLoadPoint(date = p.date, load = 0.0, ctl = p.ctl, atl = p.atl, tsb = p.tsb)
    }
    val loads = rows.dailyLoads.filter { it.load > 0 }
        .map { DailyLoad(date = it.date, tss = it.load, durationSec = 0.0, distanceM = 0.0, method = LoadMethod.RTSS) }
    val acwr = if (loads.isEmpty()) null else buildAcwrSeries(loads, AcwrOptions(throughDate = today)).lastOrNull()
    val monday = weekStart(rows.today)
    return TodayNumbers(
        form = form,
        band = form?.let { formBand(it.tsb) },
        acwr = acwr,
        thisWeek = rows.volume(monday, rows.today),
        lastWeek = rows.volume(lastWeekStart(rows.today), monday.minus(1, DateTimeUnit.DAY)),
        readiness = rows.restingHr.takeIf { it.isNotEmpty() }
            ?.let { readiness(restingHrTrend(it, today), tsb = form?.tsb, acwrFlag = acwr?.flag) }
    )
}

private fun TodayRows.volume(from: LocalDate, to: LocalDate): TodayVolume {
    val runs = activities.filter { a -> a.sport.isRun && LocalDate.parse(a.localDate(zone)).let { it >= from && it <= to } }
    return TodayVolume(
        distanceM = runs.sumOf { it.distanceM },
        durationSec = runs.sumOf { it.movingTimeSec ?: it.durationSec },
        load = runs.sumOf { loads[it.id] ?: 0.0 },
        runs = runs.size
    )
}

/**
 * The engine's suggestion for the next run, before a readiness rule keeps or eases it; null without any activity. [acwr]
 * is the workload ratio that limits it, and [readiness] what the planner itself reads (v1).
 */
fun suggestWorkout(rows: TodayRows, form: DailyLoadPoint?, acwr: AcwrPoint?, readiness: Readiness? = null): WorkoutSuggestion? {
    if (rows.activities.isEmpty()) return null
    val inWeek = rows.activities.filter { it.startEpochSec >= rows.weekFromSec }
        .associate { a -> a.id to a.toScience(if (a.hasStreams) rows.streams(a.id) else null, rows.zone) }
    val recent = rows.activities.takeLast(RECENT_COUNT).asReversed().map { a ->
        RecentActivity(
            date = a.localDate(rows.zone),
            name = a.name,
            sportType = a.sport.toScience(),
            distanceKm = a.distanceM / METRES_PER_KM,
            durationSec = a.movingTimeSec ?: a.durationSec,
            tss = rows.loads[a.id] ?: 0.0,
            loadMethod = LoadMethod.RTSS,
            avgHr = a.avgHr,
            hardSec = inWeek[a.id]?.let { activityZoneSeconds(it, rows.profile).hard }
        )
    }
    val week = inWeek.values.toList()
    val context = CoachContext(
        generatedAt = rows.now,
        today = rows.today.toString(),
        profile = rows.profile,
        fitness = form?.let { PmcPoint(it.date, it.ctl, it.atl, it.tsb) },
        acwr = acwr,
        weeklyDistribution = if (week.isEmpty()) null else zoneDistribution(week, rows.profile),
        recentActivities = recent,
        readiness = readiness
    )
    return proposeNextWorkout(context, rows.profile)
}

private const val METRES_PER_KM = 1000.0
