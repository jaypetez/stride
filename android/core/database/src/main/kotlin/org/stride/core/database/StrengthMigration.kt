package org.stride.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v11 → v12 (RVP): strength preferences, the log of followed sessions, and sessions Health Connect recorded. All three
 * start empty: strength is off until the athlete sets it up. The statements are the exported 12.json's.
 */
val STRENGTH_MIGRATION_11_12: Migration = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        STRENGTH_MIGRATION_SQL.forEach(db::execSQL)
    }
}

private val STRENGTH_MIGRATION_SQL = listOf(
    "CREATE TABLE IF NOT EXISTS `strength_preferences` (`id` INTEGER NOT NULL, `sessions_per_week` INTEGER NOT NULL, " +
        "`equipment` TEXT NOT NULL, `minutes` INTEGER NOT NULL, `avoid_days` TEXT NOT NULL, `started_on` TEXT, PRIMARY KEY(`id`))",
    "CREATE TABLE IF NOT EXISTS `strength_log` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `date` TEXT NOT NULL, " +
        "`session_id` TEXT NOT NULL, `duration_sec` INTEGER NOT NULL, `completed` INTEGER NOT NULL, `feel` TEXT, " +
        "`logged_at` TEXT NOT NULL)",
    "CREATE INDEX IF NOT EXISTS `index_strength_log_date` ON `strength_log` (`date`)",
    "CREATE TABLE IF NOT EXISTS `strength_recorded` (`record_id` TEXT NOT NULL, `date` TEXT NOT NULL, " +
        "`duration_sec` INTEGER NOT NULL, PRIMARY KEY(`record_id`))",
    "CREATE INDEX IF NOT EXISTS `index_strength_recorded_date` ON `strength_recorded` (`date`)"
)
