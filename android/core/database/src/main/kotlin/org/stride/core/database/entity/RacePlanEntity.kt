package org.stride.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * What the runner entered about one race: target, strategy, start time, forecast, course and how it went. Keyed by race
 * date, so the next race starts empty. [course] is `distance,elevation` pairs in metres separated by spaces.
 */
@Entity(tableName = "race_plan")
data class RacePlanEntity(
    @PrimaryKey @ColumnInfo(name = "race_date") val raceDate: String,
    @ColumnInfo(name = "target_sec") val targetSec: Double? = null,
    @ColumnInfo(name = "negative_split") val negativeSplit: Boolean = false,
    @ColumnInfo(name = "mile_splits") val mileSplits: Boolean? = null,
    /** HH:mm. */
    @ColumnInfo(name = "start_time") val startTime: String? = null,
    @ColumnInfo(name = "temp_c") val tempC: Double? = null,
    @ColumnInfo(name = "dew_point_c") val dewPointC: Double? = null,
    @ColumnInfo(name = "course_name") val courseName: String? = null,
    val course: String? = null,
    @ColumnInfo(name = "splits_ready") val splitsReady: Boolean = false,
    @ColumnInfo(name = "started_at") val startedAt: String? = null,
    val outcome: String? = null,
    @ColumnInfo(name = "recovery_wanted") val recoveryWanted: Boolean? = null
)
