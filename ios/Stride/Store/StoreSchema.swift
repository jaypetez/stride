import GRDB

/// The on-device database schema (IOS-024): the same tables, columns, keys and
/// indices as Android's Room database, version 14
/// (`android/core/database/schemas/org.stride.core.database.StrideDatabase/14.json`).
///
/// Each migration is named after the Room version it reaches and runs the
/// create statements from that version's exported schema, so a migrated
/// database matches a fresh one and both match Android. `StoreSchemaTests`
/// compares every version with the exported JSON, so the two cannot drift.
///
/// The schema only stores rows. Aggregates (weekly volume, load, CTL/ATL,
/// paces) are computed by the shared engine, never in SQL (ADR 0012).
enum StoreSchema {
    /// The Room schema version these tables mirror.
    static let roomVersion = 14

    /// The migration identifiers, oldest first: `vN` reaches Room version N.
    /// Append, never edit or reorder.
    static let migrationIdentifiers = [
        "v1", "v2", "v3", "v4", "v5", "v6", "v7", "v8", "v9", "v10", "v11", "v12", "v13", "v14",
    ]

    /// iOS-only migrations, run after the Room ones: they change only the
    /// iOS-only tables. Append, never edit or reorder.
    static let iosMigrationIdentifiers = ["ios1"]

    /// Every migration identifier, in the order they run: `ios1` shipped before Room v6, so `v6` runs after it.
    static let allMigrationIdentifiers = [
        "v1", "v2", "v3", "v4", "v5", "ios1", "v6", "v7", "v8", "v9", "v10", "v11", "v12", "v13", "v14",
    ]

    /// Tables only iOS has. Android keeps the saved plan in a DataStore
    /// (`PlanRepository`); iOS keeps it in the same protected database.
    static let iosOnlyTables: Set<String> = ["saved_plan"]

    /// Every migration, oldest first.
    static func migrator() -> DatabaseMigrator {
        var migrator = DatabaseMigrator()
        migrator.registerMigration("v1") { db in try execute(version1, in: db) }
        migrator.registerMigration("v2") { db in try execute(version2, in: db) }
        migrator.registerMigration("v3") { db in try execute(version3, in: db) }
        migrator.registerMigration("v4") { db in try execute(version4, in: db) }
        migrator.registerMigration("v5") { db in try execute(version5, in: db) }
        migrator.registerMigration("ios1") { db in try execute(ios1, in: db) }
        migrator.registerMigration("v6") { db in try execute(version6, in: db) }
        migrator.registerMigration("v7") { db in try execute(version7, in: db) }
        migrator.registerMigration("v8") { db in try execute(version8, in: db) }
        migrator.registerMigration("v9") { db in try execute(version9, in: db) }
        migrator.registerMigration("v10") { db in try execute(version10, in: db) }
        migrator.registerMigration("v11") { db in try execute(version11, in: db) }
        migrator.registerMigration("v12") { db in try execute(version12, in: db) }
        migrator.registerMigration("v13") { db in try execute(version13, in: db) }
        migrator.registerMigration("v14") { db in try execute(version14, in: db) }
        return migrator
    }

    private static func execute(_ statements: [String], in db: Database) throws {
        for statement in statements {
            try db.execute(sql: statement)
        }
    }

    /// Room 1.json: activities, laps, streams, wellness, metrics, daily load, sync state.
    static let version1 = [
        """
        CREATE TABLE IF NOT EXISTS `activity` (`id` INTEGER NOT NULL, `name` TEXT NOT NULL, `sport` TEXT NOT NULL, `start_epoch_sec` INTEGER NOT NULL, `local_date` TEXT NOT NULL, `time_zone` TEXT, `duration_sec` REAL NOT NULL, `moving_time_sec` REAL, `distance_m` REAL NOT NULL, `elevation_gain_m` REAL, `avg_hr` REAL, `max_hr` REAL, `avg_speed_mps` REAL, `max_speed_mps` REAL, `avg_cadence_spm` REAL, `calories` REAL, `source` TEXT NOT NULL, `has_streams` INTEGER NOT NULL, PRIMARY KEY(`id`))
        """,
        """
        CREATE INDEX IF NOT EXISTS `index_activity_start_epoch_sec` ON `activity` (`start_epoch_sec`)
        """,
        """
        CREATE INDEX IF NOT EXISTS `index_activity_local_date` ON `activity` (`local_date`)
        """,
        """
        CREATE TABLE IF NOT EXISTS `lap` (`activity_id` INTEGER NOT NULL, `lap_index` INTEGER NOT NULL, `start_offset_sec` REAL NOT NULL, `duration_sec` REAL NOT NULL, `distance_m` REAL NOT NULL, `avg_hr` REAL, `max_hr` REAL, `avg_speed_mps` REAL, `elevation_gain_m` REAL, `avg_cadence_spm` REAL, PRIMARY KEY(`activity_id`, `lap_index`), FOREIGN KEY(`activity_id`) REFERENCES `activity`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )
        """,
        """
        CREATE TABLE IF NOT EXISTS `stream` (`activity_id` INTEGER NOT NULL, `sample_count` INTEGER NOT NULL, `time_sec` BLOB NOT NULL, `heart_rate` BLOB, `speed_mps` BLOB, `distance_m` BLOB, `altitude_m` BLOB, `cadence_spm` BLOB, PRIMARY KEY(`activity_id`), FOREIGN KEY(`activity_id`) REFERENCES `activity`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )
        """,
        """
        CREATE TABLE IF NOT EXISTS `daily_wellness` (`date` TEXT NOT NULL, `resting_hr` INTEGER, `hrv_last_night_ms` REAL, `hrv_weekly_avg_ms` REAL, `hrv_status` TEXT, `sleep_sec` INTEGER, `sleep_score` INTEGER, `stress_avg` INTEGER, `body_battery_high` INTEGER, `body_battery_low` INTEGER, `steps` INTEGER, `weight_kg` REAL, `source` TEXT NOT NULL, PRIMARY KEY(`date`))
        """,
        """
        CREATE TABLE IF NOT EXISTS `activity_metrics` (`activity_id` INTEGER NOT NULL, `load` REAL NOT NULL, `load_method` TEXT NOT NULL, `ngp_mps` REAL, `intensity_factor` REAL, `trimp` REAL, `hr_zone_seconds` TEXT, `efficiency_factor` REAL, `decoupling_pct` REAL, `vdot` REAL, `engine_version` INTEGER NOT NULL, `anchors_hash` TEXT NOT NULL, PRIMARY KEY(`activity_id`), FOREIGN KEY(`activity_id`) REFERENCES `activity`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )
        """,
        """
        CREATE TABLE IF NOT EXISTS `daily_load` (`date` TEXT NOT NULL, `load` REAL NOT NULL, `ctl` REAL NOT NULL, `atl` REAL NOT NULL, `tsb` REAL NOT NULL, `acute_load` REAL, `chronic_load` REAL, `acwr` REAL, PRIMARY KEY(`date`))
        """,
        """
        CREATE TABLE IF NOT EXISTS `sync_state` (`id` INTEGER NOT NULL, `backfill_target_date` TEXT, `backfill_cursor_date` TEXT, `backfill_complete` INTEGER NOT NULL, `last_success_epoch_sec` INTEGER, PRIMARY KEY(`id`))
        """,
    ]

    /// Room 1 → 2 (RACE-010): the source race flag; existing rows are not races.
    static let version2 = ["ALTER TABLE activity ADD COLUMN is_race_flagged INTEGER NOT NULL DEFAULT 0"]

    /// Room 2 → 3 (RACE-016): race results, race overrides and the PR ledger.
    static let version3 = [
        """
        CREATE TABLE IF NOT EXISTS `race_result` (`activity_id` INTEGER NOT NULL, `date` TEXT NOT NULL, `start_date` TEXT NOT NULL, `start_epoch_sec` INTEGER NOT NULL, `name` TEXT NOT NULL, `sport` TEXT NOT NULL, `distance_m` REAL NOT NULL, `moving_time_sec` REAL NOT NULL, `elapsed_time_sec` REAL NOT NULL, `vdot` REAL NOT NULL, `score` REAL NOT NULL, `is_race` INTEGER NOT NULL, `reasons` TEXT NOT NULL, `detected_at` TEXT NOT NULL, PRIMARY KEY(`activity_id`), FOREIGN KEY(`activity_id`) REFERENCES `activity`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )
        """,
        """
        CREATE INDEX IF NOT EXISTS `index_race_result_start_epoch_sec` ON `race_result` (`start_epoch_sec`)
        """,
        """
        CREATE TABLE IF NOT EXISTS `race_override` (`activity_id` INTEGER NOT NULL, `verdict` TEXT NOT NULL, `set_at` TEXT NOT NULL, PRIMARY KEY(`activity_id`))
        """,
        """
        CREATE TABLE IF NOT EXISTS `best_effort` (`activity_id` INTEGER NOT NULL, `distance` TEXT NOT NULL, `meters` REAL NOT NULL, `time_sec` REAL NOT NULL, `activity_name` TEXT NOT NULL, `date` TEXT NOT NULL, `start_date` TEXT NOT NULL, `start_offset_sec` REAL, PRIMARY KEY(`activity_id`, `distance`), FOREIGN KEY(`activity_id`) REFERENCES `activity`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )
        """,
        """
        CREATE INDEX IF NOT EXISTS `index_best_effort_distance` ON `best_effort` (`distance`)
        """,
    ]

    /// Room 3 → 4 (PLAN-062): plan progress and its overrides. Plus the iOS-only
    /// saved plan: the current revision and the previous one (one level of
    /// undo), each kept as the engine's JSON with its plan id.
    static let version4 = [
        """
        CREATE TABLE IF NOT EXISTS `plan_progress` (`plan_id` TEXT NOT NULL, `session_key` TEXT NOT NULL, `date` TEXT NOT NULL, `session_index` INTEGER NOT NULL, `status` TEXT NOT NULL, `activity_id` TEXT, `actual_distance_m` REAL, `actual_duration_sec` REAL, `actual_pace_sec_per_km` REAL, `matched_at` TEXT, `overridden` INTEGER NOT NULL, PRIMARY KEY(`plan_id`, `session_key`))
        """,
        """
        CREATE TABLE IF NOT EXISTS `plan_progress_override` (`plan_id` TEXT NOT NULL, `session_key` TEXT NOT NULL, `action` TEXT NOT NULL, `set_at` TEXT NOT NULL, PRIMARY KEY(`plan_id`, `session_key`))
        """,
        """
        CREATE TABLE IF NOT EXISTS `saved_plan` (`slot` TEXT NOT NULL, `plan_id` TEXT NOT NULL, `plan_json` TEXT NOT NULL, PRIMARY KEY(`slot`))
        """,
    ]

    /// Room 4 → 5 (MAP-010, MAP-020): GPS routes, one row per activity with GPS. The table starts empty: a run gets
    /// its route when its FIT file is next imported, as on Android.
    static let version5 = [
        """
        CREATE TABLE IF NOT EXISTS `activity_route` (`activity_id` INTEGER NOT NULL, `polyline` TEXT NOT NULL, `point_count` INTEGER NOT NULL, `time_sec` BLOB, `distance_m` BLOB, PRIMARY KEY(`activity_id`), FOREIGN KEY(`activity_id`) REFERENCES `activity`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )
        """
    ]

    /// iOS 1 (IOS-047): the state the adaptation loop keeps with each saved plan revision (the guardrail context it
    /// passed and the loop's log), as the engine's JSON. Android keeps the same in its `StoredPlan`.
    static let ios1 = ["ALTER TABLE saved_plan ADD COLUMN state_json TEXT"]

    /// Room 6.json (NAV-005): each run's easy / moderate / hard seconds in `activity_metrics`, which the Progress hub
    /// reads instead of streams. Existing rows keep NULL until the next recompute (engine version 7) fills them.
    static let version6 = [
        "ALTER TABLE activity_metrics ADD COLUMN `easy_sec` REAL",
        "ALTER TABLE activity_metrics ADD COLUMN `moderate_sec` REAL",
        "ALTER TABLE activity_metrics ADD COLUMN `hard_sec` REAL",
    ]
}
