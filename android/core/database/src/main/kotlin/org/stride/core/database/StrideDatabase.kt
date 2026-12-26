package org.stride.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import org.stride.core.database.dao.ActivityDao
import org.stride.core.database.dao.BestEffortDao
import org.stride.core.database.dao.FuelDao
import org.stride.core.database.dao.LapDao
import org.stride.core.database.dao.MetricsDao
import org.stride.core.database.dao.PlanProgressDao
import org.stride.core.database.dao.RaceDao
import org.stride.core.database.dao.RaceInputDao
import org.stride.core.database.dao.RacePlanDao
import org.stride.core.database.dao.RouteDao
import org.stride.core.database.dao.RunFeelDao
import org.stride.core.database.dao.SelfReportDao
import org.stride.core.database.dao.ShoeDao
import org.stride.core.database.dao.StreamDao
import org.stride.core.database.dao.StrengthDao
import org.stride.core.database.dao.SyncStateDao
import org.stride.core.database.dao.WellnessDao
import org.stride.core.database.entity.ActivityEntity
import org.stride.core.database.entity.ActivityMetricsEntity
import org.stride.core.database.entity.BestEffortEntity
import org.stride.core.database.entity.DailyLoadEntity
import org.stride.core.database.entity.DailyWellnessEntity
import org.stride.core.database.entity.FuelLogEntity
import org.stride.core.database.entity.FuelProductEntity
import org.stride.core.database.entity.FuelSettingsEntity
import org.stride.core.database.entity.LapEntity
import org.stride.core.database.entity.PlanProgressEntity
import org.stride.core.database.entity.PlanProgressOverrideEntity
import org.stride.core.database.entity.RaceChecklistEntity
import org.stride.core.database.entity.RaceConditionsEntity
import org.stride.core.database.entity.RaceOverrideEntity
import org.stride.core.database.entity.RacePlanEntity
import org.stride.core.database.entity.RaceResultEntity
import org.stride.core.database.entity.RouteEntity
import org.stride.core.database.entity.RunFeelEntity
import org.stride.core.database.entity.RunShoeEntity
import org.stride.core.database.entity.SelfReportEntity
import org.stride.core.database.entity.ShoeDefaultEntity
import org.stride.core.database.entity.ShoeEntity
import org.stride.core.database.entity.StreamEntity
import org.stride.core.database.entity.StrengthLogEntity
import org.stride.core.database.entity.StrengthPreferencesEntity
import org.stride.core.database.entity.StrengthRecordedEntity
import org.stride.core.database.entity.SyncStateEntity
import org.stride.core.database.entity.TimeTrialEntity

@Database(
    entities = [
        ActivityEntity::class,
        LapEntity::class,
        StreamEntity::class,
        DailyWellnessEntity::class,
        ActivityMetricsEntity::class,
        DailyLoadEntity::class,
        SyncStateEntity::class,
        RaceResultEntity::class,
        RaceOverrideEntity::class,
        BestEffortEntity::class,
        PlanProgressEntity::class,
        PlanProgressOverrideEntity::class,
        RouteEntity::class,
        FuelProductEntity::class,
        FuelLogEntity::class,
        FuelSettingsEntity::class,
        RaceChecklistEntity::class,
        SelfReportEntity::class,
        TimeTrialEntity::class,
        RaceConditionsEntity::class,
        RunFeelEntity::class,
        StrengthPreferencesEntity::class,
        StrengthLogEntity::class,
        StrengthRecordedEntity::class,
        RacePlanEntity::class,
        ShoeEntity::class,
        ShoeDefaultEntity::class,
        RunShoeEntity::class
    ],
    version = 14,
    exportSchema = true
)
abstract class StrideDatabase : RoomDatabase() {
    abstract fun activityDao(): ActivityDao

    abstract fun lapDao(): LapDao

    abstract fun streamDao(): StreamDao

    abstract fun wellnessDao(): WellnessDao

    abstract fun metricsDao(): MetricsDao

    abstract fun syncStateDao(): SyncStateDao

    abstract fun raceDao(): RaceDao

    abstract fun bestEffortDao(): BestEffortDao

    abstract fun planProgressDao(): PlanProgressDao

    abstract fun routeDao(): RouteDao

    abstract fun fuelDao(): FuelDao

    abstract fun selfReportDao(): SelfReportDao

    abstract fun raceInputDao(): RaceInputDao

    abstract fun runFeelDao(): RunFeelDao

    abstract fun strengthDao(): StrengthDao

    abstract fun racePlanDao(): RacePlanDao

    abstract fun shoeDao(): ShoeDao

    companion object {
        const val NAME = "stride.db"

        /** Demo mode runs on its own file, deleted when demo mode is exited (MVP-020). */
        const val DEMO_NAME = "stride-demo.db"

        /**
         * v1 → v2 (RACE-010): the source race flag; existing rows are not races.
         * Register every migration in [DatabaseHolder.MIGRATIONS].
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE activity ADD COLUMN is_race_flagged INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * v2 → v3 (RACE-016): race results, the user's race overrides and the PR ledger. All three start
         * empty; the next recompute scores existing runs and fills them.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_2_3_SQL.forEach(db::execSQL)
            }
        }

        /**
         * v3 → v4 (PLAN-062): plan progress and the user's overrides. Both start empty; the next Garmin sync matches
         * the saved plan and fills progress.
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_3_4_SQL.forEach(db::execSQL)
            }
        }

        /**
         * v4 → v5 (MAP-010): GPS routes. The table starts empty: new runs get a route when their FIT file is
         * imported, and runs synced before v5 get one the next time their FIT file is re-synced (their streams are
         * already stored, so a normal sync does not download it again).
         */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_4_5_SQL.forEach(db::execSQL)
            }
        }

        /**
         * v5 → v6 (NAV-005): each run's easy / moderate / hard seconds in `activity_metrics`. Existing rows keep NULL
         * until the next recompute, which engine version 7 makes a full one; until then the hub reads those runs' streams.
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                listOf("easy_sec", "moderate_sec", "hard_sec").forEach { db.execSQL("ALTER TABLE activity_metrics ADD COLUMN `$it` REAL") }
            }
        }

        /** v6 → v7 (INTEG-015): which of a day's wellness values came from Health Connect. Existing rows are all Garmin's. */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE daily_wellness ADD COLUMN `health_connect_fields` TEXT")
            }
        }

        /** v8 → v9 (revamp): the daily "how do you feel" answers readiness v2 reads. The table starts empty. */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `self_report` (`date` TEXT NOT NULL, `energy` INTEGER NOT NULL, " +
                        "`soreness` INTEGER NOT NULL, `stress` INTEGER NOT NULL, `recorded_at` TEXT NOT NULL, PRIMARY KEY(`date`))"
                )
            }
        }

        /** v9 → v10: the athlete's time trials and race conditions, for the VDOT resolver. Both start empty. */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_9_10_SQL.forEach(db::execSQL)
            }
        }

        /** The create statements from the exported 10.json, so a migrated schema matches a fresh install. */
        private val MIGRATION_9_10_SQL = listOf(
            "CREATE TABLE IF NOT EXISTS `time_trial` (`id` TEXT NOT NULL, `date` TEXT NOT NULL, `distance_m` REAL NOT NULL, " +
                "`time_sec` REAL NOT NULL, `altitude_m` REAL, `temp_c` REAL, `dew_point_c` REAL, `created_at` TEXT NOT NULL, " +
                "PRIMARY KEY(`id`))",
            "CREATE TABLE IF NOT EXISTS `race_conditions` (`activity_id` INTEGER NOT NULL, `altitude_m` REAL, `temp_c` REAL, " +
                "`dew_point_c` REAL, `set_at` TEXT NOT NULL, PRIMARY KEY(`activity_id`))"
        )

        /** The create statement from the exported 5.json, so a migrated schema matches a fresh install. */
        private val MIGRATION_4_5_SQL = listOf(
            "CREATE TABLE IF NOT EXISTS `activity_route` (`activity_id` INTEGER NOT NULL, `polyline` TEXT NOT NULL, " +
                "`point_count` INTEGER NOT NULL, `time_sec` BLOB, `distance_m` BLOB, PRIMARY KEY(`activity_id`), " +
                "FOREIGN KEY(`activity_id`) REFERENCES `activity`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
        )

        /** The create statements from the exported 4.json, so a migrated schema matches a fresh install. */
        private val MIGRATION_3_4_SQL = listOf(
            "CREATE TABLE IF NOT EXISTS `plan_progress` (`plan_id` TEXT NOT NULL, `session_key` TEXT NOT NULL, " +
                "`date` TEXT NOT NULL, `session_index` INTEGER NOT NULL, `status` TEXT NOT NULL, `activity_id` TEXT, " +
                "`actual_distance_m` REAL, `actual_duration_sec` REAL, `actual_pace_sec_per_km` REAL, `matched_at` TEXT, " +
                "`overridden` INTEGER NOT NULL, PRIMARY KEY(`plan_id`, `session_key`))",
            "CREATE TABLE IF NOT EXISTS `plan_progress_override` (`plan_id` TEXT NOT NULL, `session_key` TEXT NOT NULL, " +
                "`action` TEXT NOT NULL, `set_at` TEXT NOT NULL, PRIMARY KEY(`plan_id`, `session_key`))"
        )

        /** The create statements from the exported 3.json, so a migrated schema matches a fresh install. */
        private val MIGRATION_2_3_SQL = listOf(
            "CREATE TABLE IF NOT EXISTS `race_result` (`activity_id` INTEGER NOT NULL, `date` TEXT NOT NULL, " +
                "`start_date` TEXT NOT NULL, `start_epoch_sec` INTEGER NOT NULL, `name` TEXT NOT NULL, `sport` TEXT NOT NULL, " +
                "`distance_m` REAL NOT NULL, `moving_time_sec` REAL NOT NULL, `elapsed_time_sec` REAL NOT NULL, " +
                "`vdot` REAL NOT NULL, `score` REAL NOT NULL, `is_race` INTEGER NOT NULL, `reasons` TEXT NOT NULL, " +
                "`detected_at` TEXT NOT NULL, PRIMARY KEY(`activity_id`), FOREIGN KEY(`activity_id`) REFERENCES `activity`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_race_result_start_epoch_sec` ON `race_result` (`start_epoch_sec`)",
            "CREATE TABLE IF NOT EXISTS `race_override` (`activity_id` INTEGER NOT NULL, `verdict` TEXT NOT NULL, " +
                "`set_at` TEXT NOT NULL, PRIMARY KEY(`activity_id`))",
            "CREATE TABLE IF NOT EXISTS `best_effort` (`activity_id` INTEGER NOT NULL, `distance` TEXT NOT NULL, " +
                "`meters` REAL NOT NULL, `time_sec` REAL NOT NULL, `activity_name` TEXT NOT NULL, `date` TEXT NOT NULL, " +
                "`start_date` TEXT NOT NULL, `start_offset_sec` REAL, PRIMARY KEY(`activity_id`, `distance`), " +
                "FOREIGN KEY(`activity_id`) REFERENCES `activity`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_best_effort_distance` ON `best_effort` (`distance`)"
        )
    }
}
