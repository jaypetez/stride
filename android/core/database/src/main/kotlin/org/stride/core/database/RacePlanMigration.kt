package org.stride.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** v11 to v12 (Android revamp, lane ui-race): the runner's race plan. Starts empty; no existing table changes. */
val RACE_PLAN_MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        RACE_PLAN_TABLES_SQL.forEach(db::execSQL)
    }
}

/** Kept apart from the version numbers, so the table can move to another version unchanged. */
internal val RACE_PLAN_TABLES_SQL = listOf(
    "CREATE TABLE IF NOT EXISTS `race_plan` (`race_date` TEXT NOT NULL, `target_sec` REAL, `negative_split` INTEGER NOT NULL, " +
        "`mile_splits` INTEGER, `start_time` TEXT, `temp_c` REAL, `dew_point_c` REAL, `course_name` TEXT, `course` TEXT, " +
        "`splits_ready` INTEGER NOT NULL, `started_at` TEXT, `outcome` TEXT, `recovery_wanted` INTEGER, PRIMARY KEY(`race_date`))"
)
