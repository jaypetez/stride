package org.stride.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** The athlete's strength preferences (RVP): one row, absent until strength is set up. */
@Entity(tableName = "strength_preferences")
data class StrengthPreferencesEntity(
    @PrimaryKey val id: Int = ONLY_ROW,
    @ColumnInfo(name = "sessions_per_week") val sessionsPerWeek: Int,
    /** none, light or gym (core:science `StrengthEquipment.wire`). */
    val equipment: String,
    val minutes: Int,
    /** Days without strength, comma separated, 1 = Monday to 7 = Sunday; empty for none. */
    @ColumnInfo(name = "avoid_days") val avoidDays: String,
    /** The local day strength was turned on (YYYY-MM-DD); null while it is off. */
    @ColumnInfo(name = "started_on") val startedOn: String?
) {
    companion object {
        const val ONLY_ROW = 1
    }
}

/** One strength, mobility or warm-up session followed in the app (RVP). */
@Entity(tableName = "strength_log", indices = [Index("date")])
data class StrengthLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Local day it was done (YYYY-MM-DD). */
    val date: String,
    /** The library's session id. */
    @ColumnInfo(name = "session_id") val sessionId: String,
    @ColumnInfo(name = "duration_sec") val durationSec: Int,
    /** False when it was stopped early. */
    val completed: Boolean,
    /** easy, right, hard or hurt; null when the athlete did not say. */
    val feel: String?,
    /** ISO instant. */
    @ColumnInfo(name = "logged_at") val loggedAt: String
)

/**
 * A strength session another app or a watch wrote to Health Connect (RVP). This table holds only that it happened; the
 * session itself is also an activity, with its heart rate and training load.
 */
@Entity(tableName = "strength_recorded", indices = [Index("date")])
data class StrengthRecordedEntity(
    /** The Health Connect record id. */
    @PrimaryKey @ColumnInfo(name = "record_id") val recordId: String,
    /** Local day it started (YYYY-MM-DD). */
    val date: String,
    @ColumnInfo(name = "duration_sec") val durationSec: Int
)
