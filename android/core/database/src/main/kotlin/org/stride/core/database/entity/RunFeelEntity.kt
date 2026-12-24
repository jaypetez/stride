package org.stride.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * How a run felt, as the runner entered it. Like [RaceOverrideEntity] it has no foreign key, so it survives a re-sync of
 * the activity; the code that deletes a run for good deletes it too.
 */
@Entity(tableName = "run_feel")
data class RunFeelEntity(
    @PrimaryKey @ColumnInfo(name = "activity_id") val activityId: Long,
    /** 1 (very easy) to 10 (all out). */
    val effort: Int?,
    val note: String?,
    @ColumnInfo(name = "updated_at") val updatedAt: String
)
