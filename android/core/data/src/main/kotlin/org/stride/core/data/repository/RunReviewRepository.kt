package org.stride.core.data.repository

import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.data.insights.dates
import org.stride.core.data.metrics.toScience
import org.stride.core.data.plan.NotJudged
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanDone
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.plan.StoredPlan
import org.stride.core.data.plan.over
import org.stride.core.data.plan.without
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.toModel
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.Activity
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.plan.ExecutionReport
import org.stride.core.science.pmc.RUNNING_LOAD_SPORTS
import org.stride.core.science.run.DURABILITY_MIN_SEC
import org.stride.core.science.run.DurabilityRun
import org.stride.core.science.run.DurabilityTrend
import org.stride.core.science.run.RunConditions
import org.stride.core.science.run.durabilityTrend
import org.stride.core.shared.metrics.localDate
import org.stride.core.shared.plan.HeldPlan
import org.stride.core.shared.review.REVIEW_NORMAL_DAYS
import org.stride.core.shared.review.WeekReviewModel
import org.stride.core.shared.review.WeekReviewRows
import org.stride.core.shared.review.WeekReviews
import org.stride.core.shared.runs.RunDetailModel
import org.stride.core.shared.runs.RunDetailRows
import org.stride.core.shared.runs.RunDetails
import org.stride.core.shared.runs.RunPlanLinks

/**
 * The run page's model, the week review and the durability trend over the stored rows. Read-only: it changes no plan,
 * progress, load or fitness number.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
@Suppress("LongParameterList") // everything a run and a week are reviewed from
class RunReviewRepository @Inject constructor(
    private val activities: ActivityRepository,
    private val races: RaceRepository,
    private val feels: RunFeelRepository,
    private val plans: PlanRepository,
    private val progress: PlanProgressRepository,
    private val adaptation: PlanAdaptation,
    private val holder: DatabaseHolder,
    private val prefs: UserPreferences,
    private val clock: StrideClock,
    @Dispatcher(StrideDispatchers.Default) private val dispatcher: CoroutineDispatcher
) {
    /** The plan with its progress, and the weather recorded for runs, by activity id. */
    private class Saved(
        val stored: StoredPlan?,
        val done: PlanDone,
        val weather: Map<Long, RunConditions>,
        not: NotJudged
    ) {
        /** Without the past days a check-in held or eased, and their runs: none is held against a harder saved session (#1269). */
        val progress: PlanProgress? = done.all?.without(not)

        /** The days whose sessions the week review leaves out: those, and the day of a session that one of their runs was given to. */
        val notJudged: Set<String> = not.days + done.all?.entries.orEmpty().filter { it in not }.map { it.date }
    }

    private val weather: Flow<Map<Long, RunConditions>> = holder.current.flatMapLatest { it.raceInputDao().observeConditions() }
        .map { rows -> rows.mapNotNull { row -> row.toConditions().weather()?.let { row.activityId to it } }.toMap() }

    private val savedRows: Flow<Saved> = combine(plans.stored, progress.done, weather, progress.notJudged, ::Saved)

    /** The [saved] rows with the [plan] as the check-ins leave it, and whether they rest today, with or without a plan. */
    private class Held(val saved: Saved, val plan: HeldPlan?, val rests: Boolean)

    /** From today on, again at each answer and each new day. */
    private val heldRows: Flow<Held> = combine(savedRows, adaptation.held, clock.dates()) { saved, (hold, view), today ->
        Held(saved, saved.stored?.plan?.let { hold.over(it, saved.done.ran, today.toString(), view) }, hold.rests)
    }

    private val rests: Flow<Boolean> = adaptation.hold.map { it.rests }.distinctUntilChanged()

    private fun zone(): TimeZone = TimeZone.of(clock.zone().id)

    /** The run page for [activityId]; null when there is no such activity. */
    fun observeRunDetail(activityId: Long): Flow<RunDetailModel?> = combine(
        activities.observeDetail(activityId),
        savedRows,
        feels.observe(activityId),
        prefs.settings,
        rests
    ) { detail, saved, feel, settings, rests ->
        detail?.let {
            RunDetails.build(
                RunDetailRows(
                    activity = it.activity,
                    zone = zone(),
                    streams = it.streams,
                    laps = it.laps,
                    load = it.metrics?.load,
                    plan = saved.stored?.plan,
                    progress = saved.progress,
                    conditions = saved.weather[activityId],
                    feel = feel,
                    resting = rests
                ),
                settings.unitSystem
            )
        }
    }.flowOn(dispatcher)

    /** The run the planned session [sessionKey] (`<date>.<index>`) was done as; null when none was matched. */
    fun observeRunOf(sessionKey: String): Flow<Long?> = progress.progress.map { RunPlanLinks.runOf(sessionKey, it) }

    /**
     * The review of the week starting on [monday]; a week that is not over is reviewed up to today. What is still to come is
     * what the Plan tab shows: a day a check-in holds never has its saved hard session here.
     */
    fun observeWeekReview(monday: LocalDate): Flow<WeekReviewModel> {
        val from = monday.minusDays(REVIEW_NORMAL_DAYS.toLong()).toString()
        val to = monday.plusDays(LAST_DAY).toString()
        return combine(
            activities.observeActivitiesBetween(from, to),
            holder.current.flatMapLatest { it.wellnessDao().observeBetween(from, to) },
            races.observePersonalRecords(),
            heldRows,
            prefs.settings
        ) { runs, days, records, held, settings ->
            val saved = held.saved
            val rows = WeekReviewRows(
                weekStart = monday.toString(),
                today = clock.today().toString(),
                zone = zone(),
                activities = runs.map { it.activity },
                loads = runs.mapNotNull { r -> r.metrics?.let { r.activity.id to it.load } }.toMap(),
                runningLoads = runs.mapNotNull { r -> r.metrics?.let { r.activity.id to runningLoad(r.activity, it.load) } }.toMap(),
                wellness = days.map { it.toModel() },
                records = records,
                plan = saved.stored?.plan,
                held = held.plan,
                progress = saved.progress,
                adaptation = saved.stored?.adaptation,
                resting = held.rests,
                notJudged = saved.notJudged
            )
            Triple(rows, saved.weather, settings.unitSystem)
        }.mapLatest { (rows, weather, units) ->
            WeekReviews.build(rows.copy(executions = executions(rows, weather)), units)
        }.flowOn(dispatcher)
    }

    /** How long runs from [from] to [to] (YYYY-MM-DD, inclusive) held up, and whether that is changing. */
    suspend fun durabilityTrend(from: String, to: String): DurabilityTrend = withContext(dispatcher) {
        val saved = savedRows.first()
        val runs = holder.db.activityDao().between(from, to).map { it.toModel() }
            .filter { it.sport.isRun && (it.movingTimeSec ?: it.durationSec) >= DURABILITY_MIN_SEC }
            .map { run ->
                val rows = stored(run, saved.weather).copy(plan = saved.stored?.plan, progress = saved.progress)
                DurabilityRun(run.id.toString(), run.localDate(zone()), RunDetails.durability(rows))
            }
        durabilityTrend(runs, from, to)
    }

    /** The execution of the week's matched runs, by session key. */
    private suspend fun executions(rows: WeekReviewRows, weather: Map<Long, RunConditions>): Map<String, ExecutionReport> {
        val byId = rows.activities.associateBy { it.id }
        val lastDay = LocalDate.parse(rows.weekStart).plusDays(LAST_DAY).toString()
        return rows.progress?.entries.orEmpty().filter { it.date in rows.weekStart..lastDay }.mapNotNull { entry ->
            val activity = entry.activityId?.toLongOrNull()?.let(byId::get) ?: return@mapNotNull null
            val run = stored(activity, weather).copy(plan = rows.plan, progress = rows.progress, resting = rows.resting)
            RunDetails.report(run)?.let { entry.key to it }
        }.toMap()
    }

    private suspend fun stored(activity: Activity, weather: Map<Long, RunConditions>) = RunDetailRows(
        activity = activity,
        zone = zone(),
        streams = holder.db.streamDao().get(activity.id)?.toModel(),
        laps = holder.db.lapDao().get(activity.id).map { it.toModel() },
        conditions = weather[activity.id]
    )

    /** What of [load] counts as running load: all of a run's, none of any other sport's. */
    private fun runningLoad(activity: Activity, load: Double): Double =
        if (activity.sport.toScience() in RUNNING_LOAD_SPORTS) load else 0.0

    private companion object {
        const val LAST_DAY = 6L
    }
}
