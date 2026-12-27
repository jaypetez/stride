package org.stride.core.data.insights

import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate as KotlinLocalDate
import kotlinx.datetime.toKotlinLocalDate
import kotlinx.datetime.toKotlinTimeZone
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.data.metrics.ScienceMetricsRecomputer
import org.stride.core.data.metrics.resolve
import org.stride.core.data.metrics.toScience
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.readiness.recoverySources
import org.stride.core.data.readiness.sportLoads
import org.stride.core.data.repository.observeRaceEdits
import org.stride.core.data.repository.toModel
import org.stride.core.data.repository.vdotUserInputs
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.StrideDatabase
import org.stride.core.database.toModel
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.DailyLoadPoint
import org.stride.core.model.FormBand
import org.stride.core.science.calendar.CalendarHeatmap
import org.stride.core.science.calendar.Streaks
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.Activity as ScienceActivity
import org.stride.core.science.model.AcwrFlag
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.HrZone
import org.stride.core.science.model.PaceZone
import org.stride.core.science.model.Readiness
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.science.model.Units
import org.stride.core.science.model.WellnessDay
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.plan.RecoveryDay
import org.stride.core.science.plan.RunDistance
import org.stride.core.science.plan.RunSpike
import org.stride.core.science.plan.easeWorkout
import org.stride.core.science.plan.recentRunSpike
import org.stride.core.science.pmc.LoadOverview
import org.stride.core.science.pmc.RUNNING_LOAD_SPORTS
import org.stride.core.science.pmc.SportLoad
import org.stride.core.science.pmc.loadOverview
import org.stride.core.science.pmc.splitLoads
import org.stride.core.science.vdot.VdotHistory
import org.stride.core.science.vdot.VdotResolution
import org.stride.core.science.vdot.resolveCurrentVdot
import org.stride.core.science.wellness.ReadinessV2Input
import org.stride.core.science.wellness.readiness
import org.stride.core.science.wellness.readinessV2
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
import org.stride.core.shared.metrics.whileStopped
import org.stride.core.shared.readiness.RecoveryReadiness
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.RECENT_COUNT
import org.stride.core.shared.today.TODAY_WEEK_SEC
import org.stride.core.shared.today.TodayRows
import org.stride.core.shared.today.lastWeekStart
import org.stride.core.shared.today.suggestWorkout
import org.stride.core.shared.today.suggestionInHold
import org.stride.core.shared.today.todayNumbers

/** Form band from TSB (GOAL.md §7); shared with iOS since IOS-051 (core:shared `CoachTrend.kt`). */
fun formBand(tsb: Double): FormBand = org.stride.core.shared.coach.formBand(tsb)

const val FRESH_MIN_TSB = org.stride.core.shared.coach.FRESH_MIN_TSB
const val NEUTRAL_MIN_TSB = org.stride.core.shared.coach.NEUTRAL_MIN_TSB
const val PRODUCTIVE_MIN_TSB = org.stride.core.shared.coach.PRODUCTIVE_MIN_TSB

/** Week-over-week volume, shared with iOS (core:shared, RVP-020). */
typealias WeeklyVolume = org.stride.core.shared.today.TodayVolume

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
    val vdotHistory: VdotHistory? = null,
    /** A check-in stops training ([whileStopped]). */
    val stopped: Boolean = false
) {
    /** The same without anything to run for: no predicted time, no goal and no pace. What was measured stays. */
    internal fun whileStopped(): FitnessInsights =
        copy(predictions = emptyList(), paceZones = emptyList(), vdotHistory = vdotHistory?.whileStopped(), stopped = true)
}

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
    private val adaptation: PlanAdaptation,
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

    /** The Fitness cards; without training paces and race times while a check-in stops training (#1227). */
    fun observeFitness(): Flow<FitnessInsights> =
        combine(storedFitness(), adaptation.hold.map { it.stopped }.distinctUntilChanged()) { all, stopped ->
            if (stopped) all.whileStopped() else all
        }.flowOn(dispatcher)

    private fun storedFitness(): Flow<FitnessInsights> = holder.current.flatMapLatest { db ->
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
    }

    /**
     * The Progress hub (NAV-020): the metric tiles over the stored rows, recomputed like [observeFitness] (daily
     * loads, wellness incl. HRV and sleep, settings, race verdicts, the plan) and when the local date changes, and
     * against the demo database when demo mode is on ([DatabaseHolder.current]). While a check-in stops training the
     * tiles and pages of the training paces and the race estimate say that instead (#1227).
     */
    fun observeMetrics(): Flow<ProgressMetrics> =
        combine(storedMetrics(), adaptation.hold.distinctUntilChangedBy { it.stopped to it.rests }) { all, hold -> all.under(hold) }
            .flowOn(dispatcher)

    private fun storedMetrics(): Flow<ProgressMetrics> = holder.current.flatMapLatest { db ->
        val rows = combine(
            db.metricsDao().observeLatestDailyLoad(),
            db.wellnessDao().observeLatest(),
            prefs.settings,
            db.observeRaceEdits(),
            plans.plan
        ) { _, _, _, _, _ -> }
        val triggers = combine(rows, clock.dates()) { _, _ -> }
        settledRecompute(triggers, SETTLE_MS) { metrics(db) }
    }

    /**
     * The metric tiles for [db]'s rows as of today: core:shared's [MetricTilesSession] (as on iOS). The intensity split
     * reads each run's stored split, one small row per run (NAV-005); only runs whose split is not stored yet (rows
     * from before database v6, until the next recompute) have their streams read, one at a time. The check-ins are not in it.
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
            vdotInputs = db.vdotUserInputs(),
            runsOnlyVolume = true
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

    /**
     * Today's insights: core:shared's [todayNumbers] and [suggestWorkout] over the rows they read, as on iOS, with what
     * only Android shows added: readiness v2 and the total and running loads beside each other.
     */
    suspend fun today(db: StrideDatabase = holder.db): TodayInsights {
        val today = clock.today().toKotlinLocalDate()
        val rows = todayRows(db, today)
        val numbers = todayNumbers(rows)
        // Fatigue comes from total load; the load ratio that limits running comes from the runs alone.
        val sportLoads = db.sportLoads(clock.zone())
        val load = loadOverview(sportLoads, today.toString())
        val readinessInput = db.recoverySources(clock.today()).input(today.toString())
        val suggested = suggestWorkout(rows, numbers.form, load?.runningRatio)
        return TodayInsights(
            today = today.toString(),
            form = numbers.form,
            band = numbers.band,
            acwr = numbers.acwr?.acwr,
            acwrFlag = numbers.acwr?.flag,
            thisWeek = numbers.thisWeek,
            lastWeek = numbers.lastWeek,
            // Readiness v2 only keeps or eases the suggestion.
            nextWorkout = eased(suggested, readinessInput),
            readiness = numbers.readiness,
            readinessInput = readinessInput,
            suggestedWorkout = suggested,
            load = load,
            runSpike = runSpike(sportLoads, rows.profile.units, today.toString())
        )
    }

    /** Only the rows Today needs: the last two calendar weeks, the last seven days and the most recent runs (AUD-036). */
    private suspend fun todayRows(db: StrideDatabase, today: KotlinLocalDate): TodayRows {
        val now = clock.now()
        val week = db.activityDao().startedSince(now.epochSecond - TODAY_WEEK_SEC)
        val twoWeeks = db.activityDao().between(lastWeekStart(today).toString(), today.toString())
        val activities = (twoWeeks + db.activityDao().page(RECENT_COUNT, 0) + week).distinctBy { it.id }.map { it.toModel() }
        val ids = activities.map { it.id }
        val streams = week.map { it.toModel() }.filter { it.hasStreams }.associate { it.id to db.streamDao().get(it.id)?.toModel() }
        return TodayRows(
            activities = activities,
            loads = if (ids.isEmpty()) emptyMap() else db.metricsDao().activityMetricsFor(ids).associate { it.activityId to it.load },
            dailyLoads = db.metricsDao().allDailyLoads().map { it.toModel() },
            restingHr = restingHrDays(db, clock.today()),
            profile = recomputer.resolvedProfile(),
            today = today,
            now = now.toString(),
            zone = clock.zone().toKotlinTimeZone(),
            streams = streams::get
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
    private suspend fun restingHr(db: StrideDatabase, today: LocalDate): RestingHrInsights? =
        restingHrInsights(restingHrDays(db, today), today.toKotlinLocalDate())

    private suspend fun restingHrDays(db: StrideDatabase, today: LocalDate): List<WellnessDay> {
        val from = restingHrWindowStart(today.toKotlinLocalDate()).toString()
        return db.wellnessDao().restingHrBetween(from, today.toString()).mapNotNull { e ->
            e.restingHr?.let { WellnessDay(date = e.date, restingHr = it.toDouble()) }
        }
    }

    /** The Fitness cards from [db]'s rows. The check-ins are not in it: a screen reads [observeFitness]. */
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
