package org.stride.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** An activity summary, keyed by the Garmin activity id (upserts are idempotent). */
@Entity(tableName = "activity", indices = [Index("start_epoch_sec"), Index("local_date")])
data class ActivityEntity(
    @PrimaryKey val id: Long,
    val name: String,
    val sport: String,
    @ColumnInfo(name = "start_epoch_sec") val startEpochSec: Long,
    /** ISO local date the activity started on, in its own time zone (for daily load buckets). */
    @ColumnInfo(name = "local_date") val localDate: String,
    @ColumnInfo(name = "time_zone") val timeZone: String?,
    @ColumnInfo(name = "duration_sec") val durationSec: Double,
    @ColumnInfo(name = "moving_time_sec") val movingTimeSec: Double?,
    @ColumnInfo(name = "distance_m") val distanceM: Double,
    @ColumnInfo(name = "elevation_gain_m") val elevationGainM: Double?,
    @ColumnInfo(name = "avg_hr") val avgHr: Double?,
    @ColumnInfo(name = "max_hr") val maxHr: Double?,
    @ColumnInfo(name = "avg_speed_mps") val avgSpeedMps: Double?,
    @ColumnInfo(name = "max_speed_mps") val maxSpeedMps: Double?,
    @ColumnInfo(name = "avg_cadence_spm") val avgCadenceSpm: Double?,
    val calories: Double?,
    val source: String,
    @ColumnInfo(name = "has_streams") val hasStreams: Boolean,
    /** Source race flag (RACE-010); added in schema v2 with a 0 default for existing rows. */
    @ColumnInfo(name = "is_race_flagged", defaultValue = "0") val isRaceFlagged: Boolean = false
)

@Entity(
    tableName = "lap",
    primaryKeys = ["activity_id", "lap_index"],
    foreignKeys = [
        ForeignKey(
            entity = ActivityEntity::class,
            parentColumns = ["id"],
            childColumns = ["activity_id"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class LapEntity(
    @ColumnInfo(name = "activity_id") val activityId: Long,
    @ColumnInfo(name = "lap_index") val index: Int,
    @ColumnInfo(name = "start_offset_sec") val startOffsetSec: Double,
    @ColumnInfo(name = "duration_sec") val durationSec: Double,
    @ColumnInfo(name = "distance_m") val distanceM: Double,
    @ColumnInfo(name = "avg_hr") val avgHr: Double?,
    @ColumnInfo(name = "max_hr") val maxHr: Double?,
    @ColumnInfo(name = "avg_speed_mps") val avgSpeedMps: Double?,
    @ColumnInfo(name = "elevation_gain_m") val elevationGainM: Double?,
    @ColumnInfo(name = "avg_cadence_spm") val avgCadenceSpm: Double?
)

/**
 * Per-sample streams, one row per activity. Each channel is a packed
 * little-endian float32 array ([StreamCodec]); a missing channel is NULL.
 */
@Entity(
    tableName = "stream",
    foreignKeys = [
        ForeignKey(
            entity = ActivityEntity::class,
            parentColumns = ["id"],
            childColumns = ["activity_id"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class StreamEntity(
    @PrimaryKey @ColumnInfo(name = "activity_id") val activityId: Long,
    @ColumnInfo(name = "sample_count") val sampleCount: Int,
    @ColumnInfo(name = "time_sec", typeAffinity = ColumnInfo.BLOB) val timeSec: ByteArray,
    @ColumnInfo(name = "heart_rate", typeAffinity = ColumnInfo.BLOB) val heartRate: ByteArray?,
    @ColumnInfo(name = "speed_mps", typeAffinity = ColumnInfo.BLOB) val speedMps: ByteArray?,
    @ColumnInfo(name = "distance_m", typeAffinity = ColumnInfo.BLOB) val distanceM: ByteArray?,
    @ColumnInfo(name = "altitude_m", typeAffinity = ColumnInfo.BLOB) val altitudeM: ByteArray?,
    @ColumnInfo(name = "cadence_spm", typeAffinity = ColumnInfo.BLOB) val cadenceSpm: ByteArray?
) {
    override fun equals(other: Any?): Boolean =
        other is StreamEntity && activityId == other.activityId && timeSec.contentEquals(other.timeSec)

    override fun hashCode(): Int = activityId.hashCode()
}

/**
 * An activity's simplified GPS route (MAP-010, schema v5), one row per activity with GPS; runs without
 * GPS have no row. The format is portable on purpose (the iOS GRDB store mirrors it, MAP-020):
 * - `polyline`: Google encoded polyline, precision 5, cleaned and simplified by core:science
 *   (`Polyline.routeFromPoints`, at most 500 points).
 * - `point_count`: the number of points `polyline` decodes to.
 * - `time_sec`: per point, seconds since the activity's first record; packed little-endian float32,
 *   exactly like the [StreamEntity] channels ([StreamCodec]); NULL when the route has no timing (the
 *   synthetic demo routes, MAP-004).
 * - `distance_m`: per point, the device's cumulative distance in metres; same packing, NaN where the
 *   record had none; NULL when the FIT file has no distance channel.
 */
@Entity(
    tableName = "activity_route",
    foreignKeys = [
        ForeignKey(
            entity = ActivityEntity::class,
            parentColumns = ["id"],
            childColumns = ["activity_id"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class RouteEntity(
    @PrimaryKey @ColumnInfo(name = "activity_id") val activityId: Long,
    val polyline: String,
    @ColumnInfo(name = "point_count") val pointCount: Int,
    @ColumnInfo(name = "time_sec", typeAffinity = ColumnInfo.BLOB) val timeSec: ByteArray?,
    @ColumnInfo(name = "distance_m", typeAffinity = ColumnInfo.BLOB) val distanceM: ByteArray?
) {
    override fun equals(other: Any?): Boolean = other is RouteEntity &&
        activityId == other.activityId &&
        polyline == other.polyline &&
        pointCount == other.pointCount &&
        timeSec.contentEquals(other.timeSec) &&
        distanceM.contentEquals(other.distanceM)

    override fun hashCode(): Int = 31 * activityId.hashCode() + polyline.hashCode()
}

/** An activity's stored route line only ([RouteEntity] without the timing BLOBs), for the runs-list thumbnails (MAP-012). */
data class RoutePolylineRow(@ColumnInfo(name = "activity_id") val activityId: Long, val polyline: String)

/** One calendar day of wellness data from Garmin, with gaps filled from Health Connect, keyed by ISO date. */
@Entity(tableName = "daily_wellness")
data class DailyWellnessEntity(
    @PrimaryKey val date: String,
    @ColumnInfo(name = "resting_hr") val restingHr: Int?,
    @ColumnInfo(name = "hrv_last_night_ms") val hrvLastNightMs: Double?,
    @ColumnInfo(name = "hrv_weekly_avg_ms") val hrvWeeklyAvgMs: Double?,
    @ColumnInfo(name = "hrv_status") val hrvStatus: String?,
    @ColumnInfo(name = "sleep_sec") val sleepSec: Int?,
    @ColumnInfo(name = "sleep_score") val sleepScore: Int?,
    @ColumnInfo(name = "stress_avg") val stressAvg: Int?,
    @ColumnInfo(name = "body_battery_high") val bodyBatteryHigh: Int?,
    @ColumnInfo(name = "body_battery_low") val bodyBatteryLow: Int?,
    val steps: Int?,
    @ColumnInfo(name = "weight_kg") val weightKg: Double?,
    val source: String,
    /**
     * Which of this day's values came from Health Connect (INTEG-015, schema v7), as a comma-separated list of
     * `resting_hr`, `hrv` and `sleep`; NULL when none did. Garmin's values are never overwritten by Health Connect,
     * and only the listed ones follow its later edits and deletions.
     */
    @ColumnInfo(name = "health_connect_fields") val healthConnectFields: String? = null
)

/** Everything core:science computed for one activity (MVP-012). Screens only read this. */
@Entity(
    tableName = "activity_metrics",
    foreignKeys = [
        ForeignKey(
            entity = ActivityEntity::class,
            parentColumns = ["id"],
            childColumns = ["activity_id"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class ActivityMetricsEntity(
    @PrimaryKey @ColumnInfo(name = "activity_id") val activityId: Long,
    val load: Double,
    /** rtss | trimp | duration — which method produced [load]. */
    @ColumnInfo(name = "load_method") val loadMethod: String,
    @ColumnInfo(name = "ngp_mps") val ngpMps: Double?,
    @ColumnInfo(name = "intensity_factor") val intensityFactor: Double?,
    val trimp: Double?,
    /** Seconds in HR zones 1..5 as a comma-separated list, or NULL without HR. */
    @ColumnInfo(name = "hr_zone_seconds") val hrZoneSeconds: String?,
    @ColumnInfo(name = "efficiency_factor") val efficiencyFactor: Double?,
    @ColumnInfo(name = "decoupling_pct") val decouplingPct: Double?,
    /** VDOT estimated from this effort when it qualifies (runs only). */
    val vdot: Double?,
    @ColumnInfo(name = "engine_version") val engineVersion: Int,
    /** Hash of the anchors used; a change triggers a full recompute. */
    @ColumnInfo(name = "anchors_hash") val anchorsHash: String,
    /**
     * Easy / moderate / hard seconds (`activityZoneSeconds`), read by the Progress hub's intensity split so it loads
     * no streams (NAV-005). NULL on rows from before v6 until the next recompute (engine 7) fills them.
     */
    @ColumnInfo(name = "easy_sec") val easySec: Double? = null,
    @ColumnInfo(name = "moderate_sec") val moderateSec: Double? = null,
    @ColumnInfo(name = "hard_sec") val hardSec: Double? = null
)

/** One run's stored intensity split: the Progress hub's small row per run (NAV-005). */
data class ActivityIntensityRow(
    @ColumnInfo(name = "activity_id") val activityId: Long,
    @ColumnInfo(name = "easy_sec") val easySec: Double,
    @ColumnInfo(name = "moderate_sec") val moderateSec: Double,
    @ColumnInfo(name = "hard_sec") val hardSec: Double
)

/** The daily load series with PMC (CTL/ATL/TSB) and ACWR, rebuilt from the earliest changed date. */
@Entity(tableName = "daily_load")
data class DailyLoadEntity(
    @PrimaryKey val date: String,
    val load: Double,
    val ctl: Double,
    val atl: Double,
    val tsb: Double,
    @ColumnInfo(name = "acute_load") val acuteLoad: Double?,
    @ColumnInfo(name = "chronic_load") val chronicLoad: Double?,
    val acwr: Double?
)

/** Resumable sync bookkeeping (MVP-008). Single row, id = 1. */
@Entity(tableName = "sync_state")
data class SyncStateEntity(
    @PrimaryKey val id: Int = 1,
    /** Oldest date the backfill must reach. */
    @ColumnInfo(name = "backfill_target_date") val backfillTargetDate: String?,
    /** Oldest date already fully fetched; the backfill resumes before it. */
    @ColumnInfo(name = "backfill_cursor_date") val backfillCursorDate: String?,
    @ColumnInfo(name = "backfill_complete") val backfillComplete: Boolean,
    @ColumnInfo(name = "last_success_epoch_sec") val lastSuccessEpochSec: Long?
)

/**
 * The race scorer's output for one run (RACE-011/016): races, near-misses (score >= 0.3) and anything the
 * user has overridden. [isRace] is the SCORER's verdict; a [RaceOverrideEntity] always wins over it.
 * Rebuilt from the activities on every recompute.
 */
@Entity(
    tableName = "race_result",
    foreignKeys = [
        ForeignKey(
            entity = ActivityEntity::class,
            parentColumns = ["id"],
            childColumns = ["activity_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("start_epoch_sec")]
)
data class RaceResultEntity(
    @PrimaryKey @ColumnInfo(name = "activity_id") val activityId: Long,
    /** Local calendar day of the start (YYYY-MM-DD). */
    val date: String,
    /** ISO-8601 UTC start. */
    @ColumnInfo(name = "start_date") val startDate: String,
    @ColumnInfo(name = "start_epoch_sec") val startEpochSec: Long,
    val name: String,
    val sport: String,
    @ColumnInfo(name = "distance_m") val distanceM: Double,
    @ColumnInfo(name = "moving_time_sec") val movingTimeSec: Double,
    @ColumnInfo(name = "elapsed_time_sec") val elapsedTimeSec: Double,
    /** Daniels VDOT of the effort; 0 when pace isn't trusted. */
    val vdot: Double,
    /** Scorer confidence, 0..1. */
    val score: Double,
    @ColumnInfo(name = "is_race") val isRace: Boolean,
    /** Human-readable reasons, strongest first, newline-separated. */
    val reasons: String,
    @ColumnInfo(name = "detected_at") val detectedAt: String
)

/**
 * The user's verdict on whether a run was a race: `confirmed` or `rejected`. Kept apart from the scorer's
 * output (no foreign key) so it survives every recompute and re-sync; it always wins.
 */
@Entity(tableName = "race_override")
data class RaceOverrideEntity(
    @PrimaryKey @ColumnInfo(name = "activity_id") val activityId: Long,
    val verdict: String,
    @ColumnInfo(name = "set_at") val setAt: String
)

/**
 * A time trial the athlete typed in (a distance run flat out alone): a source for the VDOT resolver. [id] is made from
 * the date, distance and time, so the same effort is stored once.
 */
@Entity(tableName = "time_trial")
data class TimeTrialEntity(
    @PrimaryKey val id: String,
    /** YYYY-MM-DD. */
    val date: String,
    @ColumnInfo(name = "distance_m") val distanceM: Double,
    @ColumnInfo(name = "time_sec") val timeSec: Double,
    @ColumnInfo(name = "altitude_m") val altitudeM: Double?,
    @ColumnInfo(name = "temp_c") val tempC: Double?,
    @ColumnInfo(name = "dew_point_c") val dewPointC: Double?,
    @ColumnInfo(name = "created_at") val createdAt: String
)

/**
 * The altitude and weather of a race, typed in by the athlete. As [RaceOverrideEntity], it has no foreign key, so it
 * survives every recompute and re-sync.
 */
@Entity(tableName = "race_conditions")
data class RaceConditionsEntity(
    @PrimaryKey @ColumnInfo(name = "activity_id") val activityId: Long,
    @ColumnInfo(name = "altitude_m") val altitudeM: Double?,
    @ColumnInfo(name = "temp_c") val tempC: Double?,
    @ColumnInfo(name = "dew_point_c") val dewPointC: Double?,
    @ColumnInfo(name = "set_at") val setAt: String
)

/**
 * The PR ledger (RACE-013/016): one activity's fastest segment over one standard distance, from its streams.
 * The PR table and its history are a pure fold over these rows plus the resolved race results.
 */
@Entity(
    tableName = "best_effort",
    primaryKeys = ["activity_id", "distance"],
    foreignKeys = [
        ForeignKey(
            entity = ActivityEntity::class,
            parentColumns = ["id"],
            childColumns = ["activity_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("distance")]
)
data class BestEffortEntity(
    @ColumnInfo(name = "activity_id") val activityId: Long,
    /** The PR distance key: 400m, 1k, 1mi, 5k, 10k, half or marathon. */
    val distance: String,
    val meters: Double,
    @ColumnInfo(name = "time_sec") val timeSec: Double,
    @ColumnInfo(name = "activity_name") val activityName: String,
    /** Local calendar day (YYYY-MM-DD). */
    val date: String,
    /** ISO-8601 UTC start of the activity. */
    @ColumnInfo(name = "start_date") val startDate: String,
    @ColumnInfo(name = "start_offset_sec") val startOffsetSec: Double?
)

/**
 * One planned session's progress (PLAN-062): the matcher's verdict, or the user's, for the session `<date>.<index>` of
 * plan [planId]. A pending (future, unmatched) session has no row. Rebuilt from the activities at every Garmin sync by
 * core:science `matchPlan`. There is no foreign key to the activity, so a match outlives its activity row, as on web.
 */
@Entity(tableName = "plan_progress", primaryKeys = ["plan_id", "session_key"])
data class PlanProgressEntity(
    @ColumnInfo(name = "plan_id") val planId: String,
    /** `<date>.<index within the day>`, e.g. `2026-07-06.0`. */
    @ColumnInfo(name = "session_key") val sessionKey: String,
    /** The session's date (YYYY-MM-DD). */
    val date: String,
    @ColumnInfo(name = "session_index") val sessionIndex: Int,
    /** completed | partial | missed | skipped. */
    val status: String,
    /** The matched activity's id, when one fulfils the session. */
    @ColumnInfo(name = "activity_id") val activityId: String?,
    @ColumnInfo(name = "actual_distance_m") val actualDistanceM: Double?,
    @ColumnInfo(name = "actual_duration_sec") val actualDurationSec: Double?,
    @ColumnInfo(name = "actual_pace_sec_per_km") val actualPaceSecPerKm: Double?,
    /** When the activity was first matched to this session (ISO). */
    @ColumnInfo(name = "matched_at") val matchedAt: String?,
    /** True when the user decided the status (a done or skipped override), not the matcher. */
    val overridden: Boolean
)

/**
 * The user's override of one session (PLAN-062): `done`, `skipped` or `unlink`. Kept apart from [PlanProgressEntity] so
 * it survives every re-match and re-sync, and always wins over the matcher. Cleared with its plan.
 */
@Entity(tableName = "plan_progress_override", primaryKeys = ["plan_id", "session_key"])
data class PlanProgressOverrideEntity(
    @ColumnInfo(name = "plan_id") val planId: String,
    @ColumnInfo(name = "session_key") val sessionKey: String,
    val action: String,
    @ColumnInfo(name = "set_at") val setAt: String
)

/**
 * One day's 10-second self-report, each answer 1-5: [energy] (5 = full), [soreness] (5 = very sore) and [stress]
 * (5 = very stressed). It is the user's own answer, so no sync writes or removes it.
 */
@Entity(tableName = "self_report")
data class SelfReportEntity(
    @PrimaryKey val date: String,
    val energy: Int,
    val soreness: Int,
    val stress: Int,
    /** When it was last answered (ISO). */
    @ColumnInfo(name = "recorded_at") val recordedAt: String
)
