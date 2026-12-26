package org.stride.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/** One pair of the runner's shoes, entered by hand (RVP-082). Its distance is counted from the runs, never stored. */
@Entity(tableName = "shoe")
data class ShoeEntity(
    @PrimaryKey val id: String,
    val name: String,
    /** What it had run before it was added, km. */
    @ColumnInfo(name = "start_km") val startKm: Double,
    @ColumnInfo(name = "retire_limit_km") val retireLimitKm: Double,
    /** Kept for races, so race week shows how far it has gone. */
    @ColumnInfo(name = "for_races") val forRaces: Boolean,
    /** When it was retired (ISO); null while in use. */
    @ColumnInfo(name = "retired_at") val retiredAt: String?,
    @ColumnInfo(name = "created_at") val createdAt: String
)

/** A change of the default shoe: from [fromEpochSec] on, runs without a pick are in [shoeId]; null is in no shoe. */
@Entity(tableName = "shoe_default")
data class ShoeDefaultEntity(
    @PrimaryKey @ColumnInfo(name = "from_epoch_sec") val fromEpochSec: Long,
    @ColumnInfo(name = "shoe_id") val shoeId: String?
)

/**
 * The shoe the runner picked for one run; a null [shoeId] is none. Like [RunFeelEntity] it has no foreign key, so it
 * survives a re-sync of the activity; the code that deletes a run for good deletes it too.
 */
@Entity(tableName = "run_shoe")
data class RunShoeEntity(
    @PrimaryKey @ColumnInfo(name = "activity_id") val activityId: Long,
    @ColumnInfo(name = "shoe_id") val shoeId: String?
)

/** What the mileage needs of an activity. */
data class ShoeRunRow(
    val id: Long,
    val sport: String,
    @ColumnInfo(name = "start_epoch_sec") val startEpochSec: Long,
    @ColumnInfo(name = "distance_m") val distanceM: Double
)
