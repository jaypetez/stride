package org.stride.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import org.stride.core.database.entity.RunShoeEntity
import org.stride.core.database.entity.ShoeDefaultEntity
import org.stride.core.database.entity.ShoeEntity
import org.stride.core.database.entity.ShoeRunRow

/** The runner's shoes, the changes of the default one and the shoe picked for single runs: all entered by hand. */
@Dao
interface ShoeDao {
    /** In the order they were added. */
    @Query("SELECT * FROM shoe ORDER BY created_at, id")
    fun observeShoes(): Flow<List<ShoeEntity>>

    @Query("SELECT * FROM shoe ORDER BY created_at, id")
    suspend fun allShoes(): List<ShoeEntity>

    @Query("SELECT * FROM shoe WHERE id = :id")
    suspend fun shoe(id: String): ShoeEntity?

    @Upsert
    suspend fun upsertShoe(shoe: ShoeEntity)

    @Query("DELETE FROM shoe WHERE id = :id")
    suspend fun deleteShoe(id: String)

    @Query("SELECT * FROM shoe_default ORDER BY from_epoch_sec")
    fun observeDefaults(): Flow<List<ShoeDefaultEntity>>

    @Query("SELECT * FROM shoe_default ORDER BY from_epoch_sec")
    suspend fun defaults(): List<ShoeDefaultEntity>

    @Query("DELETE FROM shoe_default")
    suspend fun clearDefaults()

    @Upsert
    suspend fun upsertDefaults(defaults: List<ShoeDefaultEntity>)

    @Transaction
    suspend fun replaceDefaults(defaults: List<ShoeDefaultEntity>) {
        clearDefaults()
        upsertDefaults(defaults)
    }

    @Query("SELECT * FROM run_shoe ORDER BY activity_id")
    fun observePicks(): Flow<List<RunShoeEntity>>

    @Query("SELECT * FROM run_shoe ORDER BY activity_id")
    suspend fun picks(): List<RunShoeEntity>

    @Upsert
    suspend fun upsertPicks(picks: List<RunShoeEntity>)

    @Query("DELETE FROM run_shoe WHERE activity_id = :activityId")
    suspend fun deletePick(activityId: Long)

    /** Keeps the pick when another record of the same run replaces [fromId]; one on [toId] itself wins. */
    @Query("UPDATE OR IGNORE run_shoe SET activity_id = :toId WHERE activity_id = :fromId")
    suspend fun movePick(fromId: Long, toId: Long)

    @Query("SELECT id, sport, start_epoch_sec, distance_m FROM activity ORDER BY start_epoch_sec")
    fun observeRuns(): Flow<List<ShoeRunRow>>
}
