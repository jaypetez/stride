/// The migrations from Room 7 on (IOS-113): the tables a runner fills by hand. The create statements are those of Room's
/// exported schemas, as in ``StoreSchema``; every table starts empty, so no stored row changes.
extension StoreSchema {
    /// Room 6 → 7: which of a day's readings came from Health Connect. Always NULL on iOS, which has no Health Connect
    /// (`source` says when a row is Apple Health's).
    static let version7 = ["ALTER TABLE daily_wellness ADD COLUMN `health_connect_fields` TEXT"]

    /// Room 7 → 8 (fuel and the race-week checklist): the runner's products, what they took on a run, their hourly goal
    /// and their changes to a race's checklist.
    static let version8 = [
        """
        CREATE TABLE IF NOT EXISTS `fuel_product` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `carbs_g` REAL NOT NULL, `created_at` TEXT NOT NULL, PRIMARY KEY(`id`))
        """,
        """
        CREATE TABLE IF NOT EXISTS `fuel_log` (`id` TEXT NOT NULL, `date` TEXT NOT NULL, `duration_min` REAL NOT NULL, `planned_g` REAL NOT NULL, `taken_g` REAL NOT NULL, `comfort` TEXT NOT NULL, `note` TEXT, `activity_id` INTEGER, `session_key` TEXT, `sweat_loss_ml_per_hour` INTEGER, PRIMARY KEY(`id`))
        """,
        """
        CREATE INDEX IF NOT EXISTS `index_fuel_log_date` ON `fuel_log` (`date`)
        """,
        """
        CREATE TABLE IF NOT EXISTS `fuel_settings` (`id` INTEGER NOT NULL, `goal_g_per_hour` REAL, PRIMARY KEY(`id`))
        """,
        """
        CREATE TABLE IF NOT EXISTS `race_checklist` (`race_date` TEXT NOT NULL, `item_id` TEXT NOT NULL, `text` TEXT, `days_before` INTEGER, `hidden` INTEGER NOT NULL, `done_at` TEXT, PRIMARY KEY(`race_date`, `item_id`))
        """,
    ]

    /// Room 8 → 9: a morning's energy, soreness and stress answers.
    static let version9 = [
        """
        CREATE TABLE IF NOT EXISTS `self_report` (`date` TEXT NOT NULL, `energy` INTEGER NOT NULL, `soreness` INTEGER NOT NULL, `stress` INTEGER NOT NULL, `recorded_at` TEXT NOT NULL, PRIMARY KEY(`date`))
        """
    ]

    /// Room 9 → 10: time trials, and the altitude and weather of a race.
    static let version10 = [
        """
        CREATE TABLE IF NOT EXISTS `time_trial` (`id` TEXT NOT NULL, `date` TEXT NOT NULL, `distance_m` REAL NOT NULL, `time_sec` REAL NOT NULL, `altitude_m` REAL, `temp_c` REAL, `dew_point_c` REAL, `created_at` TEXT NOT NULL, PRIMARY KEY(`id`))
        """,
        """
        CREATE TABLE IF NOT EXISTS `race_conditions` (`activity_id` INTEGER NOT NULL, `altitude_m` REAL, `temp_c` REAL, `dew_point_c` REAL, `set_at` TEXT NOT NULL, PRIMARY KEY(`activity_id`))
        """,
    ]

    /// Room 10 → 11: how hard a run felt and the runner's note on it.
    static let version11 = [
        """
        CREATE TABLE IF NOT EXISTS `run_feel` (`activity_id` INTEGER NOT NULL, `effort` INTEGER, `note` TEXT, `updated_at` TEXT NOT NULL, PRIMARY KEY(`activity_id`))
        """
    ]

    /// Room 11 → 12: strength preferences, sessions done, and sessions a watch recorded. `feel` holds `hurt` for a session
    /// that hurt: a pain answer, which never leaves the phone (ADR 0011).
    static let version12 = [
        """
        CREATE TABLE IF NOT EXISTS `strength_preferences` (`id` INTEGER NOT NULL, `sessions_per_week` INTEGER NOT NULL, `equipment` TEXT NOT NULL, `minutes` INTEGER NOT NULL, `avoid_days` TEXT NOT NULL, `started_on` TEXT, PRIMARY KEY(`id`))
        """,
        """
        CREATE TABLE IF NOT EXISTS `strength_log` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `date` TEXT NOT NULL, `session_id` TEXT NOT NULL, `duration_sec` INTEGER NOT NULL, `completed` INTEGER NOT NULL, `feel` TEXT, `logged_at` TEXT NOT NULL)
        """,
        """
        CREATE INDEX IF NOT EXISTS `index_strength_log_date` ON `strength_log` (`date`)
        """,
        """
        CREATE TABLE IF NOT EXISTS `strength_recorded` (`record_id` TEXT NOT NULL, `date` TEXT NOT NULL, `duration_sec` INTEGER NOT NULL, PRIMARY KEY(`record_id`))
        """,
        """
        CREATE INDEX IF NOT EXISTS `index_strength_recorded_date` ON `strength_recorded` (`date`)
        """,
    ]

    /// Room 12 → 13: what the runner enters about a race (pacing, start time, forecast, course, how it went).
    static let version13 = [
        """
        CREATE TABLE IF NOT EXISTS `race_plan` (`race_date` TEXT NOT NULL, `target_sec` REAL, `negative_split` INTEGER NOT NULL, `mile_splits` INTEGER, `start_time` TEXT, `temp_c` REAL, `dew_point_c` REAL, `course_name` TEXT, `course` TEXT, `splits_ready` INTEGER NOT NULL, `started_at` TEXT, `outcome` TEXT, `recovery_wanted` INTEGER, PRIMARY KEY(`race_date`))
        """
    ]

    /// Room 13 → 14: shoes, which are used by default from when, and the shoe of a run.
    static let version14 = [
        """
        CREATE TABLE IF NOT EXISTS `shoe` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `start_km` REAL NOT NULL, `retire_limit_km` REAL NOT NULL, `for_races` INTEGER NOT NULL, `retired_at` TEXT, `created_at` TEXT NOT NULL, PRIMARY KEY(`id`))
        """,
        """
        CREATE TABLE IF NOT EXISTS `shoe_default` (`from_epoch_sec` INTEGER NOT NULL, `shoe_id` TEXT, PRIMARY KEY(`from_epoch_sec`))
        """,
        """
        CREATE TABLE IF NOT EXISTS `run_shoe` (`activity_id` INTEGER NOT NULL, `shoe_id` TEXT, PRIMARY KEY(`activity_id`))
        """,
    ]
}
