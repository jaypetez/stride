package org.stride.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import org.stride.core.database.entity.StrengthLogEntity
import org.stride.core.database.entity.StrengthPreferencesEntity
import org.stride.core.database.entity.StrengthRecordedEntity

/** Strength preferences, the log of followed sessions, and sessions recorded elsewhere (RVP). */
@Dao
interface StrengthDao {
    @Query("SELECT * FROM strength_preferences LIMIT 1")
    fun observePreferences(): Flow<StrengthPreferencesEntity?>

    @Query("SELECT * FROM strength_preferences LIMIT 1")
    suspend fun preferences(): StrengthPreferencesEntity?

    @Upsert
    suspend fun upsertPreferences(preferences: StrengthPreferencesEntity)

    @Query("SELECT * FROM strength_log WHERE date >= :from ORDER BY logged_at DESC, id DESC")
    fun observeLogsSince(from: String): Flow<List<StrengthLogEntity>>

    @Query("SELECT * FROM strength_log ORDER BY logged_at, id")
    suspend fun allLogs(): List<StrengthLogEntity>

    /** Returns the new row's id. */
    @Insert
    suspend fun insertLog(log: StrengthLogEntity): Long

    @Query("UPDATE strength_log SET feel = :feel WHERE id = :id")
    suspend fun updateFeel(id: Long, feel: String?)

    @Query("DELETE FROM strength_log WHERE id = :id")
    suspend fun deleteLog(id: Long)

    @Insert
    suspend fun insertLogs(logs: List<StrengthLogEntity>)

    @Query("SELECT * FROM strength_recorded WHERE date >= :from ORDER BY date")
    fun observeRecordedSince(from: String): Flow<List<StrengthRecordedEntity>>

    @Query("DELETE FROM strength_recorded WHERE date >= :from")
    suspend fun deleteRecordedSince(from: String)

    @Upsert
    suspend fun upsertRecorded(sessions: List<StrengthRecordedEntity>)

    /** Replaces what Health Connect holds from [from] on: a session deleted there goes here too. */
    @Transaction
    suspend fun replaceRecordedSince(from: String, sessions: List<StrengthRecordedEntity>) {
        deleteRecordedSince(from)
        upsertRecorded(sessions)
    }
}
