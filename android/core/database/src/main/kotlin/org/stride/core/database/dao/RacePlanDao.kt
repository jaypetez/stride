package org.stride.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import org.stride.core.database.entity.RacePlanEntity

/** The runner's own entries about each race. */
@Dao
interface RacePlanDao {
    @Query("SELECT * FROM race_plan WHERE race_date = :raceDate")
    fun observe(raceDate: String): Flow<RacePlanEntity?>

    @Query("SELECT * FROM race_plan WHERE race_date = :raceDate")
    suspend fun get(raceDate: String): RacePlanEntity?

    @Query("SELECT * FROM race_plan ORDER BY race_date")
    suspend fun all(): List<RacePlanEntity>

    @Upsert
    suspend fun upsert(plan: RacePlanEntity)

    /** Changes one race's row in one step, so two quick edits never undo each other. */
    @Transaction
    suspend fun update(raceDate: String, change: (RacePlanEntity) -> RacePlanEntity) {
        upsert(change(get(raceDate) ?: RacePlanEntity(raceDate)))
    }
}
