package org.stride.core.data.insights

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.data.metrics.ScienceMetricsRecomputer
import org.stride.core.data.metrics.resolve
import org.stride.core.data.metrics.toScience
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.repository.toModel
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.StrideDatabase
import org.stride.core.database.localDate
import org.stride.core.database.toModel
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.DailyLoadPoint
import org.stride.core.model.FormBand
import org.stride.core.science.anchors.estimateAnchors
import org.stride.core.science.anchors.resolveLthr
import org.stride.core.science.anchors.resolveMaxHr
import org.stride.core.science.anchors.resolveThresholdSpeed
import org.stride.core.science.calendar.CalendarHeatmap
import org.stride.core.science.calendar.CalendarHeatmapOptions
import org.stride.core.science.calendar.Streaks
import org.stride.core.science.calendar.calendarHeatmap
import org.stride.core.science.calendar.streaks
import org.stride.core.science.coach.proposeNextWorkout
import org.stride.core.science.model.Activity as ScienceActivity
import org.stride.core.science.model.AcwrFlag
import org.stride.core.science.model.AcwrPoint
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.CoachContext
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.model.HrZone
import org.stride.core.science.model.LoadMethod
import org.stride.core.science.model.PaceZone
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PmcPoint
import org.stride.core.science.model.Readiness
import org.stride.core.science.model.RecentActivity
import org.stride.core.science.model.RhrTrend
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WellnessDay
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.ZoneDistribution
import org.stride.core.science.plan.enforceNextWorkoutReadiness
import org.stride.core.science.plan.fitnessSeed
import org.stride.core.science.pmc.AcwrOptions
import org.stride.core.science.pmc.buildAcwrSeries
import org.stride.core.science.pmc.rampRatePerWeek
import org.stride.core.science.pmc.toDailyLoads
import org.stride.core.science.vdot.PredictionContext
import org.stride.core.science.vdot.PredictionRace
import org.stride.core.science.vdot.ResolveVdotInput
import org.stride.core.science.vdot.VdotCheckpoint
import org.stride.core.science.vdot.VdotHistory
import org.stride.core.science.vdot.VdotHistoryGoalInput
import org.stride.core.science.vdot.VdotHistoryInput
import org.stride.core.science.vdot.VdotProfileInput
import org.stride.core.science.vdot.VdotRaceInput
import org.stride.core.science.vdot.goalDistanceM
import org.stride.core.science.vdot.predictRaces
import org.stride.core.science.vdot.predictionRangeAt
import org.stride.core.science.vdot.resolveCurrentVdot
import org.stride.core.science.vdot.toTrainingDay
import org.stride.core.science.vdot.vdotHistory
import org.stride.core.science.wellness.RHR_BASELINE_DAYS
import org.stride.core.science.wellness.RHR_RECENT_DAYS
import org.stride.core.science.wellness.readiness
import org.stride.core.science.wellness.restingHrTrend
import org.stride.core.science.wellness.wellnessWindow
import org.stride.core.science.zones.computeHrZones
import org.stride.core.science.zones.computePaceZones
import org.stride.core.science.zones.zoneDistribution

/** Form band from TSB (GOAL.md §7): race-day form +5..+25, productive 0..−30, below −30 back off. */
fun formBand(tsb: Double): FormBand = when {
    tsb >= FRESH_MIN_TSB -> FormBand.FRESH
    tsb >= NEUTRAL_MIN_TSB -> FormBand.NEUTRAL
    tsb >= PRODUCTIVE_MIN_TSB -> FormBand.PRODUCTIVE
    else -> FormBand.OVERREACHING
}

const val FRESH_MIN_TSB = 5.0
const val NEUTRAL_MIN_TSB = -10.0
const val PRODUCTIVE_MIN_TSB = -30.0

/** Week-over-week volume. */
data class WeeklyVolume(val distanceM: Double, val durationSec: Double, val load: Double, val runs: Int)

data class TodayInsights(
    val today: String,
    val form: DailyLoadPoint?,
    val band: FormBand?,
    val acwr: Double?,
    val acwrFlag: AcwrFlag?,
    val thisWeek: WeeklyVolume,
    val lastWeek: WeeklyVolume,
    val nextWorkout: WorkoutSuggestion?,
    /** Today's readiness (RACE-024); null when no resting HR was recorded in the last 37 days. */
    val readiness: Readiness? = null
)

/**
 * The resting-HR trend for the Fitness chart (RACE-024): [days] are the readings inside the 37-day window
 * (30-day baseline + 7 recent days) ending on [trend].asOf, oldest first.
 */
data class RestingHrInsights(val days: List<WellnessDay>, val trend: RhrTrend)

data class WeeklyZones(val weekStart: String, val distribution: ZoneDistribution)

/**
 * One race estimate (PLAN-065): the fused median [timeSec] and its 80% interval [lowSec]..[highSec] from core:science
 * `predictRaces` (PLAN-005), whole seconds. The interval is null only when the fusion had nothing to fuse.
 */
data class RacePrediction(
    val label: String,
    val distanceM: Double,
    val timeSec: Double,
    val lowSec: Double? = null,
    val highSec: Double? = null
)

data class FitnessInsights(
    val pmc: List<DailyLoadPoint>,
    val weeklyZones: List<WeeklyZones>,
    /** The resolver's current VDOT (PLAN-004), else the profile or training estimate; null with nothing to go on. */
    val currentVdot: Double?,
    /** 5k, 10k, half and marathon with their fused ranges (PLAN-005); empty without a race or an anchor. */
    val predictions: List<RacePrediction>,
    val hrZones: List<HrZone>,
    val paceZones: List<PaceZone>,
    val rampRatePerWeek: Double?,
    /** Resting-HR trend (RACE-024); null when no resting HR was recorded in the window. */
    val restingHr: RestingHrInsights? = null,
    /** RACE-020: the last [InsightsRepository.CALENDAR_WEEKS] weeks of daily load as a heatmap, through today. */
    val calendar: CalendarHeatmap? = null,
    /** RACE-020: run-day and active-week streaks as of today. */
    val streaks: Streaks? = null,
    /** PLAN-065: the VDOT step history with its evidence, the band to race day and the shared axis (core:science). */
    val vdotHistory: VdotHistory? = null
)

/**
 * Where the Garmin import stands (MVP-024): whether any runs are stored yet, and whether
 * the history backfill is still running, so Fitness can say "still importing" instead of "empty".
 */
data class ImportProgress(val hasActivities: Boolean, val backfillInProgress: Boolean)

/**
 * Read-side insights for Today and Fitness, computed by core:science from what
 * the recompute pipeline stored. Re-evaluated whenever the daily series changes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class InsightsRepository @Inject constructor(
    private val holder: DatabaseHolder,
    private val prefs: UserPreferences,
    private val clock: StrideClock,
    private val recomputer: ScienceMetricsRecomputer,
    private val plans: PlanRepository,
    @Dispatcher(StrideDispatchers.Default) private val dispatcher: CoroutineDispatcher
) {
    /**
     * Today's insights, recomputed when activities, the daily series or settings change, and
     * when the local date changes (a screen left open past midnight, AUD-031). A sync writes
     * many rows in quick succession; [settledRecompute] collapses each burst into one
     * recompute instead of reloading everything per emission (AUD-036).
     */
    fun observeToday(): Flow<TodayInsights> = holder.current.flatMapLatest { db ->
        val triggers = combine(
            db.metricsDao().observeLatestDailyLoad(),
            db.activityDao().observeAll(),
            db.wellnessDao().observeLatest(),
            prefs.settings,
            clock.dates()
        ) { _, _, _, _, _ -> }
        settledRecompute(triggers, SETTLE_MS) { today(db) }
    }.flowOn(dispatcher)

    fun observeFitness(): Flow<FitnessInsights> = holder.current.flatMapLatest { db ->
        // Room re-emits on every write to the table, so the latest-wellness query also catches backfilled days.
        // Race verdicts and the plan (goal, checkpoints) feed the VDOT history and predictions (PLAN-065).
        val triggers = combine(
            db.metricsDao().observeLatestDailyLoad(),
            db.wellnessDao().observeLatest(),
            prefs.settings,
            db.raceDao().observeOverrides(),
            plans.plan
        ) { _, _, _, _, _ -> }
        settledRecompute(triggers, SETTLE_MS) { fitness(db) }
    }.flowOn(dispatcher)

    /** Whether runs exist and the backfill is incomplete. No sync state (demo, never synced) is not importing. */
    fun observeImportProgress(): Flow<ImportProgress> = holder.current.flatMapLatest { db ->
        combine(db.activityDao().observeHasAny(), db.syncStateDao().observe()) { hasAny, state ->
            ImportProgress(hasActivities = hasAny, backfillInProgress = state != null && !state.backfillComplete)
        }
    }.distinctUntilChanged().flowOn(dispatcher)

    private suspend fun dailyLoads(db: StrideDatabase): List<DailyLoad> = db.metricsDao().allDailyLoads()
        .filter { it.load > 0 }
        .map { DailyLoad(date = it.date, tss = it.load, durationSec = 0.0, distanceM = 0.0, method = LoadMethod.RTSS) }

    suspend fun today(db: StrideDatabase = holder.db): TodayInsights {
        val today = clock.today()
        val series = db.metricsDao().allDailyLoads().map { it.toModel() }
        val latest = series.lastOrNull { it.date <= today.toString() }
        val loads = dailyLoads(db)
        val acwr: AcwrPoint? =
            if (loads.isEmpty()) null else buildAcwrSeries(loads, AcwrOptions(throughDate = today.toString())).lastOrNull()
        val weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        // Only the rows Today needs: the last two calendar weeks and the most recent runs (AUD-036).
        val twoWeeks = db.activityDao().between(weekStart.minusWeeks(1).toString(), today.toString()).map { it.toModel() }
        val recentNewestFirst = db.activityDao().page(RECENT_COUNT, 0).map { it.toModel() }
        val weekActivities = db.activityDao().startedSince(clock.now().epochSecond - WEEK_SEC).map { it.toModel() }
        val ids = (twoWeeks + recentNewestFirst + weekActivities).map { it.id }.distinct()
        val metrics = if (ids.isEmpty()) emptyMap() else db.metricsDao().activityMetricsFor(ids).associateBy { it.activityId }
        fun volume(from: LocalDate, to: LocalDate): WeeklyVolume {
            val inWeek = twoWeeks.filter { a ->
                val d = LocalDate.parse(a.localDate(clock.zone()))
                !d.isBefore(from) && !d.isAfter(to) && a.sport.isRun
            }
            return WeeklyVolume(
                distanceM = inWeek.sumOf { it.distanceM },
                durationSec = inWeek.sumOf { it.movingTimeSec ?: it.durationSec },
                load = inWeek.sumOf { metrics[it.id]?.load ?: 0.0 },
                runs = inWeek.size
            )
        }
        val profile = recomputer.resolvedProfile()
        val ready = restingHr(db, today)?.let { readiness(it.trend, tsb = latest?.tsb, acwrFlag = acwr?.flag) }
        val next = if (recentNewestFirst.isEmpty()) {
            null
        } else {
            val recent = recentNewestFirst.map { a ->
                val m = metrics[a.id]
                RecentActivity(
                    date = a.localDate(clock.zone()),
                    name = a.name,
                    sportType = a.sport.toScience(),
                    distanceKm = a.distanceM / 1000.0,
                    durationSec = a.movingTimeSec ?: a.durationSec,
                    tss = m?.load ?: 0.0,
                    loadMethod = LoadMethod.RTSS,
                    avgHr = a.avgHr
                )
            }
            val weekScience = weekActivities
                .map { a -> a.toScience(if (a.hasStreams) db.streamDao().get(a.id)?.toModel() else null, clock.zone()) }
            val context = CoachContext(
                generatedAt = clock.now().toString(),
                profile = profile,
                fitness = latest?.let { PmcPoint(it.date, it.ctl, it.atl, it.tsb) },
                acwr = acwr,
                weeklyDistribution = if (weekScience.isEmpty()) null else zoneDistribution(weekScience, profile),
                recentActivities = recent,
                readiness = ready
            )
            // Low readiness downgrades the suggestion; the guardrail backs the planner up (RACE-024).
            enforceNextWorkoutReadiness(proposeNextWorkout(context, profile), ready)
        }
        return TodayInsights(
            today = today.toString(),
            form = latest,
            band = latest?.let { formBand(it.tsb) },
            acwr = acwr?.acwr,
            acwrFlag = acwr?.flag,
            thisWeek = volume(weekStart, today),
            lastWeek = volume(weekStart.minusWeeks(1), weekStart.minusDays(1)),
            nextWorkout = next,
            readiness = ready
        )
    }

    /** Garmin resting HR over the 37-day readiness window ending today, with its trend; null without readings. */
    private suspend fun restingHr(db: StrideDatabase, today: LocalDate): RestingHrInsights? {
        val asOf = today.toString()
        val from = today.minusDays(RHR_RECENT_DAYS + RHR_BASELINE_DAYS - 1L).toString()
        val days = db.wellnessDao().restingHrBetween(from, asOf).mapNotNull { e ->
            e.restingHr?.let { WellnessDay(date = e.date, restingHr = it.toDouble()) }
        }
        if (days.isEmpty()) return null
        return RestingHrInsights(days = wellnessWindow(days, asOf), trend = restingHrTrend(days, asOf))
    }

    suspend fun fitness(db: StrideDatabase = holder.db): FitnessInsights {
        val today = clock.today()
        val pmc = db.metricsDao().allDailyLoads().map { it.toModel() }
        val activities = db.activityDao().allChronological().map { it.toModel() }
        val metrics = db.metricsDao().allActivityMetrics().associateBy { it.activityId }
        val profile: AthleteProfile = recomputer.resolvedProfile()
        // The durable daily series (not raw activities): the calendar and streaks outlive any activity pruning.
        val loads = dailyLoads(db)
        fun weekOf(a: org.stride.core.model.Activity): LocalDate =
            LocalDate.parse(a.localDate(clock.zone())).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val firstWeek = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(ZONE_WEEKS - 1L)
        val runs = activities.filter { it.sport.isRun }
        val weeklyZones = runs.filter { !weekOf(it).isBefore(firstWeek) }.groupBy(::weekOf).toSortedMap().map { (week, list) ->
            val sci = list.map { a -> a.toScience(if (a.hasStreams) db.streamDao().get(a.id)?.toModel() else null, clock.zone()) }
            WeeklyZones(week.toString(), zoneDistribution(sci, profile))
        }
        val science = activities.map { it.toScience(null, clock.zone()) }
        val estimated = estimateAnchors(science).vdot
        val vdot = vdotInsights(db, science, profile, today.toString())
        val currentVdot = vdot.currentVdot ?: profile.vdot ?: estimated
        val lthr = resolveLthr(profile)
        val threshold = resolveThresholdSpeed(profile)
        return FitnessInsights(
            pmc = pmc,
            weeklyZones = weeklyZones,
            currentVdot = currentVdot,
            predictions = vdot.predictions,
            hrZones = lthr?.let { computeHrZones(it, resolveMaxHr(profile)) }.orEmpty(),
            paceZones = threshold?.let { computePaceZones(it) }.orEmpty(),
            rampRatePerWeek = if (pmc.size > 7) rampRatePerWeek(pmc.map { PmcPoint(it.date, it.ctl, it.atl, it.tsb) }) else null,
            restingHr = restingHr(db, today),
            calendar = calendarHeatmap(loads, CalendarHeatmapOptions(weeks = CALENDAR_WEEKS.toDouble(), throughDate = today.toString())),
            streaks = streaks(loads, today.toString()),
            vdotHistory = vdot.history
        )
    }

    private class VdotInsights(val currentVdot: Double?, val predictions: List<RacePrediction>, val history: VdotHistory)

    /**
     * PLAN-065: the resolver's current VDOT, the fused race predictions and the VDOT history, from the same inputs the
     * TS surfaces gather (`loadVdotInputs`, `loadRacePredictionsView`, `loadVdotHistoryView`): the resolved race results
     * (the user's verdicts win), the profile VDOT, the training estimate, the daily distance and time, and the plan's goal
     * and checkpoints. No time trials are recorded on Android yet.
     */
    private suspend fun vdotInsights(
        db: StrideDatabase,
        activities: List<ScienceActivity>,
        profile: AthleteProfile,
        asOf: String
    ): VdotInsights {
        val races = resolve(db.raceDao().allResults(), db.raceDao().allOverrides())
        val dailyLoads = toDailyLoads(activities, profile)
        val inputs = ResolveVdotInput(
            asOf = asOf,
            races = races.map { VdotRaceInput(it.activityId, it.date, it.distance, it.movingTime, it.vdot, it.isRace) },
            profile = profile.vdot?.let { VdotProfileInput(it, profile.anchorsUpdatedAt) },
            trainingVdot = fitnessSeed(activities, asOf)?.vdot,
            dailyLoads = dailyLoads.map { it.toTrainingDay() }
        )
        val predictions = predictRaces(
            PredictionContext(
                profile = profile,
                raceResults = races.map {
                    PredictionRace(it.activityId, it.date, it.name, it.distance, it.movingTime, it.vdot, it.isRace, it.decidedBy)
                },
                asOfDate = asOf,
                dailyLoads = dailyLoads
            )
        )
        val plan = plans.plan.first()
        val goal = goalInput(plan)
        val history = vdotHistory(
            VdotHistoryInput(
                asOf = inputs.asOf,
                races = inputs.races,
                profile = inputs.profile,
                trainingVdot = inputs.trainingVdot,
                dailyLoads = inputs.dailyLoads,
                checkpoints = plan?.checkpoints.orEmpty().map { VdotCheckpoint(it.date, it.from, it.to, it.reason) },
                goal = goal,
                prediction = goal?.let { predictionRangeAt(predictions, it.distanceM) }
            )
        )
        val rows = predictions.predictions.map { p ->
            RacePrediction(p.label, p.meters, p.range?.medianSec ?: p.vdotTimeSec, p.range?.lowSec, p.range?.highSec)
        }
        return VdotInsights(resolveCurrentVdot(inputs).vdot, rows, history)
    }

    /** The goal race: the saved race plan's goal, else the profile's race goal; null without one. */
    private suspend fun goalInput(plan: TrainingPlan?): VdotHistoryGoalInput? {
        val planGoal = plan?.goal?.takeIf { plan.kind != PlanKind.BUILD && !it.date.isNullOrEmpty() }
        if (planGoal != null) {
            val m = goalDistanceM(planGoal)
            if (m > 0) return VdotHistoryGoalInput(m, planGoal.date, planGoal.goalTimeSec, planGoal.name)
        }
        val profileGoal = prefs.current().profile.raceGoal ?: return null
        return VdotHistoryGoalInput(profileGoal.distanceM, profileGoal.date, profileGoal.targetTimeSec)
    }

    companion object {
        private const val RECENT_COUNT = 14
        private const val WEEK_SEC = 7L * 24 * 3600
        private const val ZONE_WEEKS = 12

        /** Heatmap width on the phone: half a year of Monday-start weeks keeps each day tappable-sized. */
        const val CALENDAR_WEEKS = 26

        /** How long the database must stay quiet before insights recompute (a sync burst settles first). */
        const val SETTLE_MS = 300L
    }
}

/**
 * Runs [compute] for the first trigger straight away, then once per burst: later
 * triggers wait until [windowMs] pass without another, and a newer burst cancels a
 * recompute still in flight. Database flows emit on every write, so without this a
 * sync would reload every activity and metric dozens of times (AUD-036).
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
internal fun <T> settledRecompute(triggers: Flow<Unit>, windowMs: Long, compute: suspend () -> T): Flow<T> = flow {
    var first = true
    emitAll(
        triggers.debounce {
            if (first) {
                first = false
                0L
            } else {
                windowMs
            }
        }
    )
}.mapLatest { compute() }
