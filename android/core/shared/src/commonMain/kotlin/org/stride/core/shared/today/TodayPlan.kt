package org.stride.core.shared.today

import org.stride.core.model.DailyLoadPoint
import org.stride.core.model.DailyWellness
import org.stride.core.model.SportType as AppSport
import org.stride.core.science.model.Activity
import org.stride.core.science.model.ActivitySource
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.model.LoadMethod
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.Readiness
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WellnessDay
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.CHECKPOINT_FLAG_WINDOW_DAYS
import org.stride.core.science.plan.DayReadiness
import org.stride.core.science.plan.DisruptionOptions
import org.stride.core.science.plan.GapCurrentVdot
import org.stride.core.science.plan.GapOptions
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.TodayAdaptationInput
import org.stride.core.science.plan.adaptPlanForToday
import org.stride.core.science.plan.fitnessSeed
import org.stride.core.science.plan.planHistoryRuns
import org.stride.core.science.plan.readinessFlags
import org.stride.core.science.plan.sessionKey
import org.stride.core.science.pmc.AcwrOptions
import org.stride.core.science.pmc.RUNNING_LOAD_SPORTS
import org.stride.core.science.pmc.buildAcwrSeries
import org.stride.core.science.race.RaceResult
import org.stride.core.science.race.resolveRaceResults
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.ResolveVdotInput
import org.stride.core.science.vdot.TrainingDay
import org.stride.core.science.vdot.VdotProfileInput
import org.stride.core.science.vdot.VdotRaceInput
import org.stride.core.science.vdot.resolveCurrentVdot
import org.stride.core.science.wellness.readiness
import org.stride.core.science.wellness.restingHrTrend
import org.stride.core.shared.metrics.toModel
import org.stride.core.shared.metrics.toScience
import org.stride.core.shared.plan.adaptationLogOrNull
import org.stride.core.shared.plan.savedBreaks
import org.stride.core.shared.plan.settledBreaks

/** What today's plan view reads (Android core:data `PlanAdaptation.inputs`): the stored rows and what Today resolved. */
internal class TodayPlanInputs(
    val plan: TrainingPlan,
    val request: TodayRequest,
    /** Every activity for core:science, oldest first. */
    val activities: List<Activity>,
    /** The resolved profile. */
    val profile: AthleteProfile,
    /** Today's full readiness (resting HR, form and workload), as the Today screen computes it. */
    val todayReadiness: Readiness?,
    /** The kept check-in. */
    val kept: KeptCheckIn = KeptCheckIn.of(request.checkIn, request.today)
)

/**
 * Today's planned session after the disruption rules, read-only (PLAN-064): Android's `PlanAdaptation.todayView` with
 * the request's check-in, mapped as feature:today's `planToday` maps it. The log in [TodayRequest.planState] says which
 * breaks the adaptation loop already settled, so a saved plan is not eased for them again.
 */
internal fun todayPlan(inputs: TodayPlanInputs): TodayPlan {
    val input = todayAdaptationInput(inputs)
    val view = inputs.kept.over(adaptPlanForToday(input), input.progress)
    val shown = planTodayView(view)
    return if (inputs.kept.hold == null || view.halted) shown else shown.inHold(view, ranKeys(inputs.plan, input.progress))
}

/**
 * This card on a day a check-in holds. The rules leave two things in the day that nobody should start: a session that was
 * already run ([ran], from [ranKeys]), and the race, which stays in the plan. The first is said to be done; the second is
 * taken out of today and named only as what was planned, without its minutes.
 */
private fun TodayPlan.inHold(view: TodayAdaptation, ran: Set<String>): TodayPlan {
    val day = view.today.orEmpty().withIndex().filter { it.value.type != WorkoutType.REST }
    val (done, open) = day.partition { sessionKey(view.date, it.index) in ran }
    val left = day.filter { it in done || it.value.type != WorkoutType.RACE }
    val here = copy(alreadyRun = done.isNotEmpty() && left.size == done.size)
    if (open.none { it.value.type == WorkoutType.RACE }) return here
    return here.copy(
        sessions = left.map { it.value.title },
        planned = (view.planned ?: view.today).orEmpty().filter { it.type != WorkoutType.REST }.map(::titleInHold),
        todaySessions = left.map { it.value },
        raceHeld = true
    )
}

/** The adaptation input `PlanAdaptation.view` builds. */
internal fun todayAdaptationInput(inputs: TodayPlanInputs): TodayAdaptationInput {
    val request = inputs.request
    val today = request.today
    val plan = inputs.plan
    val training = trainingDays(inputs.activities)
    val stored = request.races.map { it.toScience() }
    val races = resolveRaceResults(stored, request.raceOverrides.mapNotNull { it.toScience() }).map {
        VdotRaceInput(it.activityId, it.date, it.distance, it.movingTime, it.vdot, it.isRace)
    }
    val profile = inputs.profile
    val resolved = resolveCurrentVdot(
        ResolveVdotInput(
            asOf = request.now,
            races = races,
            profile = profile.vdot?.let { VdotProfileInput(it, profile.anchorsUpdatedAt) },
            trainingVdot = fitnessSeed(inputs.activities, today)?.vdot,
            dailyLoads = training
        )
    )
    val progress = PlanProgress(
        planId = plan.id,
        updatedAt = "",
        entries = request.progress.filter { it.planId == plan.id }.map { it.toModel() },
        overrides = request.progressOverrides.filter { it.planId == plan.id }.map { it.toModel() }
    )
    val wellness = planWellness(request.wellness, today)
    val log = adaptationLogOrNull(request.planState)
    return TodayAdaptationInput(
        plan = plan,
        progress = progress,
        gap = GapOptions(
            base = DisruptionOptions(request.now, planHistoryRuns(inputs.activities), profile.experienceLevel),
            profile = profile,
            currentVdot = GapCurrentVdot(resolved.vdot, resolved.source, resolved.adjustments)
        ),
        dailyLoads = training,
        runningLoads = trainingDays(inputs.activities.filter { it.sportType in RUNNING_LOAD_SPORTS }),
        note = inputs.kept.note,
        readiness = readinessByDate(wellness, today, todayReadiness(wellness, request.dailyLoads, today)),
        resolved = resolved,
        flags = readinessFlags(wellness, DateKeys.addDays(today, -2 * CHECKPOINT_FLAG_WINDOW_DAYS), today),
        settledGaps = log.settledBreaks(),
        savedGaps = log.savedBreaks(),
        sickSince = inputs.kept.hold?.since,
        symptomFreeSince = inputs.kept.hold?.answeredOn
    )
}

/** What Today's plan card shows from the adaptation's view of today (Android feature:today `planToday`). */
fun planTodayView(view: TodayAdaptation): TodayPlan {
    val titles = { list: List<WorkoutSuggestion>? -> list.orEmpty().filter { it.type != WorkoutType.REST }.map { it.title } }
    val sessions = titles(view.today)
    val planned = titles(view.planned)
    return TodayPlan(
        date = view.date,
        sessions = if (view.halted) emptyList() else sessions,
        planned = planned.takeIf { !view.halted && it != sessions }.orEmpty(),
        deferredTitle = view.deferred?.title,
        deferredTo = view.deferred?.to,
        reasons = view.reasons,
        halted = view.halted,
        todaySessions = if (view.halted) emptyList() else view.today.orEmpty().filter { it.type != WorkoutType.REST },
        scheduled = view.halted || view.today != null
    )
}

/**
 * Today's full readiness from the plan's 90-day wellness (Android `PlanAdaptation.todayReadiness`); null without
 * resting-HR readings.
 */
private fun todayReadiness(wellness: List<WellnessDay>, series: List<DailyLoadPoint>, today: String): Readiness? {
    if (wellness.isEmpty()) return null
    val sorted = series.sortedBy { it.date }
    val latest = sorted.lastOrNull { it.date <= today }
    val loads = sorted.filter { it.load > 0 }
        .map { DailyLoad(date = it.date, tss = it.load, durationSec = 0.0, distanceM = 0.0, method = LoadMethod.RTSS) }
    val acwr = if (loads.isEmpty()) null else buildAcwrSeries(loads, AcwrOptions(throughDate = today)).lastOrNull()
    return readiness(restingHrTrend(wellness, today), tsb = latest?.tsb, acwrFlag = acwr?.flag)
}

/** The training of [activities] per local day: the series detectRunningGap and the resolver read (Android `trainingDays`). */
internal fun trainingDays(activities: List<Activity>): List<TrainingDay> = activities
    .groupBy { DateKeys.toDateKey(it.startDateLocal ?: it.startDate) }
    .map { (date, day) -> TrainingDay(date, day.sumOf { it.movingTime }) }
    .sortedBy { it.date }

/**
 * Readiness for each of the 7 days ending [asOf] from the resting-HR trend alone; [today] (form and workload
 * included) replaces the reading for asOf. Mirrors plan-disruption-view.ts#readinessByDate (Android
 * `readinessByDate`).
 */
internal fun readinessByDate(wellness: List<WellnessDay>, asOf: String, today: Readiness?): Map<String, DayReadiness?> {
    val end = DateKeys.toDateKey(asOf)
    val out = LinkedHashMap<String, DayReadiness?>()
    for (k in READINESS_DAYS - 1 downTo 0) {
        val d = DateKeys.addDays(end, -k)
        if (wellness.none { DateKeys.toDateKey(it.date) == d }) continue
        val r = readiness(restingHrTrend(wellness, d))
        out[d] = DayReadiness(r.level, r.score)
    }
    if (today != null) out[end] = DayReadiness(today.level, today.score)
    return out
}

private const val READINESS_DAYS = 7

/** Resting HR over the [WELLNESS_LOOKBACK_DAYS] days through [today], oldest first (Android `PlanAdaptation.inputs`). */
private fun planWellness(wellness: List<DailyWellness>, today: String): List<WellnessDay> {
    val from = DateKeys.addDays(today, -WELLNESS_LOOKBACK_DAYS)
    return wellness.filter { it.date in from..today }.sortedBy { it.date }
        .mapNotNull { w -> w.restingHr?.let { WellnessDay(date = w.date, restingHr = it.toDouble()) } }
}

/** The science race result of a stored row (Android core:data `RaceResultEntity.toScience`). */
private fun StoredRaceResult.toScience() = RaceResult(
    activityId = activityId.toString(),
    date = date,
    startDate = startDate,
    name = name,
    source = ActivitySource.UPLOAD,
    sportType = (AppSport.entries.firstOrNull { it.name == sport } ?: AppSport.OTHER).toScience(),
    distance = distanceM,
    movingTime = movingTimeSec,
    elapsedTime = elapsedTimeSec,
    vdot = vdot,
    score = score,
    isRace = isRace,
    reasons = if (reasons.isEmpty()) emptyList() else reasons.split("\n"),
    detectedAt = detectedAt
)
