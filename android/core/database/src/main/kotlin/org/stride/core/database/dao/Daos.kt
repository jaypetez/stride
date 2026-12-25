package org.stride.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import org.stride.core.database.entity.ActivityEntity
import org.stride.core.database.entity.ActivityIntensityRow
import org.stride.core.database.entity.ActivityMetricsEntity
import org.stride.core.database.entity.BestEffortEntity
import org.stride.core.database.entity.DailyLoadEntity
import org.stride.core.database.entity.DailyWellnessEntity
import org.stride.core.database.entity.LapEntity
import org.stride.core.database.entity.PlanProgressEntity
import org.stride.core.database.entity.PlanProgressOverrideEntity
import org.stride.core.database.entity.RaceConditionsEntity
import org.stride.core.database.entity.RaceOverrideEntity
import org.stride.core.database.entity.RaceResultEntity
import org.stride.core.database.entity.RouteEntity
import org.stride.core.database.entity.RoutePolylineRow
import org.stride.core.database.entity.SelfReportEntity
import org.stride.core.database.entity.StreamEntity
import org.stride.core.database.entity.SyncStateEntity
import org.stride.core.database.entity.TimeTrialEntity

@Dao
interface ActivityDao {
    @Upsert
    suspend fun upsert(activities: List<ActivityEntity>)

    @Query("SELECT * FROM activity ORDER BY start_epoch_sec DESC")
    fun observeAll(): Flow<List<ActivityEntity>>

    @Query("SELECT * FROM activity ORDER BY start_epoch_sec DESC LIMIT :limit OFFSET :offset")
    suspend fun page(limit: Int, offset: Int): List<ActivityEntity>

    @Query("SELECT * FROM activity WHERE id = :id")
    fun observe(id: Long): Flow<ActivityEntity?>

    @Query("SELECT * FROM activity WHERE id = :id")
    suspend fun get(id: Long): ActivityEntity?

    @Query("SELECT * FROM activity WHERE local_date BETWEEN :from AND :to ORDER BY start_epoch_sec DESC")
    fun observeBetween(from: String, to: String): Flow<List<ActivityEntity>>

    @Query("SELECT * FROM activity ORDER BY start_epoch_sec ASC")
    suspend fun allChronological(): List<ActivityEntity>

    /** Activities whose local date is in [from]..[to] (ISO dates), oldest first. */
    @Query("SELECT * FROM activity WHERE local_date BETWEEN :from AND :to ORDER BY start_epoch_sec ASC")
    suspend fun between(from: String, to: String): List<ActivityEntity>

    /** Activities that started at or after [fromEpochSec], oldest first. */
    @Query("SELECT * FROM activity WHERE start_epoch_sec >= :fromEpochSec ORDER BY start_epoch_sec ASC")
    suspend fun startedSince(fromEpochSec: Long): List<ActivityEntity>

    @Query("SELECT id FROM activity WHERE id IN (:ids)")
    suspend fun existingIds(ids: List<Long>): List<Long>

    /** Garmin runs whose FIT file is not imported yet; runs from Health Connect have none to download. */
    @Query("SELECT id FROM activity WHERE has_streams = 0 AND source = 'GARMIN' AND sport IN (:sports) ORDER BY start_epoch_sec DESC")
    suspend fun idsMissingStreams(sports: List<String>): List<Long>

    @Query("UPDATE activity SET has_streams = 1 WHERE id = :id")
    suspend fun markHasStreams(id: Long)

    /** The newest activity from [source] (a `DataSource` name). */
    @Query("SELECT * FROM activity WHERE source = :source ORDER BY start_epoch_sec DESC LIMIT 1")
    suspend fun newestFrom(source: String): ActivityEntity?

    /** Activities from [source] that started in [fromEpochSec]..[toEpochSec], oldest first. */
    @Query(
        "SELECT * FROM activity WHERE source = :source AND start_epoch_sec BETWEEN :fromEpochSec AND :toEpochSec " +
            "ORDER BY start_epoch_sec"
    )
    suspend fun startedBetween(source: String, fromEpochSec: Long, toEpochSec: Long): List<ActivityEntity>

    /** Activities from any source that started in [fromEpochSec]..[toEpochSec], oldest first. */
    @Query("SELECT * FROM activity WHERE start_epoch_sec BETWEEN :fromEpochSec AND :toEpochSec ORDER BY start_epoch_sec")
    suspend fun startedBetween(fromEpochSec: Long, toEpochSec: Long): List<ActivityEntity>

    /** Deletes an activity with its laps, streams, route, metrics, efforts and race result (foreign keys cascade). */
    @Query("DELETE FROM activity WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT COUNT(*) FROM activity")
    suspend fun count(): Int

    @Query("SELECT EXISTS(SELECT 1 FROM activity)")
    fun observeHasAny(): Flow<Boolean>
}

@Dao
interface LapDao {
    @Upsert
    suspend fun upsert(laps: List<LapEntity>)

    @Query("DELETE FROM lap WHERE activity_id = :activityId")
    suspend fun deleteFor(activityId: Long)

    @Transaction
    suspend fun replace(activityId: Long, laps: List<LapEntity>) {
        deleteFor(activityId)
        upsert(laps)
    }

    @Query("SELECT * FROM lap WHERE activity_id = :activityId ORDER BY lap_index")
    fun observe(activityId: Long): Flow<List<LapEntity>>

    @Query("SELECT * FROM lap WHERE activity_id = :activityId ORDER BY lap_index")
    suspend fun get(activityId: Long): List<LapEntity>
}

@Dao
interface StreamDao {
    @Upsert
    suspend fun upsert(stream: StreamEntity)

    @Query("DELETE FROM stream WHERE activity_id = :activityId")
    suspend fun delete(activityId: Long)

    @Query("SELECT * FROM stream WHERE activity_id = :activityId")
    suspend fun get(activityId: Long): StreamEntity?

    @Query("SELECT * FROM stream WHERE activity_id = :activityId")
    fun observe(activityId: Long): Flow<StreamEntity?>
}

/** GPS routes (MAP-010): one row per activity with GPS. */
@Dao
interface RouteDao {
    @Upsert
    suspend fun upsert(route: RouteEntity)

    @Query("DELETE FROM activity_route WHERE activity_id = :activityId")
    suspend fun delete(activityId: Long)

    @Query("SELECT * FROM activity_route WHERE activity_id = :activityId")
    suspend fun get(activityId: Long): RouteEntity?

    @Query("SELECT * FROM activity_route WHERE activity_id = :activityId")
    fun observe(activityId: Long): Flow<RouteEntity?>

    /** Every stored line without its timing columns: the runs-list thumbnails (MAP-012). */
    @Query("SELECT activity_id, polyline FROM activity_route")
    fun observePolylines(): Flow<List<RoutePolylineRow>>
}

@Dao
interface WellnessDao {
    @Upsert
    suspend fun upsert(days: List<DailyWellnessEntity>)

    @Query("DELETE FROM daily_wellness WHERE date = :date")
    suspend fun delete(date: String)

    @Query("SELECT * FROM daily_wellness WHERE date BETWEEN :from AND :to ORDER BY date")
    fun observeBetween(from: String, to: String): Flow<List<DailyWellnessEntity>>

    @Query("SELECT * FROM daily_wellness WHERE date BETWEEN :from AND :to ORDER BY date")
    suspend fun between(from: String, to: String): List<DailyWellnessEntity>

    @Query("SELECT * FROM daily_wellness ORDER BY date DESC LIMIT 1")
    fun observeLatest(): Flow<DailyWellnessEntity?>

    @Query("SELECT * FROM daily_wellness ORDER BY date")
    suspend fun all(): List<DailyWellnessEntity>

    /** Days with a resting HR between [from] and [to] inclusive (the readiness window, RACE-024). */
    @Query("SELECT * FROM daily_wellness WHERE date BETWEEN :from AND :to AND resting_hr IS NOT NULL ORDER BY date")
    suspend fun restingHrBetween(from: String, to: String): List<DailyWellnessEntity>
}

@Dao
interface MetricsDao {
    @Upsert
    suspend fun upsertActivityMetrics(metrics: List<ActivityMetricsEntity>)

    @Query("SELECT * FROM activity_metrics WHERE activity_id = :activityId")
    fun observeActivityMetrics(activityId: Long): Flow<ActivityMetricsEntity?>

    @Query("SELECT * FROM activity_metrics")
    fun observeAllActivityMetrics(): Flow<List<ActivityMetricsEntity>>

    @Query("SELECT * FROM activity_metrics")
    suspend fun allActivityMetrics(): List<ActivityMetricsEntity>

    @Query("SELECT * FROM activity_metrics WHERE activity_id IN (:activityIds)")
    suspend fun activityMetricsFor(activityIds: List<Long>): List<ActivityMetricsEntity>

    /** Each run's stored intensity split, for the Progress hub (NAV-005); rows from before v6 are not filled yet. */
    @Query(
        "SELECT activity_id, easy_sec, moderate_sec, hard_sec FROM activity_metrics " +
            "WHERE easy_sec IS NOT NULL AND moderate_sec IS NOT NULL AND hard_sec IS NOT NULL"
    )
    suspend fun allIntensity(): List<ActivityIntensityRow>

    @Upsert
    suspend fun upsertDailyLoads(days: List<DailyLoadEntity>)

    @Query("DELETE FROM daily_load WHERE date >= :from")
    suspend fun deleteDailyLoadsFrom(from: String)

    @Transaction
    suspend fun replaceDailyLoadsFrom(from: String, days: List<DailyLoadEntity>) {
        deleteDailyLoadsFrom(from)
        upsertDailyLoads(days)
    }

    @Query("SELECT * FROM daily_load WHERE date BETWEEN :from AND :to ORDER BY date")
    fun observeDailyLoads(from: String, to: String): Flow<List<DailyLoadEntity>>

    @Query("SELECT * FROM daily_load ORDER BY date")
    suspend fun allDailyLoads(): List<DailyLoadEntity>

    @Query("SELECT * FROM daily_load ORDER BY date DESC LIMIT 1")
    fun observeLatestDailyLoad(): Flow<DailyLoadEntity?>
}

@Dao
interface SyncStateDao {
    @Upsert
    suspend fun upsert(state: SyncStateEntity)

    @Query("SELECT * FROM sync_state WHERE id = 1")
    suspend fun get(): SyncStateEntity?

    @Query("SELECT * FROM sync_state WHERE id = 1")
    fun observe(): Flow<SyncStateEntity?>
}

/** Race results and the user's overrides (RACE-016). */
@Dao
interface RaceDao {
    @Query("SELECT * FROM race_result ORDER BY start_epoch_sec DESC")
    fun observeResults(): Flow<List<RaceResultEntity>>

    @Query("SELECT * FROM race_result ORDER BY start_epoch_sec ASC")
    suspend fun allResults(): List<RaceResultEntity>

    @Upsert
    suspend fun upsertResults(results: List<RaceResultEntity>)

    @Query("DELETE FROM race_result")
    suspend fun deleteAllResults()

    /** Swaps in a freshly scored set: results no longer worth keeping disappear. */
    @Transaction
    suspend fun replaceResults(results: List<RaceResultEntity>) {
        deleteAllResults()
        upsertResults(results)
    }

    @Query("SELECT * FROM race_override")
    fun observeOverrides(): Flow<List<RaceOverrideEntity>>

    @Query("SELECT * FROM race_override")
    suspend fun allOverrides(): List<RaceOverrideEntity>

    @Upsert
    suspend fun upsertOverride(override: RaceOverrideEntity)

    @Query("DELETE FROM race_override WHERE activity_id = :activityId")
    suspend fun deleteOverride(activityId: Long)

    /** Keeps the user's verdict when another record of the same run replaces [fromId]; one on [toId] itself wins. */
    @Query("UPDATE OR IGNORE race_override SET activity_id = :toId WHERE activity_id = :fromId")
    suspend fun moveOverride(fromId: Long, toId: Long)
}

/** What the athlete typed in for the VDOT resolver: time trials and race conditions. */
@Dao
interface RaceInputDao {
    @Query("SELECT * FROM time_trial ORDER BY date DESC, created_at DESC")
    fun observeTimeTrials(): Flow<List<TimeTrialEntity>>

    @Query("SELECT * FROM time_trial ORDER BY date ASC, id ASC")
    suspend fun allTimeTrials(): List<TimeTrialEntity>

    @Upsert
    suspend fun upsertTimeTrial(trial: TimeTrialEntity)

    @Query("DELETE FROM time_trial WHERE id = :id")
    suspend fun deleteTimeTrial(id: String)

    @Query("SELECT * FROM race_conditions")
    fun observeConditions(): Flow<List<RaceConditionsEntity>>

    @Query("SELECT * FROM race_conditions ORDER BY activity_id ASC")
    suspend fun allConditions(): List<RaceConditionsEntity>

    @Upsert
    suspend fun upsertConditions(conditions: RaceConditionsEntity)

    @Query("DELETE FROM race_conditions WHERE activity_id = :activityId")
    suspend fun deleteConditions(activityId: Long)

    /** Keeps the conditions when another record of the same run replaces [fromId]; those on [toId] itself win. */
    @Query("UPDATE OR IGNORE race_conditions SET activity_id = :toId WHERE activity_id = :fromId")
    suspend fun moveConditions(fromId: Long, toId: Long)
}

/** The PR ledger of per-activity segment efforts (RACE-016). */
@Dao
interface BestEffortDao {
    @Query("SELECT * FROM best_effort")
    fun observeAll(): Flow<List<BestEffortEntity>>

    @Query("SELECT * FROM best_effort")
    suspend fun all(): List<BestEffortEntity>

    @Upsert
    suspend fun upsert(efforts: List<BestEffortEntity>)

    @Query("DELETE FROM best_effort WHERE activity_id IN (:activityIds)")
    suspend fun deleteFor(activityIds: List<Long>)

    /** Replaces the efforts of [activityIds] (an activity that lost its streams loses its efforts). */
    @Transaction
    suspend fun replaceFor(activityIds: List<Long>, efforts: List<BestEffortEntity>) {
        activityIds.chunked(MAX_SQL_ARGS).forEach { deleteFor(it) }
        upsert(efforts)
    }
}

/** Plan progress and the user's overrides (PLAN-062), keyed by plan id. */
@Dao
interface PlanProgressDao {
    @Query("SELECT * FROM plan_progress WHERE plan_id = :planId ORDER BY session_key")
    fun observeEntries(planId: String): Flow<List<PlanProgressEntity>>

    @Query("SELECT * FROM plan_progress WHERE plan_id = :planId ORDER BY session_key")
    suspend fun entries(planId: String): List<PlanProgressEntity>

    @Query("SELECT * FROM plan_progress_override WHERE plan_id = :planId ORDER BY session_key")
    suspend fun overrides(planId: String): List<PlanProgressOverrideEntity>

    @Upsert
    suspend fun upsertEntries(entries: List<PlanProgressEntity>)

    @Upsert
    suspend fun upsertOverrides(overrides: List<PlanProgressOverrideEntity>)

    @Query("DELETE FROM plan_progress WHERE plan_id = :planId")
    suspend fun deleteEntries(planId: String)

    @Query("DELETE FROM plan_progress_override WHERE plan_id = :planId")
    suspend fun deleteOverrides(planId: String)

    /** Swaps in a freshly matched plan's progress and overrides. */
    @Transaction
    suspend fun replace(planId: String, entries: List<PlanProgressEntity>, overrides: List<PlanProgressOverrideEntity>) {
        deleteEntries(planId)
        deleteOverrides(planId)
        upsertEntries(entries)
        upsertOverrides(overrides)
    }

    @Query("DELETE FROM plan_progress WHERE plan_id != :planId")
    suspend fun deleteEntriesExcept(planId: String)

    @Query("DELETE FROM plan_progress_override WHERE plan_id != :planId")
    suspend fun deleteOverridesExcept(planId: String)

    /** Drops every other plan's rows: progress lives and dies with its plan. */
    @Transaction
    suspend fun clearExcept(planId: String) {
        deleteEntriesExcept(planId)
        deleteOverridesExcept(planId)
    }

    @Query("DELETE FROM plan_progress")
    suspend fun deleteAllEntries()

    @Query("DELETE FROM plan_progress_override")
    suspend fun deleteAllOverrides()

    @Transaction
    suspend fun clearAll() {
        deleteAllEntries()
        deleteAllOverrides()
    }
}

/** SQLite's default bound-parameter limit on older Android versions. */
private const val MAX_SQL_ARGS = 900

/** The daily "how do you feel" answers (one row per day). */
@Dao
interface SelfReportDao {
    @Upsert
    suspend fun upsert(report: SelfReportEntity)

    @Query("DELETE FROM self_report WHERE date = :date")
    suspend fun delete(date: String)

    @Query("SELECT * FROM self_report WHERE date = :date")
    fun observe(date: String): Flow<SelfReportEntity?>

    @Query("SELECT * FROM self_report ORDER BY date DESC LIMIT 1")
    fun observeLatest(): Flow<SelfReportEntity?>

    @Query("SELECT * FROM self_report WHERE date BETWEEN :from AND :to ORDER BY date")
    suspend fun between(from: String, to: String): List<SelfReportEntity>

    @Query("SELECT * FROM self_report ORDER BY date")
    suspend fun all(): List<SelfReportEntity>
}
