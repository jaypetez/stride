package org.stride.core.data.plan

import androidx.room.withTransaction
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.data.insights.dates
import org.stride.core.data.metrics.ScienceMetricsRecomputer
import org.stride.core.data.metrics.toScience
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.StrideDatabase
import org.stride.core.database.entity.PlanProgressEntity
import org.stride.core.database.entity.PlanProgressOverrideEntity
import org.stride.core.database.toModel
import org.stride.core.science.model.Activity
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressOverride
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanProgressSummary
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.MATCH_WINDOW_DAYS
import org.stride.core.science.plan.MatchPlanOptions
import org.stride.core.science.plan.StripProgressEntry
import org.stride.core.science.plan.WeeksOnPlan
import org.stride.core.science.plan.markedTooEarly
import org.stride.core.science.plan.matchPlan
import org.stride.core.science.plan.planSessions
import org.stride.core.science.plan.summarizeProgress
import org.stride.core.science.plan.weeksOnPlan
import org.stride.core.science.util.DateKeys

/** Re-matches the saved plan's progress after a sync (PLAN-062). */
fun interface PlanProgressRefresher {
    /** Matches the saved plan against the stored activities and stores the result; null without a plan. */
    suspend fun refresh(): PlanProgressSummary?
}

/** The outcome of [PlanProgressRepository.mark]. */
sealed interface MarkResult {
    data class Marked(val progress: PlanProgress) : MarkResult

    /** No plan is saved. */
    data object NoPlan : MarkResult

    /** The saved plan has no matchable session with that key. */
    data object NotFound : MarkResult

    /** A race can be marked done from its own day on, not before (#1280). */
    data object TooEarly : MarkResult
}

/**
 * What nothing may be held against the plan (#1269): the [days] that are over and on which a check-in, or tired readings, asked
 * for less than the plan, and the [runs] (activity ids) that started on them.
 */
data class NotJudged(val days: Set<String> = emptySet(), val runs: Set<String> = emptySet()) {
    /** Also a run of such a day that the matcher gave to a session of the day before or after. */
    operator fun contains(entry: PlanProgressEntry): Boolean = entry.date in days || entry.activityId in runs
}

/**
 * Plan progress on Android (PLAN-062), the Room twin of web's `plan-progress.json` (PLAN-030): the saved plan's sessions
 * matched to Garmin runs by core:science [matchPlan], plus the user's overrides.
 *
 * - [refresh] runs at the end of every Garmin sync. It is idempotent: the matcher keeps each match's first `matchedAt`,
 *   and nothing is written when the result equals what is stored, so a second identical sync changes nothing.
 * - [mark] records a `done`, `skipped` or `unlink` override and re-matches. Overrides always beat the matcher, also on
 *   later syncs.
 * - Rows are keyed by plan id; [PlanRepository] clears them when the plan is deleted or replaced.
 *
 * Reads, matches and writes are serialised by a mutex, so a sync and a tap never interleave.
 */
@Singleton
class PlanProgressRepository @Inject constructor(
    private val plans: PlanRepository,
    private val holder: DatabaseHolder,
    private val clock: StrideClock,
    private val recomputer: ScienceMetricsRecomputer,
    @Dispatcher(StrideDispatchers.Default) private val dispatcher: CoroutineDispatcher
) : PlanProgressRefresher {
    private val mutex = Mutex()

    /** The saved plan's stored progress (null without a plan); follows the active database and plan. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val progress: Flow<PlanProgress?> = plans.plan.flatMapLatest { plan ->
        if (plan == null) flowOf(null) else holder.current.flatMapLatest { db -> db.stored(plan) }
    }

    /** [progress] with what was really run of it by today's date: what every rule of a check-in reads. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val done: Flow<PlanDone> = plans.plan.flatMapLatest { plan ->
        if (plan == null) {
            flowOf(PlanDone(null, null))
        } else {
            holder.current.flatMapLatest { db ->
                combine(db.stored(plan), db.runsOnRaceDays(plan), clock.dates()) { all, startedOn, _ ->
                    PlanDone(all, all.racesRun(plan, clock.today().toString(), clock.zone(), startedOn))
                }
            }
        }
    }.distinctUntilChanged()

    /**
     * The days not to judge, from the plan's day log, and their runs. What was asked instead is not kept, so nothing may compare
     * those runs with the saved, harder session (#1269).
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val notJudged: Flow<NotJudged> = combine(holder.current, plans.dayLog, clock.dates()) { db, log, today ->
        db to log.excused.filterTo(mutableSetOf()) { it < today.toString() }.toSet()
    }.distinctUntilChanged().flatMapLatest { (db, days) ->
        if (days.isEmpty()) {
            flowOf(NotJudged())
        } else {
            db.activityDao().observeBetween(days.min(), days.max()).map { rows ->
                NotJudged(days, rows.filter { it.localDate in days }.mapTo(mutableSetOf()) { it.id.toString() })
            }
        }
    }.distinctUntilChanged()

    /** [progress] without what is [notJudged]: a run is held against its session only by this. */
    val judged: Flow<PlanProgress?> = combine(progress, notJudged) { all, not -> all?.without(not) }.distinctUntilChanged()

    private fun StrideDatabase.stored(plan: TrainingPlan): Flow<PlanProgress> =
        planProgressDao().observeEntries(plan.id).map { rows ->
            PlanProgress(
                planId = plan.id,
                updatedAt = "",
                entries = rows.map { it.toModel() },
                overrides = planProgressDao().overrides(plan.id).map { it.toModel() }
            )
        }

    /** The local start date of each activity from the plan's first race to its last, by id. */
    private fun StrideDatabase.runsOnRaceDays(plan: TrainingPlan): Flow<Map<String, String>> {
        val races = plan.raceSessions().map { it.date }
        val first = races.minOrNull() ?: return flowOf(emptyMap())
        return activityDao().observeBetween(first, races.max())
            .map { rows -> rows.associate { it.id.toString() to it.localDate } }
            .distinctUntilChanged()
    }

    /**
     * The weeks in a row the runner did what the plan asked, by the engine's [weeksOnPlan]; null when there is nothing to
     * say. Follows the plan, its progress, the kept days, the runs and the date.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val weeksOnPlan: Flow<WeeksOnPlan?> = holder.current.flatMapLatest { db ->
        combine(plans.stored, progress, plans.dayLog, clock.dates()) { plan, done, log, date ->
            val today = date.toString()
            // The demo's runs are all there: it never syncs.
            (if (holder.isDemo) log.copy(syncedOn = today) else log).input(plan, done, today, emptySet()) to log.firstRunDate
        }.flatMapLatest { (input, from) ->
            if (from == null) {
                flowOf(input)
            } else {
                db.activityDao().observeBetween(from, input.asOf).map { runs ->
                    input.copy(runDates = runs.filter { it.toModel().sport.isRun }.mapTo(mutableSetOf()) { it.localDate })
                }
            }
        }.map { weeksOnPlan(it) }
    }.distinctUntilChanged().flowOn(dispatcher)

    override suspend fun refresh(): PlanProgressSummary? = withContext(dispatcher) {
        mutex.withLock {
            val plan = plans.plan.first() ?: return@withLock null
            val stored = rematch(holder.db, plan, extra = null)
            summarizeProgress(plan, stored, clock.nowLocalIso())
        }
    }

    /**
     * Records the user's [action] on session [key] of the saved plan and re-matches. A race marked done too early is refused
     * before anything is written, so an earlier mark stays (#1280).
     */
    suspend fun mark(key: String, action: PlanProgressAction): MarkResult = withContext(dispatcher) {
        mutex.withLock {
            val plan = plans.plan.first() ?: return@withLock MarkResult.NoPlan
            if (planSessions(plan).none { it.key == key }) return@withLock MarkResult.NotFound
            val override = PlanProgressOverride(key = key, action = action, setAt = clock.now().toString())
            if (markedTooEarly(plan, override, clock.nowLocalIso())) return@withLock MarkResult.TooEarly
            MarkResult.Marked(rematch(holder.db, plan, extra = override))
        }
    }

    /** Matches [plan] against its window's activities with the stored overrides (plus [extra]) and stores the result. */
    private suspend fun rematch(db: StrideDatabase, plan: TrainingPlan, extra: PlanProgressOverride?): PlanProgress {
        val dao = db.planProgressDao()
        val storedEntries = dao.entries(plan.id)
        val storedOverrides = dao.overrides(plan.id)
        val prior = PlanProgress(
            planId = plan.id,
            updatedAt = "",
            entries = storedEntries.map { it.toModel() },
            overrides = storedOverrides.map { it.toModel() }
        )
        val overrides = prior.overrides.filter { it.key != extra?.key } + listOfNotNull(extra)
        val asOf = clock.nowLocalIso()
        val progress = matchPlan(
            plan,
            activities(db, plan),
            overrides,
            asOf,
            MatchPlanOptions(profile = recomputer.resolvedProfile(), prior = prior)
        )
        val entries = progress.entries.map { it.toEntity(plan.id) }.sortedBy { it.sessionKey }
        val overrideRows = progress.overrides.map { it.toEntity(plan.id) }
        // Idempotent: an unchanged result (the same sync run twice) writes nothing.
        if (entries != storedEntries || overrideRows != storedOverrides) {
            db.withTransaction { dao.replace(plan.id, entries, overrideRows) }
        }
        return progress
    }

    /** The runs a session of [plan] can be matched to: its dates plus the match window either side, with streams. */
    private suspend fun activities(db: StrideDatabase, plan: TrainingPlan): List<Activity> {
        val dates = planSessions(plan).map { it.date }
        val from = dates.minOrNull() ?: return emptyList()
        val to = dates.max()
        return db.activityDao().between(DateKeys.addDays(from, -MATCH_WINDOW_DAYS), DateKeys.addDays(to, MATCH_WINDOW_DAYS))
            .map { e ->
                val streams = if (e.hasStreams) db.streamDao().get(e.id)?.toModel() else null
                e.toModel().toScience(streams, clock.zone())
            }
    }
}

/** This without what is [not] judged. */
internal fun PlanProgress.without(not: NotJudged): PlanProgress = copy(entries = entries.filterNot { it in not })

/** The slice of plan progress the season strip reads (PLAN-043): completed km per week. */
fun PlanProgress.stripEntries(): List<StripProgressEntry> =
    entries.map { StripProgressEntry(it.date, it.status.name.lowercase(), it.actualDistanceM) }

internal fun PlanProgressEntry.toEntity(planId: String) = PlanProgressEntity(
    planId = planId,
    sessionKey = key,
    date = date,
    sessionIndex = index,
    status = status.name.lowercase(),
    activityId = activityId,
    actualDistanceM = actualDistanceM,
    actualDurationSec = actualDurationSec,
    actualPaceSecPerKm = actualPaceSecPerKm,
    matchedAt = matchedAt,
    overridden = source == PlanProgressSource.USER
)

internal fun PlanProgressEntity.toModel() = PlanProgressEntry(
    key = sessionKey,
    date = date,
    index = sessionIndex,
    status = PlanSessionStatus.valueOf(status.uppercase()),
    activityId = activityId,
    actualDistanceM = actualDistanceM,
    actualDurationSec = actualDurationSec,
    actualPaceSecPerKm = actualPaceSecPerKm,
    matchedAt = matchedAt,
    source = if (overridden) PlanProgressSource.USER else PlanProgressSource.MATCHER
)

internal fun PlanProgressOverride.toEntity(planId: String) =
    PlanProgressOverrideEntity(planId = planId, sessionKey = key, action = action.name.lowercase(), setAt = setAt)

internal fun PlanProgressOverrideEntity.toModel() =
    PlanProgressOverride(key = sessionKey, action = PlanProgressAction.valueOf(action.uppercase()), setAt = setAt)
