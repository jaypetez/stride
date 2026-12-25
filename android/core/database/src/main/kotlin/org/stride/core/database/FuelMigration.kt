package org.stride.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v7 to v8 (Android revamp, lane fuel): fuel products, the practice log, the chosen race rate and race checklists. All
 * four start empty; no existing table changes. The statements match the exported 8.json, so a migrated schema equals a
 * fresh install.
 */
val FUEL_MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        FUEL_TABLES_SQL.forEach(db::execSQL)
    }
}

/** Kept apart from the version numbers, so the tables can move to another version unchanged. */
internal val FUEL_TABLES_SQL = listOf(
    "CREATE TABLE IF NOT EXISTS `fuel_product` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `carbs_g` REAL NOT NULL, " +
        "`created_at` TEXT NOT NULL, PRIMARY KEY(`id`))",
    "CREATE TABLE IF NOT EXISTS `fuel_log` (`id` TEXT NOT NULL, `date` TEXT NOT NULL, `duration_min` REAL NOT NULL, " +
        "`planned_g` REAL NOT NULL, `taken_g` REAL NOT NULL, `comfort` TEXT NOT NULL, `note` TEXT, `activity_id` INTEGER, " +
        "`session_key` TEXT, `sweat_loss_ml_per_hour` INTEGER, PRIMARY KEY(`id`))",
    "CREATE INDEX IF NOT EXISTS `index_fuel_log_date` ON `fuel_log` (`date`)",
    "CREATE TABLE IF NOT EXISTS `fuel_settings` (`id` INTEGER NOT NULL, `goal_g_per_hour` REAL, PRIMARY KEY(`id`))",
    "CREATE TABLE IF NOT EXISTS `race_checklist` (`race_date` TEXT NOT NULL, `item_id` TEXT NOT NULL, `text` TEXT, " +
        "`days_before` INTEGER, `hidden` INTEGER NOT NULL, `done_at` TEXT, PRIMARY KEY(`race_date`, `item_id`))"
)
