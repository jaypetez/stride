package org.stride.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** v13 to v14 (RVP-082): the runner's shoes. The three tables start empty; no existing table changes. */
val SHOE_MIGRATION_13_14 = object : Migration(13, 14) {
    override fun migrate(db: SupportSQLiteDatabase) {
        SHOE_TABLES_SQL.forEach(db::execSQL)
    }
}

/** Kept apart from the version numbers, so the tables can move to another version unchanged. */
internal val SHOE_TABLES_SQL = listOf(
    "CREATE TABLE IF NOT EXISTS `shoe` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `start_km` REAL NOT NULL, " +
        "`retire_limit_km` REAL NOT NULL, `for_races` INTEGER NOT NULL, `retired_at` TEXT, `created_at` TEXT NOT NULL, " +
        "PRIMARY KEY(`id`))",
    "CREATE TABLE IF NOT EXISTS `shoe_default` (`from_epoch_sec` INTEGER NOT NULL, `shoe_id` TEXT, PRIMARY KEY(`from_epoch_sec`))",
    "CREATE TABLE IF NOT EXISTS `run_shoe` (`activity_id` INTEGER NOT NULL, `shoe_id` TEXT, PRIMARY KEY(`activity_id`))"
)
