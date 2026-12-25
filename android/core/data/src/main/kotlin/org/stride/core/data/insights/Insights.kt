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
import kotlinx.coroutines.withContext
import kotlinx.datetime.toKotlinLocalDate
import kotlinx.datetime.toKotlinTimeZone
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.data.metrics.ScienceMetricsRecomputer
import org.stride.core.data.metrics.resolve
import org.stride.core.data.metrics.toScience
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.readiness.recoverySources
import org.stride.core.data.readiness.sportLoads
import org.stride.core.data.repository.observeRaceEdits
import org.stride.core.data.repository.toModel
import org.stride.core.data.repository.vdotUserInputs
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.StrideDatabase
import org.stride.core.database.localDate
import org.stride.core.database.toModel
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.DailyLoadPoint
import org.stride.core.model.FormBand
import org.stride.core.science.calendar.CalendarHeatmap
import org.stride.core.science.calendar.Streaks
import org.stride.core.science.coach.IllnessKind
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
import org.stride.core.science.model.PmcPoint
import org.stride.core.science.model.Readiness
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.science.model.RecentActivity
import org.stride.core.science.model.Units
import org.stride.core.science.model.WellnessDay
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.plan.RecoveryDay
import org.stride.core.science.plan.RunDistance
import org.stride.core.science.plan.RunSpike
import org.stride.core.science.plan.easeWorkout
import org.stride.core.science.plan.recentRunSpike
import org.stride.core.science.pmc.AcwrOptions
import org.stride.core.science.pmc.LoadOverview
import org.stride.core.science.pmc.RUNNING_LOAD_SPORTS
import org.stride.core.science.pmc.SportLoad
import org.stride.core.science.pmc.buildAcwrSeries
import org.stride.core.science.pmc.loadOverview
import org.stride.core.science.pmc.splitLoads
import org.stride.core.science.vdot.VdotHistory
import org.stride.core.science.vdot.VdotResolution
import org.stride.core.science.vdot.resolveCurrentVdot
import org.stride.core.science.wellness.ReadinessV2Input
import org.stride.core.science.wellness.readiness
import org.stride.core.science.wellness.readinessV2
import org.stride.core.science.zones.activityZoneSeconds
import org.stride.core.science.zones.zoneDistribution
import org.stride.core.shared.fitness.FitnessVdot
import org.stride.core.shared.fitness.fitnessCalendar
import org.stride.core.shared.fitness.fitnessHrZones
import org.stride.core.shared.fitness.fitnessPaceZones
import org.stride.core.shared.fitness.fitnessRampRate
import org.stride.core.shared.fitness.fitnessStreaks
import org.stride.core.shared.fitness.fitnessVdot
import org.stride.core.shared.fitness.restingHrInsights
import org.stride.core.shared.fitness.restingHrWindowStart
import org.stride.core.shared.fitness.vdotSources
import org.stride.core.shared.fitness.weeklyZones
import org.stride.core.shared.fitness.zoneRunIds
import org.stride.core.shared.fuel.leaves
import org.stride.core.shared.metrics.ActivityIntensity
import org.stride.core.shared.metrics.MetricDetail
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.metrics.MetricRange
import org.stride.core.shared.metrics.MetricTilesRequest
import org.stride.core.shared.metrics.MetricTilesSession
import org.stride.core.shared.metrics.formOnDay
import org.stride.core.shared.readiness.RecoveryReadiness
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.suggestionInHold

/** Form band from TSB (GOAL.md §7); shared with iOS since IOS-051 (core:shared `CoachTrend.kt`). */
fun formBand(tsb: Double): FormBand = org.stride.core.shared.coach.formBand(tsb)

const val FRESH_MIN_TSB = org.stride.core.shared.coach.FRESH_MIN_TSB
const val NEUTRAL_MIN_TSB = org.stride.core.shared.coach.NEUTRAL_MIN_TSB
const val PRODUCTIVE_MIN_TSB = org.stride.core.shared.coach.PRODUCTIVE_MIN_TSB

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
    /** The suggestion, null when there is none. Show it only [inRecovery] after a race and [after] today's check-in. */
    val nextWorkout: WorkoutSuggestion?,
    /** Readiness v1's score, which iOS shows; no Android screen reads it. Null without a resting HR in the last 37 days. */
    val readiness: Readiness? = null,
    /**
     * What readiness v2 reads as of today, without the illness check-in ([org.stride.core.data.readiness.ReadinessRepository]
     * adds it and builds the screen). [nextWorkout] is [suggestedWorkout] after v2, which only keeps or eases it.
     */
    val readinessInput: ReadinessV2Input = ReadinessV2Input(today, emptyList(), emptyList()),
    val suggestedWorkout: WorkoutSuggestion? = null,
    /** Total and running load side by side; null without any load. */
    val load: LoadOverview? = null,
    /** The biggest single-run spike of the last 7 days: information only. Null when there was none. */
    val runSpike: RunSpike? = null,
    /** The easy days after a fever ([after]). */
    val recovering: Boolean = false
) {
    /** The same day inside the recovery block after a race: the suggestion is what [day] of it leaves. Null changes nothing. */
    fun inRecovery(day: RecoveryDay?): TodayInsights = if (day == null) {
        this
    } else {
        copy(nextWorkout = day.leaves(nextWorkout), suggestedWorkout = day.leaves(suggestedWorkout))
    }

    /**
     * The same day after a check-in of [illness], in [phase] of its hold: readiness knows of it, and a suggestion it
     * rules out is eased or gone.
     */
    fun after(illness: IllnessKind, phase: CheckInPhase? = null): TodayInsights {
        // After a fever's rest days come easy ones; "rest until you are better" would no longer be true.
        val recovering = illness == IllnessKind.SYSTEMIC && phase == CheckInPhase.EASY
        return copy(
            nextWorkout = nextWorkout?.let { illness.suggestionInHold(it, phase) },
            suggestedWorkout = suggestedWorkout?.let { illness.suggestionInHold(it, phase) },
            readinessInput = readinessInput.copy(illness = if (recovering) IllnessKind.ABOVE_NECK else illness),
            recovering = recovering
        )
    }
}

/** The resting-HR trend for the Fitness chart (RACE-024), shared with iOS (core:shared, IOS-044). */
typealias RestingHrInsights = org.stride.core.shared.fitness.RestingHrInsights

/** One week's intensity split, shared with iOS (core:shared, IOS-044). */
typealias WeeklyZones = org.stride.core.shared.fitness.WeeklyZones

/** One race estimate (PLAN-065), shared with iOS (core:shared, IOS-045). */
typealias RacePrediction = org.stride.core.shared.fitness.FitnessRacePrediction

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
            combine(clock.dates(), db.selfReportDao().observeLatest()) { _, _ -> }
        ) { _, _, _, _, _ -> }
        settledRecompute(triggers, SETTLE_MS) { today(db) }
    }.flowOn(dispatcher)

    fun observeFitness(): Flow<FitnessInsights> = holder.current.flatMapLatest { db ->
        // Room re-emits on every write to the table, so the latest-wellness query also catches backfilled days.
        // Race verdicts, typed-in time trials and race conditions, and the plan (goal, checkpoints) feed the VDOT history
        // and predictions (PLAN-065).
        val triggers = combine(
            db.metricsDao().observeLatestDailyLoad(),
            db.wellnessDao().observeLatest(),
            prefs.settings,
            db.observeRaceEdits(),
            plans.plan
        ) { _, _, _, _, _ -> }
        settledRecompute(triggers, SETTLE_MS) { fitness(db) }
    }.flowOn(dispatcher)

    /**
     * The Progress hub (NAV-020): the metric tiles over the stored rows, recomputed like [observeFitness] (daily
     * loads, wellness incl. HRV and sleep, settings, race verdicts, the plan) and when the local date changes, and
     * against the demo database when demo mode is on ([DatabaseHolder.current]).
     */
    fun observeMetrics(): Flow<ProgressMetrics> = holder.current.flatMapLatest { db ->
        val rows = combine(
            db.metricsDao().observeLatestDailyLoad(),
            db.wellnessDao().observeLatest(),
            prefs.settings,
            db.observeRaceEdits(),
            plans.plan
        ) { _, _, _, _, _ -> }
        val triggers = combine(rows, clock.dates()) { _, _ -> }
        settledRecompute(triggers, SETTLE_MS) { metrics(db) }
    }.flowOn(dispatcher)

    /**
     * The metric tiles for [db]'s rows as of today: core:shared's [MetricTilesSession] (as on iOS). The intensity split
     * reads each run's stored split, one small row per run (NAV-005); only runs whose split is not stored yet (rows
     * from before database v6, until the next recompute) have their streams read, one at a time.
     */
    suspend fun metrics(db: StrideDatabase = holder.db): ProgressMetrics = withContext(dispatcher) {
        val loads = db.metricsDao().allDailyLoads().map { it.toModel() }
        val request = MetricTilesRequest(
            activities = db.activityDao().allChronological().map { it.toModel() },
            profile = prefs.current().profile,
            dailyLoads = loads,
            wellness = db.wellnessDao().all().map { it.toModel() },
            today = clock.today().toString(),
            zone = clock.zone().id,
            raceResults = db.raceDao().allResults().map { it.toStored() },
            raceOverrides = db.raceDao().allOverrides().map { it.toVerdictRow() },
            intensity = db.metricsDao().allIntensity().map { ActivityIntensity(it.activityId, it.easySec, it.moderateSec, it.hardSec) },
            vdotInputs = db.vdotUserInputs()
        )
        val session = MetricTilesSession(request, plans.plan.first())
        session.streamIds.forEach { id -> db.streamDao().get(id)?.toModel()?.let(session::addStreams) }
        ProgressMetrics(session, session.tiles(), hasDailyLoads = loads.isNotEmpty(), streamsLoaded = session.streamIds.size)
    }

    /** One metric's page over [range], computed off the main thread. */
    suspend fun metricDetail(metrics: ProgressMetrics, id: MetricId, range: MetricRange): MetricDetail =
        withContext(dispatcher) { metrics.detail(id, range) }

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
        // Today's form, with the rest days since the last recompute carried forward (#916).
        val latest = series.lastOrNull { it.date <= today.toString() }?.let { row ->
            val p = formOnDay(row.date, row.ctl, row.atl, row.tsb, today.toString())
            if (p.date == row.date) row else DailyLoadPoint(date = p.date, load = 0.0, ctl = p.ctl, atl = p.atl, tsb = p.tsb)
        }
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
        // Fatigue comes from total load; the load ratio that limits running comes from the runs alone.
        val sportLoads = db.sportLoads(clock.zone())
        val load = loadOverview(sportLoads, today.toString())
        val readinessInput = db.recoverySources(today).input(today.toString())
        val suggested = if (recentNewestFirst.isEmpty()) {
            null
        } else {
            val inWeek = weekActivities.associate { a ->
                a.id to a.toScience(if (a.hasStreams) db.streamDao().get(a.id)?.toModel() else null, clock.zone())
            }
            val weekScience = inWeek.values.toList()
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
                    avgHr = a.avgHr,
                    hardSec = inWeek[a.id]?.let { activityZoneSeconds(it, profile).hard }
                )
            }
            val context = CoachContext(
                generatedAt = clock.now().toString(),
                today = today.toString(),
                profile = profile,
                fitness = latest?.let { PmcPoint(it.date, it.ctl, it.atl, it.tsb) },
                acwr = load?.runningRatio,
                weeklyDistribution = if (weekScience.isEmpty()) null else zoneDistribution(weekScience, profile),
                recentActivities = recent
            )
            proposeNextWorkout(context, profile)
        }
        return TodayInsights(
            today = today.toString(),
            form = latest,
            band = latest?.let { formBand(it.tsb) },
            acwr = acwr?.acwr,
            acwrFlag = acwr?.flag,
            thisWeek = volume(weekStart, today),
            lastWeek = volume(weekStart.minusWeeks(1), weekStart.minusDays(1)),
            // Readiness v2 only keeps or eases the suggestion.
            nextWorkout = eased(suggested, readinessInput),
            readiness = ready,
            readinessInput = readinessInput,
            suggestedWorkout = suggested,
            load = load,
            runSpike = runSpike(sportLoads, profile.units, today.toString())
        )
    }

    /**
     * The days from [from] through [to] whose readiness (v2, as Today shows it) was low, from the stored rows as they
     * stand (the recovery block after a race holds those days). At most a recovery block long, so a query per day is fine.
     */
    suspend fun lowReadinessDays(from: LocalDate, to: LocalDate): List<String> = withContext(dispatcher) {
        val db = holder.db
        generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }.toList().filter { day ->
            RecoveryReadiness.day(db.recoverySources(day), day.toString()).level == ReadinessLevel.LOW
        }.map { it.toString() }
    }

    private fun loadOverview(loads: List<SportLoad>, today: String): LoadOverview? =
        loads.takeIf { it.isNotEmpty() }?.let { loadOverview(splitLoads(it), today) }

    private fun eased(suggested: WorkoutSuggestion?, input: ReadinessV2Input): WorkoutSuggestion? =
        suggested?.let { easeWorkout(it, readinessV2(input)) }

    private fun runSpike(loads: List<SportLoad>, units: Units, today: String): RunSpike? =
        recentRunSpike(loads.filter { it.sportType in RUNNING_LOAD_SPORTS }.map { RunDistance(it.date, it.distanceM) }, today, units)

    /** Garmin resting HR over the 37-day readiness window ending today, with its trend; null without readings. */
    private suspend fun restingHr(db: StrideDatabase, today: LocalDate): RestingHrInsights? {
        val asOf = today.toString()
        val from = restingHrWindowStart(today.toKotlinLocalDate()).toString()
        val days = db.wellnessDao().restingHrBetween(from, asOf).mapNotNull { e ->
            e.restingHr?.let { WellnessDay(date = e.date, restingHr = it.toDouble()) }
        }
        return restingHrInsights(days, today.toKotlinLocalDate())
    }

    suspend fun fitness(db: StrideDatabase = holder.db): FitnessInsights {
        val today = clock.today()
        val pmc = db.metricsDao().allDailyLoads().map { it.toModel() }
        val activities = db.activityDao().allChronological().map { it.toModel() }
        val metrics = db.metricsDao().allActivityMetrics().associateBy { it.activityId }
        val profile: AthleteProfile = recomputer.resolvedProfile()
        // The weekly split, calendar, streaks, zones and ramp are core:shared's, as on iOS (IOS-044). The calendar and
        // streaks read the durable daily series (not raw activities), which outlives any activity pruning.
        val kToday = today.toKotlinLocalDate()
        val kZone = clock.zone().toKotlinTimeZone()
        val zoneStreams = zoneRunIds(activities, kToday, kZone).associateWith { db.streamDao().get(it)?.toModel() }
        val weeklyZones = weeklyZones(activities, zoneStreams::get, profile, kToday, kZone)
        val science = activities.map { it.toScience(null, clock.zone()) }
        val vdot = vdotInsights(db, science, profile, today.toString())
        return FitnessInsights(
            pmc = pmc,
            weeklyZones = weeklyZones,
            currentVdot = vdot.currentVdot,
            predictions = vdot.predictions,
            hrZones = fitnessHrZones(profile),
            paceZones = fitnessPaceZones(profile),
            rampRatePerWeek = fitnessRampRate(pmc),
            restingHr = restingHr(db, today),
            calendar = fitnessCalendar(pmc, kToday),
            streaks = fitnessStreaks(pmc, kToday),
            vdotHistory = vdot.history
        )
    }

    /**
     * PLAN-065: the resolver's current VDOT, the fused race predictions and the VDOT history, from the resolved race
     * results (the user's verdicts win), the profile, the training estimate and the plan's goal and checkpoints. The
     * numbers are core:shared's `fitnessVdot`, which the iOS Fitness screen calls too (IOS-045).
     */
    private suspend fun vdotInsights(
        db: StrideDatabase,
        activities: List<ScienceActivity>,
        profile: AthleteProfile,
        asOf: String
    ): FitnessVdot = fitnessVdot(
        activities = activities,
        profile = profile,
        races = resolve(db.raceDao().allResults(), db.raceDao().allOverrides()),
        plan = plans.plan.first(),
        profileGoal = prefs.current().profile.raceGoal,
        asOf = asOf,
        user = db.vdotUserInputs()
    )

    /**
     * The current VDOT with where it came from, over the inputs [fitness], the metric tiles and the plan resolve:
     * races with their conditions, typed-in time trials, the profile, recent training and the days without it.
     */
    suspend fun currentVdot(): VdotResolution = withContext(dispatcher) {
        val db = holder.db
        val sources = vdotSources(
            activities = db.activityDao().allChronological().map { it.toModel().toScience(null, clock.zone()) },
            profile = recomputer.resolvedProfile(),
            races = resolve(db.raceDao().allResults(), db.raceDao().allOverrides()),
            plan = null,
            profileGoal = null,
            asOf = clock.today().toString(),
            user = db.vdotUserInputs()
        )
        resolveCurrentVdot(sources.inputs)
    }

    companion object {
        private const val RECENT_COUNT = 14
        private const val WEEK_SEC = 7L * 24 * 3600

        /** Heatmap width on the phone (core:shared, shared with iOS). */
        const val CALENDAR_WEEKS = org.stride.core.shared.fitness.CALENDAR_WEEKS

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
