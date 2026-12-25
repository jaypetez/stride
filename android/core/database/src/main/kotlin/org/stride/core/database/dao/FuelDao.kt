package org.stride.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import org.stride.core.database.entity.FuelLogEntity
import org.stride.core.database.entity.FuelProductEntity
import org.stride.core.database.entity.FuelSettingsEntity
import org.stride.core.database.entity.RaceChecklistEntity

/** Fuel products, the practice log, the chosen race rate and race checklists: all entered by the runner. */
@Dao
interface FuelDao {
    /** In the order they were added. */
    @Query("SELECT * FROM fuel_product ORDER BY created_at, id")
    fun observeProducts(): Flow<List<FuelProductEntity>>

    @Query("SELECT * FROM fuel_product WHERE id = :id")
    suspend fun product(id: String): FuelProductEntity?

    @Upsert
    suspend fun upsertProduct(product: FuelProductEntity)

    @Query("DELETE FROM fuel_product WHERE id = :id")
    suspend fun deleteProduct(id: String)

    /** Newest first. */
    @Query("SELECT * FROM fuel_log ORDER BY date DESC, id")
    fun observeLog(): Flow<List<FuelLogEntity>>

    @Upsert
    suspend fun upsertLog(entry: FuelLogEntity)

    @Query("DELETE FROM fuel_log WHERE id = :id")
    suspend fun deleteLog(id: String)

    /** Follows a run when another record of it replaces [fromId]. */
    @Query("UPDATE fuel_log SET activity_id = :toId WHERE activity_id = :fromId")
    suspend fun moveLog(fromId: Long, toId: Long)

    @Query("SELECT * FROM fuel_settings WHERE id = ${FuelSettingsEntity.ID}")
    fun observeSettings(): Flow<FuelSettingsEntity?>

    @Upsert
    suspend fun upsertSettings(settings: FuelSettingsEntity)

    @Query("SELECT * FROM race_checklist WHERE race_date = :raceDate ORDER BY rowid")
    fun observeChecklist(raceDate: String): Flow<List<RaceChecklistEntity>>

    @Query("SELECT * FROM race_checklist ORDER BY race_date, rowid")
    suspend fun allChecklists(): List<RaceChecklistEntity>

    @Query("SELECT * FROM race_checklist WHERE race_date = :raceDate AND item_id = :itemId")
    suspend fun checklistItem(raceDate: String, itemId: String): RaceChecklistEntity?

    @Upsert
    suspend fun upsertChecklistItem(item: RaceChecklistEntity)

    @Query("DELETE FROM race_checklist WHERE race_date = :raceDate AND item_id = :itemId")
    suspend fun deleteChecklistItem(raceDate: String, itemId: String)

    /** Changes one item in one step, so a tick never loses a rename made at the same time. */
    @Transaction
    suspend fun updateChecklistItem(raceDate: String, itemId: String, change: (RaceChecklistEntity) -> RaceChecklistEntity) {
        upsertChecklistItem(change(checklistItem(raceDate, itemId) ?: RaceChecklistEntity(raceDate, itemId)))
    }
}
