package org.stride.core.shared.today

import org.stride.core.model.DailyWellness
import org.stride.core.model.SportType as AppSport
import org.stride.core.science.model.Activity
import org.stride.core.science.model.ActivitySource
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanProgress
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
import org.stride.core.science.pmc.RUNNING_LOAD_SPORTS
import org.stride.core.science.race.RaceResult
import org.stride.core.science.race.resolveRaceResults
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.ResolveVdotInput
import org.stride.core.science.vdot.TrainingDay
import org.stride.core.science.vdot.VdotProfileInput
import org.stride.core.science.vdot.VdotRaceInput
import org.stride.core.science.vdot.resolveCurrentVdot
import org.stride.core.shared.metrics.toModel
import org.stride.core.shared.metrics.toScience
import org.stride.core.shared.plan.AdaptLoadRow
import org.stride.core.shared.plan.adaptationLogOrNull
import org.stride.core.shared.plan.recoverySources
import org.stride.core.shared.plan.savedBreaks
import org.stride.core.shared.plan.settledBreaks
import org.stride.core.shared.readiness.RecoveryReadiness

/** What today's plan view reads (Android core:data `PlanAdaptation.inputs`): the stored rows and what Today resolved. */
internal class TodayPlanInputs(
    val plan: TrainingPlan,
    val request: TodayRequest,
    /** Every activity for core:science, oldest first. */
    val activities: List<Activity>,
    /** The resolved profile. */
    val profile: AthleteProfile,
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
    // A warm-up on race day is not the race, as on Android.
    val ran = input.progress?.racesFor(inputs.plan, inputs.request.today)
    val adapted = inputs.kept.over(adaptPlanForToday(input), ran)
    val view = adapted.shownIn(inputs.plan, adapted.plan ?: inputs.plan, input.progress)
    val shown = planTodayView(view)
    return if (inputs.kept.hold == null || view.halted) shown else shown.inHold(view, ranKeys(inputs.plan, ran))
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
        readiness = request.readinessByDate(),
        resolved = resolved,
        flags = readinessFlags(wellness, DateKeys.addDays(today, -2 * CHECKPOINT_FLAG_WINDOW_DAYS), today),
        settledGaps = log.settledBreaks(),
        savedGaps = log.savedBreaks(),
        sickSince = inputs.kept.hold?.since,
        symptomFreeSince = inputs.kept.hold?.answeredOn
    )
}

/** Readiness v2 for the week to today, as the adaptive plan and Android read it: every surface eases the same day. */
private fun TodayRequest.readinessByDate(): Map<String, DayReadiness?> {
    val loads = dailyLoads.sortedBy { it.date }.map { AdaptLoadRow(it.date, it.load, it.ctl, it.atl, it.tsb) }
    return RecoveryReadiness.byDate(recoverySources(wellness, loads, emptyList(), today), today)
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

/** The training of [activities] per local day: the series detectRunningGap and the resolver read (Android `trainingDays`). */
internal fun trainingDays(activities: List<Activity>): List<TrainingDay> = activities
    .groupBy { DateKeys.toDateKey(it.startDateLocal ?: it.startDate) }
    .map { (date, day) -> TrainingDay(date, day.sumOf { it.movingTime }) }
    .sortedBy { it.date }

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
