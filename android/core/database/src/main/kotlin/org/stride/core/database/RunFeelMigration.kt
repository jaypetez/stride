package org.stride.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v10 to v11 (Android revamp, lane execution): how a run felt. The table starts empty; no existing table changes. The
 * statement matches the exported 11.json, so a migrated schema equals a fresh install.
 */
val RUN_FEEL_MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        RUN_FEEL_TABLES_SQL.forEach(db::execSQL)
    }
}

/** Kept apart from the version numbers, so the table can move to another version unchanged. */
internal val RUN_FEEL_TABLES_SQL = listOf(
    "CREATE TABLE IF NOT EXISTS `run_feel` (`activity_id` INTEGER NOT NULL, `effort` INTEGER, `note` TEXT, " +
        "`updated_at` TEXT NOT NULL, PRIMARY KEY(`activity_id`))"
)
