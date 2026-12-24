package org.stride.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** One of the runner's own fuel products: grams of carbohydrate in one serving, from its label. */
@Entity(tableName = "fuel_product")
data class FuelProductEntity(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo(name = "carbs_g") val carbsG: Double,
    @ColumnInfo(name = "created_at") val createdAt: String
)

/**
 * One fuelled run the runner logged. [activityId] and [sessionKey] are hints without a foreign key, so an entry
 * survives a re-sync or a new plan.
 */
@Entity(tableName = "fuel_log", indices = [Index("date")])
data class FuelLogEntity(
    @PrimaryKey val id: String,
    /** Local date, YYYY-MM-DD. */
    val date: String,
    @ColumnInfo(name = "duration_min") val durationMin: Double,
    @ColumnInfo(name = "planned_g") val plannedG: Double,
    @ColumnInfo(name = "taken_g") val takenG: Double,
    /** `good`, `mild` or `bad`. */
    val comfort: String,
    val note: String?,
    @ColumnInfo(name = "activity_id") val activityId: Long?,
    @ColumnInfo(name = "session_key") val sessionKey: String?,
    @ColumnInfo(name = "sweat_loss_ml_per_hour") val sweatLossMlPerHour: Int?
)

/** The runner's fuel choices: a single row ([ID]). */
@Entity(tableName = "fuel_settings")
data class FuelSettingsEntity(@PrimaryKey val id: Int = ID, @ColumnInfo(name = "goal_g_per_hour") val goalGPerHour: Double?) {
    companion object {
        const val ID = 1
    }
}

/**
 * A tick or change on one race's checklist, or an item the runner added ([text] set). Items without a row are open and
 * use the default wording. Keyed by race date, so the next race starts with a clean list.
 */
@Entity(tableName = "race_checklist", primaryKeys = ["race_date", "item_id"])
data class RaceChecklistEntity(
    @ColumnInfo(name = "race_date") val raceDate: String,
    @ColumnInfo(name = "item_id") val itemId: String,
    val text: String? = null,
    @ColumnInfo(name = "days_before") val daysBefore: Int? = null,
    val hidden: Boolean = false,
    /** When it was ticked (ISO); null = open. */
    @ColumnInfo(name = "done_at") val doneAt: String? = null
)
