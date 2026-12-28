package org.stride.core.data.insights

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext
import kotlinx.datetime.toKotlinLocalDate
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.readiness.sportLoads
import org.stride.core.data.repository.RunReviewRepository
import org.stride.core.data.repository.toModel
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.localDate
import org.stride.core.database.toModel
import org.stride.core.datastore.UserPreferences
import org.stride.core.science.calendar.CalendarHeatmap
import org.stride.core.science.plan.RunSpike
import org.stride.core.science.plan.WeeksOnPlan
import org.stride.core.science.pmc.LoadOverview
import org.stride.core.science.pmc.splitLoads
import org.stride.core.science.run.DurabilityTrend
import org.stride.core.shared.fitness.fitnessCalendar
import org.stride.core.shared.load.LOAD_TILE_WEEKS
import org.stride.core.shared.load.RunningLoads
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.metrics.MetricRange
import org.stride.core.shared.metrics.MetricSpark
import org.stride.core.shared.metrics.SeasonPoint
import org.stride.core.shared.metrics.WeekLoadSplit
import org.stride.core.shared.metrics.metricSpark
import org.stride.core.shared.metrics.progressSeason
import org.stride.core.shared.metrics.weeklyLoadSplit
import org.stride.core.shared.runs.durabilityFrom

/** Everything on the Progress hub that is quick to compute. */
data class ProgressOverview(
    val metrics: ProgressMetrics,
    /** About three months of fitness, fatigue and form, oldest first; empty without load. */
    val season: List<SeasonPoint>,
    val sparks: Map<MetricId, MetricSpark>,
    val calendar: CalendarHeatmap?,
    /** The weeks in a row the runner did what the plan asked; null when there is nothing to say. */
    val weeksOnPlan: WeeksOnPlan?,
    val load: LoadOverview?,
    val loadWeeks: List<WeekLoadSplit>
)

/** The running-load page: running beside total load. */
data class RunningLoadInsights(
    /** Null without any load. */
    val overview: LoadOverview?,
    /** 7-day weeks ending today, oldest first. */
    val weeks: List<WeekLoadSplit>,
    /** The biggest single-run jump of the last week; null when there was none. */
    val spike: RunSpike?
)

/**
 * What the Progress hub and its extra pages read on top of [InsightsRepository]. Every number is the engine's; this only
 * loads rows and picks windows. Recomputed when the metrics are, off the main thread.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class ProgressRepository @Inject constructor(
    private val insights: InsightsRepository,
    private val reviews: RunReviewRepository,
    private val planProgress: PlanProgressRepository,
    private val holder: DatabaseHolder,
    private val prefs: UserPreferences,
    private val clock: StrideClock,
    @Dispatcher(StrideDispatchers.Default) private val dispatcher: CoroutineDispatcher
) {
    fun observeOverview(): Flow<ProgressOverview> =
        combine(insights.observeMetrics().mapLatest(::overview), observeWeeksOnPlan()) { o, weeks -> o.copy(weeksOnPlan = weeks) }
            .flowOn(dispatcher)

    /** The weeks in a row the runner did what the plan asked (#1114); null when there is nothing to say. */
    fun observeWeeksOnPlan(): Flow<WeeksOnPlan?> = planProgress.weeksOnPlan

    /** The running-load page for [range]. */
    fun observeRunningLoad(range: Flow<MetricRange>): Flow<RunningLoadInsights> =
        combine(insights.observeMetrics(), range) { m, r -> m.resting to r }.mapLatest { (resting, r) -> runningLoad(r, resting) }
            .flowOn(dispatcher)

    /** How the long runs of the last training block held up. */
    fun observeDurability(): Flow<DurabilityTrend> = insights.observeMetrics().mapLatest {
        val today = clock.today().toString()
        reviews.durabilityTrend(durabilityFrom(today), today)
    }.flowOn(dispatcher)

    /** The Monday of the first stored activity's week; null without activities. The week review goes back no further. */
    fun observeFirstWeek(): Flow<LocalDate?> = insights.observeMetrics().mapLatest {
        holder.db.activityDao().allChronological().firstOrNull()?.toModel()
            ?.let { LocalDate.parse(it.localDate(clock.zone())).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) }
    }.flowOn(dispatcher)

    /** The tile lines of [ids]: the trend where the metric is noisy, with its normal range. */
    suspend fun sparks(metrics: ProgressMetrics, ids: List<MetricId>): Map<MetricId, MetricSpark> = withContext(dispatcher) {
        ids.associateWith { metricSpark(metrics.tile(it), metrics.detail(it, MetricRange.THREE_MONTHS)) }
    }

    private suspend fun overview(metrics: ProgressMetrics): ProgressOverview {
        val today = clock.today()
        val pages = MetricId.entries.associateWith { metrics.detail(it, MetricRange.THREE_MONTHS) }
        val rows = holder.db.metricsDao().allDailyLoads().map { it.toModel() }
        val loads = holder.db.sportLoads(clock.zone())
        val series = splitLoads(loads)
        return ProgressOverview(
            metrics = metrics,
            season = progressSeason(
                fitness = pages.getValue(MetricId.FITNESS),
                fatigue = pages.getValue(MetricId.FATIGUE),
                form = pages.getValue(MetricId.FORM)
            ),
            sparks = metrics.tiles.tiles.associate { it.id to metricSpark(it, pages.getValue(it.id)) },
            calendar = fitnessCalendar(rows, today.toKotlinLocalDate()).takeIf { it.activeDays > 0 },
            weeksOnPlan = null,
            load = RunningLoads.overview(loads, today.toString()),
            loadWeeks = weeklyLoadSplit(series, today.toString(), LOAD_TILE_WEEKS)
        )
    }

    private suspend fun runningLoad(range: MetricRange, resting: Boolean): RunningLoadInsights {
        val today = clock.today().toString()
        val loads = holder.db.sportLoads(clock.zone())
        return RunningLoadInsights(
            overview = RunningLoads.overview(loads, today),
            weeks = weeklyLoadSplit(splitLoads(loads), today, RunningLoads.weeksIn(range, loads, today)),
            spike = RunningLoads.spike(loads, today, prefs.current().unitSystem, resting)
        )
    }
}
