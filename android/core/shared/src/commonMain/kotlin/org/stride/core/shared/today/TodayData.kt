package org.stride.core.shared.today

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.serialization.Serializable
import org.stride.core.model.Activity
import org.stride.core.model.ActivityStreams
import org.stride.core.model.AthleteProfile as AppProfile
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.DailyLoadPoint
import org.stride.core.model.DailyWellness
import org.stride.core.model.FormBand
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.classifyIllness
import org.stride.core.science.coach.proposeNextWorkout
import org.stride.core.science.model.AcwrFlag
import org.stride.core.science.model.AcwrPoint
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.CoachContext
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.model.LoadMethod
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PmcPoint
import org.stride.core.science.model.Readiness
import org.stride.core.science.model.RecentActivity
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WellnessDay
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.plan.enforceNextWorkoutReadiness
import org.stride.core.science.pmc.AcwrOptions
import org.stride.core.science.pmc.buildAcwrSeries
import org.stride.core.science.wellness.RHR_BASELINE_DAYS
import org.stride.core.science.wellness.RHR_RECENT_DAYS
import org.stride.core.science.wellness.ReadinessV2
import org.stride.core.science.wellness.readiness
import org.stride.core.science.wellness.restingHrTrend
import org.stride.core.science.zones.activityZoneSeconds
import org.stride.core.science.zones.zoneDistribution
import org.stride.core.shared.metrics.PlanOverrideRow
import org.stride.core.shared.metrics.PlanProgressRow
import org.stride.core.shared.metrics.StoredRaceOverride
import org.stride.core.shared.metrics.formOnDay
import org.stride.core.shared.metrics.localDate
import org.stride.core.shared.metrics.resolveAthleteProfile
import org.stride.core.shared.metrics.toModel
import org.stride.core.shared.metrics.toScience
import org.stride.core.shared.metrics.zoneOrNull
import org.stride.core.shared.plan.checkInNote

/** One stored activity's load (`activity_metrics.load`). */
@Serializable
data class ActivityLoad(val activityId: Long, val load: Double)

/** One stored `race_result` row ([reasons] joined with `\n`, as both databases store them). */
@Serializable
data class StoredRaceResult(
    val activityId: Long,
    val date: String,
    val startDate: String,
    val name: String,
    val sport: String,
    val distanceM: Double,
    val movingTimeSec: Double,
    val elapsedTimeSec: Double,
    val vdot: Double,
    val score: Double,
    val isRace: Boolean,
    val reasons: String = "",
    val detectedAt: String
)

/**
 * What the Today screen reads from the database (IOS-041): the stored rows, as Android's `InsightsRepository.today`
 * and `PlanAdaptation.todayView` read them.
 */
@Serializable
data class TodayRequest(
    /** Every stored activity. */
    val activities: List<Activity> = emptyList(),
    /** The stored activity loads. */
    val loads: List<ActivityLoad> = emptyList(),
    val profile: AppProfile = AppProfile(),
    /** The stored `daily_load` series, oldest first. */
    val dailyLoads: List<DailyLoadPoint> = emptyList(),
    /**
     * The stored wellness days: the newest fills the wellness tiles, resting HR from the last [WELLNESS_LOOKBACK_DAYS]
     * days feeds readiness and the plan. Older days may be left out.
     */
    val wellness: List<DailyWellness> = emptyList(),
    /** The stored race results and the user's verdicts (the plan's VDOT checkpoint). */
    val races: List<StoredRaceResult> = emptyList(),
    val raceOverrides: List<StoredRaceOverride> = emptyList(),
    /** The saved plan's stored progress rows. */
    val progress: List<PlanProgressRow> = emptyList(),
    val progressOverrides: List<PlanOverrideRow> = emptyList(),
    /** YYYY-MM-DD in the phone's zone. */
    val today: String,
    /** The current instant (ISO-8601, as java.time prints it). */
    val now: String,
    /** The phone's zone (IANA or offset): dates an activity without one. */
    val zone: String,
    /** Today's answer to "How do you feel?" (#1129, #1130); null without one. */
    val checkIn: CheckInSymptom? = null
) {
    /** The answer as the note the safety layer and the illness rules read; null when there is nothing to report. */
    internal val illnessNote: String? get() = checkIn?.let(::checkInNote)
}

/** Week-over-week volume (Android core:data `WeeklyVolume`). */
data class TodayVolume(val distanceM: Double, val durationSec: Double, val load: Double, val runs: Int)

/** The last run and its stored load (null before the recompute has run). */
data class TodayLastRun(val activity: Activity, val load: Double?)

/**
 * Today's planned session after the disruption rules (PLAN-064; Android feature:today `PlanTodayUi`): what to run,
 * what was planned when that differs, a readiness deferral and why. When [halted] the safety layer stopped coaching:
 * only [reasons].
 */
data class TodayPlan(
    val date: String,
    /** Today's session titles after the rules; empty on a rest day or when halted. */
    val sessions: List<String>,
    /** The planned titles, only when the rules changed them. */
    val planned: List<String>,
    /** The quality session readiness moved or eased today, and the day it moved to (null: eased, not moved). */
    val deferredTitle: String?,
    val deferredTo: String?,
    /** Why, most important first (plain sentences from core:science). */
    val reasons: List<String>,
    val halted: Boolean,
    /**
     * Today's sessions after the rules, rest days left out (empty when halted): what the Today widget and the Siri answer
     * word with the plan screen's step text (IOS-092). The screen and the morning report read only [sessions].
     */
    val todaySessions: List<WorkoutSuggestion> = emptyList(),
    /** False when the plan has nothing to say about today: it has not started, or it is over. */
    val scheduled: Boolean = true
)

/** Everything Today shows, computed by the shared engine (Android feature:today `TodayContent` + `PlanTodayUi`). */
data class TodayData(
    val today: String,
    /** Nothing to show yet: no runs and no form (Today's empty state). */
    val isEmpty: Boolean,
    val form: DailyLoadPoint?,
    val band: FormBand?,
    val acwr: Double?,
    val acwrFlag: AcwrFlag?,
    val lastRun: TodayLastRun?,
    val thisWeek: TodayVolume,
    val lastWeek: TodayVolume,
    val wellness: DailyWellness?,
    val nextWorkout: WorkoutSuggestion?,
    /** Readiness from resting HR, form and workload (RACE-024); null without resting-HR readings. */
    val readiness: Readiness?,
    /** A training plan is saved (Today shows the plan card and the check-in entry). */
    val hasPlan: Boolean,
    /** Today's planned session after the adaptation rules; null without a plan. */
    val plan: TodayPlan?,
    /** What today's check-in described. [nextWorkout] keeps to its rules ([allows]), and so must anything built on this. */
    val illness: IllnessKind = IllnessKind.NONE,
    /** Readiness v2, which Android shows in place of [readiness] and its score; null on iOS, which keeps v1. */
    val recovery: ReadinessV2? = null,
    /** Where the check-in's hold stands today; null without one. */
    val checkInPhase: CheckInPhase? = null
)

/** Form band from TSB (GOAL.md §7; Android core:data `formBand`): race-day form +5..+25, productive 0..−30. */
fun formBand(tsb: Double): FormBand = when {
    tsb >= FRESH_MIN_TSB -> FormBand.FRESH
    tsb >= NEUTRAL_MIN_TSB -> FormBand.NEUTRAL
    tsb >= PRODUCTIVE_MIN_TSB -> FormBand.PRODUCTIVE
    else -> FormBand.OVERREACHING
}

internal const val FRESH_MIN_TSB = 5.0
private const val NEUTRAL_MIN_TSB = -10.0
internal const val PRODUCTIVE_MIN_TSB = -30.0

/** The newest runs the next-workout planner reads (Android `InsightsRepository.RECENT_COUNT`). */
private const val RECENT_COUNT = 14
private const val WEEK_SEC = 7L * 24 * 3600
private const val DAYS_PER_WEEK = 7

/** Days of resting HR the plan reads: the checkpoint flags plus the trend baseline (Android `WELLNESS_LOOKBACK_DAYS`). */
const val WELLNESS_LOOKBACK_DAYS = 90

/**
 * The Today screen's numbers for one set of stored rows (IOS-041). The caller adds the streams of [streamIds] one at a
 * time ([addStreams]), then reads [data] or a [screen]: everything is computed once. [plan] is the saved plan, if any.
 */
class TodaySession(private val request: TodayRequest, private val plan: TrainingPlan?) {
    private val today: LocalDate = LocalDate.parse(request.today)
    private val zone: TimeZone = zoneOrNull(request.zone) ?: TimeZone.UTC
    private val activities = request.activities.sortedWith(compareBy<Activity> { it.startEpochSec }.thenBy { it.id })
    private val streams = mutableMapOf<Long, ActivityStreams>()
    private val nowEpochSec: Long = kotlin.time.Instant.parse(request.now).epochSeconds

    /** The resolved profile (overrides, then estimates), as Android's recompute resolves it. */
    val profile: AthleteProfile = resolveAthleteProfile(request.profile, activities, today, zone)

    /** Activities whose streams the week's intensity split reads: started in the last 7 days, with streams. */
    val streamIds: List<Long> = activities.filter { it.startEpochSec >= nowEpochSec - WEEK_SEC && it.hasStreams }.map { it.id }

    /** Adds one activity's streams for the week's intensity split. */
    fun addStreams(activityStreams: ActivityStreams) {
        streams[activityStreams.activityId] = activityStreams
    }

    /** The saved plan, if any (the Today widget reads its week, IOS-092). */
    internal val savedPlan: TrainingPlan? get() = plan

    /** The saved plan's stored progress, as the plan screen reads it (the Today widget's week, IOS-092). */
    internal fun planProgress(): PlanProgress? = plan?.let { p ->
        PlanProgress(
            planId = p.id,
            updatedAt = "",
            entries = request.progress.filter { it.planId == p.id }.map { it.toModel() },
            overrides = request.progressOverrides.filter { it.planId == p.id }.map { it.toModel() }
        )
    }

    /** The stored wellness rows Today reads (the morning report finds last night's sleep in them, MVP-027). */
    val wellness: List<DailyWellness> get() = request.wellness

    /** Everything Today shows (computed on first use, after the streams are in). */
    val data: TodayData by lazy { compute() }

    /** The screen in the user's units. */
    fun screen(imperial: Boolean): TodayScreenModel = todayScreen(data, imperial)

    @Suppress("LongMethod") // mirrors InsightsRepository.today
    private fun compute(): TodayData {
        val todayKey = today.toString()
        val series = request.dailyLoads.sortedBy { it.date }
        // Today's form, with the rest days since the last recompute carried forward (#916).
        val latest = series.lastOrNull { it.date <= todayKey }?.let { row ->
            val p = formOnDay(row.date, row.ctl, row.atl, row.tsb, todayKey)
            if (p.date == row.date) row else DailyLoadPoint(date = p.date, load = 0.0, ctl = p.ctl, atl = p.atl, tsb = p.tsb)
        }
        val loads = series.filter { it.load > 0 }
            .map { DailyLoad(date = it.date, tss = it.load, durationSec = 0.0, distanceM = 0.0, method = LoadMethod.RTSS) }
        val acwr: AcwrPoint? = if (loads.isEmpty()) null else buildAcwrSeries(loads, AcwrOptions(throughDate = todayKey)).lastOrNull()
        val weekStart = today.minus(today.dayOfWeek.isoDayNumber - 1, DateTimeUnit.DAY)
        val metrics = request.loads.associate { it.activityId to it.load }
        val runs = activities.filter { it.sport.isRun }

        fun volume(from: LocalDate, to: LocalDate): TodayVolume {
            val inWeek = runs.filter { a -> LocalDate.parse(a.localDate(zone)).let { it >= from && it <= to } }
            return TodayVolume(
                distanceM = inWeek.sumOf { it.distanceM },
                durationSec = inWeek.sumOf { it.movingTimeSec ?: it.durationSec },
                load = inWeek.sumOf { metrics[it.id] ?: 0.0 },
                runs = inWeek.size
            )
        }

        val ready = restingHr(request.wellness, today)?.let {
            readiness(restingHrTrend(it, todayKey), tsb = latest?.tsb, acwrFlag = acwr?.flag)
        }
        val recentNewestFirst = activities.sortedWith(compareByDescending<Activity> { it.startEpochSec }.thenByDescending { it.id })
            .take(RECENT_COUNT)
        val next = if (recentNewestFirst.isEmpty()) null else nextWorkout(recentNewestFirst, metrics, latest, acwr, ready)
        val illness: IllnessKind = classifyIllness(request.illnessNote)
        val lastRun = runs.maxByOrNull { it.startEpochSec }
        return TodayData(
            today = todayKey,
            isEmpty = activities.isEmpty() && latest == null,
            form = latest,
            band = latest?.let { formBand(it.tsb) },
            acwr = acwr?.acwr,
            acwrFlag = acwr?.flag,
            lastRun = lastRun?.let { TodayLastRun(it, metrics[it.id]) },
            thisWeek = volume(weekStart, today),
            lastWeek = volume(weekStart.minus(DAYS_PER_WEEK, DateTimeUnit.DAY), weekStart.minus(1, DateTimeUnit.DAY)),
            wellness = request.wellness.maxByOrNull { it.date },
            nextWorkout = next?.takeIf(illness::allows),
            illness = illness,
            readiness = ready,
            hasPlan = plan != null,
            plan = plan?.let { planToday(it, ready) }
        )
    }

    private fun nextWorkout(
        recentNewestFirst: List<Activity>,
        metrics: Map<Long, Double>,
        latest: DailyLoadPoint?,
        acwr: AcwrPoint?,
        ready: Readiness?
    ): WorkoutSuggestion {
        val inWeek = activities.filter { it.startEpochSec >= nowEpochSec - WEEK_SEC }
            .associate { a -> a.id to a.toScience(streams[a.id]?.takeIf { a.hasStreams }, zone) }
        val week = inWeek.values.toList()
        val recent = recentNewestFirst.map { a ->
            RecentActivity(
                date = a.localDate(zone),
                name = a.name,
                sportType = a.sport.toScience(),
                distanceKm = a.distanceM / 1000.0,
                durationSec = a.movingTimeSec ?: a.durationSec,
                tss = metrics[a.id] ?: 0.0,
                loadMethod = LoadMethod.RTSS,
                avgHr = a.avgHr,
                hardSec = inWeek[a.id]?.let { activityZoneSeconds(it, profile).hard }
            )
        }
        val context = CoachContext(
            generatedAt = request.now,
            today = request.today,
            profile = profile,
            fitness = latest?.let { PmcPoint(it.date, it.ctl, it.atl, it.tsb) },
            acwr = acwr,
            weeklyDistribution = if (week.isEmpty()) null else zoneDistribution(week, profile),
            recentActivities = recent,
            readiness = ready
        )
        // Low readiness downgrades the suggestion; the guardrail backs the planner up (RACE-024).
        return enforceNextWorkoutReadiness(proposeNextWorkout(context, profile), ready)
    }

    private fun planToday(plan: TrainingPlan, ready: Readiness?): TodayPlan =
        todayPlan(TodayPlanInputs(plan, request, activities.map { it.toScience(null, zone) }, profile, ready))
}

/** Resting HR inside the 37-day readiness window ending [today]; null without readings (Android `restingHr`). */
private fun restingHr(wellness: List<DailyWellness>, today: LocalDate): List<WellnessDay>? {
    val from = today.minus(RHR_RECENT_DAYS + RHR_BASELINE_DAYS - 1, DateTimeUnit.DAY).toString()
    val asOf = today.toString()
    val days = wellness.filter { it.date in from..asOf }.sortedBy { it.date }
        .mapNotNull { e -> e.restingHr?.let { WellnessDay(date = e.date, restingHr = it.toDouble()) } }
    return days.ifEmpty { null }
}
