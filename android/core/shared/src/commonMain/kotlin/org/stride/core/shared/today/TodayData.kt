package org.stride.core.shared.today

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.serialization.Serializable
import org.stride.core.model.Activity
import org.stride.core.model.ActivityStreams
import org.stride.core.model.AthleteProfile as AppProfile
import org.stride.core.model.DailyLoadPoint
import org.stride.core.model.DailyWellness
import org.stride.core.model.FormBand
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.AcwrFlag
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.Readiness
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WellnessDay
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.plan.enforceNextWorkoutReadiness
import org.stride.core.science.wellness.RHR_BASELINE_DAYS
import org.stride.core.science.wellness.RHR_RECENT_DAYS
import org.stride.core.science.wellness.ReadinessV2
import org.stride.core.science.wellness.readiness
import org.stride.core.shared.metrics.PlanOverrideRow
import org.stride.core.shared.metrics.PlanProgressRow
import org.stride.core.shared.metrics.StoredRaceOverride
import org.stride.core.shared.metrics.resolveAthleteProfile
import org.stride.core.shared.metrics.toModel
import org.stride.core.shared.metrics.toScience
import org.stride.core.shared.metrics.zoneOrNull
import org.stride.core.shared.plan.PlanModels
import org.stride.core.shared.plan.datedIn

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
 * What the Today screen reads from the database (IOS-041): the stored rows. The numbers are [todayNumbers]'s and
 * [suggestWorkout]'s, as Android's are.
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
    /** The state stored with the saved plan (an `AdaptState` as JSON): its log says which breaks the plan is eased for already. */
    val planState: String? = null,
    /** YYYY-MM-DD in the phone's zone. */
    val today: String,
    /** The current instant as ISO-8601 in [zone]: its first ten characters are read as the day. */
    val now: String,
    /** The phone's zone (IANA or offset): dates an activity without one. */
    val zone: String,
    /** The kept answer to "How do you feel?" as it is stored ([KeptCheckIn]); null without one. */
    val checkIn: String? = null
)

/** Week-over-week volume. */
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
    val scheduled: Boolean = true,
    /** A check-in holds today and every session listed was run before it: they are a record, not something to do. */
    val alreadyRun: Boolean = false,
    /** The race is today and a check-in holds it: it is not in [sessions], and every surface says [NO_RACE_FOR_NOW]. */
    val raceHeld: Boolean = false
) {
    /** What was run when [alreadyRun], in plain words: a session's own title can be its steps. Null otherwise. */
    val ranText: String? get() = todaySessions.takeIf { alreadyRun }?.joinToString(" + ") { PlanModels.titleOf(it) }
}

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
    /** Today's planned session after the adaptation rules; null without a plan, unless a check-in stopped training. */
    val plan: TodayPlan?,
    /** What today's check-in described. [nextWorkout] keeps to its rules ([allows]), and so must anything built on this. */
    val illness: IllnessKind = IllnessKind.NONE,
    /** Readiness v2, which Android shows in place of [readiness] and its score; null in [TodaySession], whose readiness card keeps v1 until IOS-120. */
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

/** Days of resting HR the plan reads: the checkpoint flags plus the trend baseline (Android `WELLNESS_LOOKBACK_DAYS`). */
const val WELLNESS_LOOKBACK_DAYS = 90

/**
 * The Today screen's numbers for one set of stored rows (IOS-041). The caller adds the streams of [streamIds] one at a
 * time ([addStreams]), then reads [data] or a [screen]: everything is computed once. [plan] is the saved plan, if any.
 */
class TodaySession(private val request: TodayRequest, plan: TrainingPlan?) {
    private val today: LocalDate = LocalDate.parse(request.today)
    private val zone: TimeZone = zoneOrNull(request.zone) ?: TimeZone.UTC
    private val plan: TrainingPlan? = plan?.datedIn(zone)
    private val kept = KeptCheckIn.of(request.checkIn, request.today)
    private val activities = request.activities.sortedWith(compareBy<Activity> { it.startEpochSec }.thenBy { it.id })
    private val streams = mutableMapOf<Long, ActivityStreams>()
    private val nowEpochSec: Long = kotlin.time.Instant.parse(request.now).epochSeconds

    /** The resolved profile (overrides, then estimates), as Android's recompute resolves it. */
    val profile: AthleteProfile = resolveAthleteProfile(request.profile, activities, today, zone)

    /** Activities whose streams the week's intensity split reads: started in the last 7 days, with streams. */
    val streamIds: List<Long> = activities.filter { it.startEpochSec >= nowEpochSec - TODAY_WEEK_SEC && it.hasStreams }.map { it.id }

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

    private fun compute(): TodayData {
        val loads = request.loads.associate { it.activityId to it.load }
        val rows = TodayRows(
            activities = activities,
            loads = loads,
            dailyLoads = request.dailyLoads,
            restingHr = restingHr(request.wellness, today),
            profile = profile,
            today = today,
            now = request.now,
            zone = zone,
            streams = streams::get
        )
        val numbers = todayNumbers(rows)
        val ready = numbers.readiness
        // Low readiness downgrades the suggestion; the guardrail backs the planner up (RACE-024).
        val next = suggestWorkout(rows, numbers.form, numbers.acwr, ready)?.let { enforceNextWorkoutReadiness(it, ready) }
        val lastRun = activities.filter { it.sport.isRun }.maxByOrNull { it.startEpochSec }
        return TodayData(
            today = today.toString(),
            isEmpty = activities.isEmpty() && numbers.form == null,
            form = numbers.form,
            band = numbers.band,
            acwr = numbers.acwr?.acwr,
            acwrFlag = numbers.acwr?.flag,
            lastRun = lastRun?.let { TodayLastRun(it, loads[it.id]) },
            thisWeek = numbers.thisWeek,
            lastWeek = numbers.lastWeek,
            wellness = request.wellness.maxByOrNull { it.date },
            nextWorkout = next?.let { kept.illness.suggestionInHold(it, kept.phase) },
            illness = kept.illness,
            checkInPhase = kept.phase,
            // As with Android's: "Readiness high" beside a held day would invite the runner out. The plan's rules still read it.
            readiness = ready.takeIf { kept.illness == IllnessKind.NONE },
            hasPlan = plan != null,
            plan = planToday()
        )
    }

    /** A stop is said with or without a plan, whatever the plan's own rules make of the day. */
    private fun planToday(): TodayPlan? {
        if (kept.unreadable) return unreadableToday(request.today)
        val view = plan?.let { p ->
            todayPlan(TodayPlanInputs(p, request, activities.map { it.toScience(null, zone) }, profile, kept))
        }
        return if (kept.stopped && view?.halted != true) stoppedToday(request.today) else view
    }
}

/** Resting HR inside the 37-day readiness window ending [today], oldest first. */
internal fun restingHr(wellness: List<DailyWellness>, today: LocalDate): List<WellnessDay> {
    val from = today.minus(RHR_RECENT_DAYS + RHR_BASELINE_DAYS - 1, DateTimeUnit.DAY).toString()
    val asOf = today.toString()
    return wellness.filter { it.date in from..asOf }.sortedBy { it.date }
        .mapNotNull { e -> e.restingHr?.let { WellnessDay(date = e.date, restingHr = it.toDouble()) } }
}
