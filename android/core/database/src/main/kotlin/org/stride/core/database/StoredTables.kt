package org.stride.core.database

import androidx.room.withTransaction

/**
 * What each table holds, for "Also delete all synced data": [SYNCED] goes, [TYPED] stays, because the user entered it
 * and no sync brings it back. A new table must be added to one of the lists; `DataEraserTablesTest` fails until it is.
 */
object StoredTables {
    /** Read from Garmin or Health Connect, or worked out from it. */
    val SYNCED: List<String> = listOf(
        "activity",
        "lap",
        "stream",
        "activity_route",
        "activity_metrics",
        "daily_wellness",
        "daily_load",
        "sync_state",
        "race_result",
        "best_effort",
        "strength_recorded"
    )

    /**
     * Entered by the user. Those keyed by an activity (how a run felt, its shoe, race verdicts and conditions) have no foreign key,
     * so they attach again when the same run is synced again.
     */
    val TYPED: List<String> = listOf(
        "race_override",
        "race_conditions",
        "time_trial",
        "plan_progress_override",
        "self_report",
        "run_feel",
        "fuel_product",
        "fuel_log",
        "fuel_settings",
        "race_checklist",
        "strength_preferences",
        "strength_log",
        "race_plan",
        "shoe",
        "shoe_default",
        "run_shoe"
    )

    /** Sessions matched to runs (synced) and sessions the user marked (typed), in one table. */
    const val PLAN_PROGRESS = "plan_progress"
}

/** Deletes what was synced and what was computed from it, and keeps everything the user typed ([StoredTables]). */
suspend fun StrideDatabase.clearSyncedTables() = withTransaction {
    val db = openHelper.writableDatabase
    StoredTables.SYNCED.forEach { db.execSQL("DELETE FROM `$it`") }
    // A session the user marked keeps its mark, without the run's numbers.
    db.execSQL("DELETE FROM `${StoredTables.PLAN_PROGRESS}` WHERE overridden = 0")
    db.execSQL(
        "UPDATE `${StoredTables.PLAN_PROGRESS}` SET activity_id = NULL, actual_distance_m = NULL, " +
            "actual_duration_sec = NULL, actual_pace_sec_per_km = NULL"
    )
}
