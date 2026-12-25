package org.stride.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import org.stride.core.database.entity.RunFeelEntity

/** How runs felt: entered by the runner, never computed. */
@Dao
interface RunFeelDao {
    @Query("SELECT * FROM run_feel WHERE activity_id = :activityId")
    fun observe(activityId: Long): Flow<RunFeelEntity?>

    @Query("SELECT * FROM run_feel WHERE activity_id = :activityId")
    suspend fun get(activityId: Long): RunFeelEntity?

    @Query("SELECT * FROM run_feel ORDER BY activity_id")
    suspend fun all(): List<RunFeelEntity>

    @Upsert
    suspend fun upsert(feel: RunFeelEntity)

    @Query("DELETE FROM run_feel WHERE activity_id = :activityId")
    suspend fun delete(activityId: Long)

    /** Keeps the entry when another record of the same run replaces [fromId]; one on [toId] itself wins. */
    @Query("UPDATE OR IGNORE run_feel SET activity_id = :toId WHERE activity_id = :fromId")
    suspend fun move(fromId: Long, toId: Long)
}
