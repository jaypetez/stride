package org.stride.core.data.repository

import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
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
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.plan.StoredPlan
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.toModel
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.Activity
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.plan.ExecutionReport
import org.stride.core.science.run.DURABILITY_MIN_SEC
import org.stride.core.science.run.DurabilityRun
import org.stride.core.science.run.DurabilityTrend
import org.stride.core.science.run.durabilityTrend
import org.stride.core.shared.metrics.localDate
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
class RunReviewRepository @Inject constructor(
    private val activities: ActivityRepository,
    private val races: RaceRepository,
    private val feels: RunFeelRepository,
    private val plans: PlanRepository,
    private val progress: PlanProgressRepository,
    private val holder: DatabaseHolder,
    private val prefs: UserPreferences,
    private val clock: StrideClock,
    @Dispatcher(StrideDispatchers.Default) private val dispatcher: CoroutineDispatcher
) {
    private class SavedPlan(val stored: StoredPlan?, val progress: PlanProgress?)

    private val savedPlan: Flow<SavedPlan> = combine(plans.stored, progress.progress, ::SavedPlan)

    private fun zone(): TimeZone = TimeZone.of(clock.zone().id)

    /** The run page for [activityId]; null when there is no such activity. */
    fun observeRunDetail(activityId: Long): Flow<RunDetailModel?> = combine(
        activities.observeDetail(activityId),
        savedPlan,
        feels.observe(activityId),
        prefs.settings
    ) { detail, saved, feel, settings ->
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
                    feel = feel
                ),
                settings.unitSystem
            )
        }
    }.flowOn(dispatcher)

    /** The run the planned session [sessionKey] (`<date>.<index>`) was done as; null when none was matched. */
    fun observeRunOf(sessionKey: String): Flow<Long?> = progress.progress.map { RunPlanLinks.runOf(sessionKey, it) }

    /** The review of the week starting on [monday]; a week that is not over is reviewed up to today. */
    fun observeWeekReview(monday: LocalDate): Flow<WeekReviewModel> {
        val from = monday.minusDays(REVIEW_NORMAL_DAYS.toLong()).toString()
        val to = monday.plusDays(LAST_DAY).toString()
        return combine(
            activities.observeActivitiesBetween(from, to),
            holder.current.flatMapLatest { it.wellnessDao().observeBetween(from, to) },
            races.observePersonalRecords(),
            savedPlan,
            prefs.settings
        ) { runs, days, records, saved, settings ->
            val rows = WeekReviewRows(
                weekStart = monday.toString(),
                today = clock.today().toString(),
                zone = zone(),
                activities = runs.map { it.activity },
                loads = runs.mapNotNull { r -> r.metrics?.let { r.activity.id to it.load } }.toMap(),
                runningLoads = runs.filter {
                    it.activity.sport.isRun
                }.mapNotNull { r -> r.metrics?.let { r.activity.id to it.load } }.toMap(),
                wellness = days.map { it.toModel() },
                records = records,
                plan = saved.stored?.plan,
                progress = saved.progress,
                adaptation = saved.stored?.adaptation
            )
            rows to settings.unitSystem
        }.mapLatest { (rows, units) -> WeekReviews.build(rows.copy(executions = executions(rows)), units) }.flowOn(dispatcher)
    }

    /** How long runs from [from] to [to] (YYYY-MM-DD, inclusive) held up, and whether that is changing. */
    suspend fun durabilityTrend(from: String, to: String): DurabilityTrend = withContext(dispatcher) {
        val saved = savedPlan.first()
        val runs = holder.db.activityDao().between(from, to).map { it.toModel() }
            .filter { it.sport.isRun && (it.movingTimeSec ?: it.durationSec) >= DURABILITY_MIN_SEC }
            .map { run ->
                val rows = stored(run).copy(plan = saved.stored?.plan, progress = saved.progress)
                DurabilityRun(run.id.toString(), run.localDate(zone()), RunDetails.durability(rows))
            }
        durabilityTrend(runs, from, to)
    }

    /** The execution of the week's matched runs, by session key. */
    private suspend fun executions(rows: WeekReviewRows): Map<String, ExecutionReport> {
        val byId = rows.activities.associateBy { it.id }
        val lastDay = LocalDate.parse(rows.weekStart).plusDays(LAST_DAY).toString()
        return rows.progress?.entries.orEmpty().filter { it.date in rows.weekStart..lastDay }.mapNotNull { entry ->
            val activity = entry.activityId?.toLongOrNull()?.let(byId::get) ?: return@mapNotNull null
            RunDetails.report(stored(activity).copy(plan = rows.plan, progress = rows.progress))?.let { entry.key to it }
        }.toMap()
    }

    private suspend fun stored(activity: Activity) = RunDetailRows(
        activity = activity,
        zone = zone(),
        streams = holder.db.streamDao().get(activity.id)?.toModel(),
        laps = holder.db.lapDao().get(activity.id).map { it.toModel() }
    )

    private companion object {
        const val LAST_DAY = 6L
    }
}
