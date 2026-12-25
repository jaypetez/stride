package org.stride.core.data.fuel

import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.StrideDatabase
import org.stride.core.database.dao.FuelDao
import org.stride.core.database.entity.FuelLogEntity
import org.stride.core.database.entity.FuelProductEntity
import org.stride.core.database.entity.FuelSettingsEntity
import org.stride.core.database.entity.RaceChecklistEntity
import org.stride.core.science.fuel.FUEL_MAX_G_PER_HOUR
import org.stride.core.science.fuel.FuelProduct
import org.stride.core.science.fuel.StomachComfort
import org.stride.core.science.plan.RACE_WEEK_DAYS
import org.stride.core.science.plan.RaceChecklistEdit
import org.stride.core.shared.export.ExportedFuel
import org.stride.core.shared.export.ExportedRaceChecklist
import org.stride.core.shared.fuel.FuelLogEntry

/**
 * What the runner enters about fuelling and race week: their products, the practice log, the race rate they work
 * toward and the race checklist. Every number shown from them comes from core:shared `FuelScreens` and
 * `RaceWeekScreens`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class FuelRepository @Inject constructor(
    private val holder: DatabaseHolder,
    private val clock: StrideClock,
    @Dispatcher(StrideDispatchers.IO) private val io: CoroutineDispatcher
) {
    /** In the order they were added. */
    val products: Flow<List<FuelProduct>> = observe { dao -> dao.observeProducts().map { rows -> rows.map { it.toModel() } } }

    /** Newest first. */
    val log: Flow<List<FuelLogEntry>> = observe { dao -> dao.observeLog().map { rows -> rows.map { it.toModel() } } }

    /** The race rate the runner chose, g/h; null for the engine's default. */
    val goalGPerHour: Flow<Double?> = observe { dao -> dao.observeSettings().map { it?.goalGPerHour } }

    /** The ticks and changes on the checklist of the race on [raceDate] (YYYY-MM-DD). */
    fun checklist(raceDate: String): Flow<List<RaceChecklistEdit>> =
        observe { dao -> dao.observeChecklist(raceDate).map { rows -> rows.map { it.toModel() } } }

    /** Adds a product, or changes the one with [id]. False (nothing saved) without a name or with impossible grams. */
    suspend fun saveProduct(name: String, carbsG: Double, id: String? = null): Boolean = write { dao ->
        val product = FuelProduct(id ?: newId(), name.trim(), carbsG)
        if (!product.isValid) return@write false
        val createdAt = dao.product(product.id)?.createdAt ?: clock.now().toString()
        dao.upsertProduct(FuelProductEntity(product.id, product.name, product.carbsG, createdAt))
        true
    }

    suspend fun deleteProduct(id: String) = write { it.deleteProduct(id) }

    /** Adds an entry (blank [FuelLogEntry.id]) or changes one. False (nothing saved) when its numbers make no sense. */
    suspend fun saveLog(entry: FuelLogEntry): Boolean = write { dao ->
        val valid = entry.durationMin > 0 && entry.durationMin.isFinite() &&
            entry.takenG >= 0 && entry.takenG.isFinite() && entry.plannedG >= 0 && entry.plannedG.isFinite() &&
            (entry.sweatLossMlPerHour ?: 0) >= 0
        if (valid) dao.upsertLog(entry.copy(id = entry.id.ifBlank(::newId)).toEntity())
        valid
    }

    suspend fun deleteLog(id: String) = write { it.deleteLog(id) }

    /** The race rate to work toward, clamped to 0-90 g/h; null goes back to the default. */
    suspend fun setGoal(gPerHour: Double?) = write { dao ->
        val goal = gPerHour?.takeIf { it.isFinite() }?.coerceIn(0.0, FUEL_MAX_G_PER_HOUR.toDouble())
        dao.upsertSettings(FuelSettingsEntity(goalGPerHour = goal))
    }

    /** Ticks or unticks an item. */
    suspend fun setDone(raceDate: String, itemId: String, done: Boolean) = write { dao ->
        val at = clock.now().toString().takeIf { done }
        dao.updateChecklistItem(raceDate, itemId) { it.copy(doneAt = at) }
    }

    /** Rewords or moves an item; blank [text] goes back to the default wording. */
    suspend fun editItem(raceDate: String, itemId: String, text: String?, daysBefore: Int) = write { dao ->
        dao.updateChecklistItem(raceDate, itemId) {
            it.copy(text = text?.trim()?.ifEmpty { null }, daysBefore = daysBefore.coerceIn(0, RACE_WEEK_DAYS))
        }
    }

    /** Hides a default item, or shows it again. */
    suspend fun setHidden(raceDate: String, itemId: String, hidden: Boolean) = write { dao ->
        dao.updateChecklistItem(raceDate, itemId) { it.copy(hidden = hidden) }
    }

    /** Adds the runner's own item. False (nothing saved) when [text] is blank. */
    suspend fun addItem(raceDate: String, text: String, daysBefore: Int): Boolean = write { dao ->
        val wording = text.trim()
        if (wording.isEmpty()) return@write false
        val day = daysBefore.coerceIn(0, RACE_WEEK_DAYS)
        dao.upsertChecklistItem(RaceChecklistEntity(raceDate, OWN_ITEM_PREFIX + newId(), wording, day))
        true
    }

    /** Deletes the runner's own item, or puts a default one back as it was. */
    suspend fun removeItem(raceDate: String, itemId: String) = write { it.deleteChecklistItem(raceDate, itemId) }

    private fun <T> observe(read: (FuelDao) -> Flow<T>): Flow<T> = holder.current.flatMapLatest { read(it.fuelDao()) }.flowOn(io)

    private suspend fun <T> write(block: suspend (FuelDao) -> T): T = withContext(io) { block(holder.db.fuelDao()) }

    private fun newId(): String = UUID.randomUUID().toString()

    private companion object {
        /** Keeps the runner's items apart from the engine's checklist ids. */
        const val OWN_ITEM_PREFIX = "own-"
    }
}

/** Settings, Export all data: everything the runner entered here. */
internal suspend fun StrideDatabase.exportedFuel(): ExportedFuel = fuelDao().let { dao ->
    ExportedFuel(
        goalGPerHour = dao.observeSettings().first()?.goalGPerHour,
        products = dao.observeProducts().first().map { it.toModel() },
        log = dao.observeLog().first().map { it.toModel() },
        raceChecklists = dao.allChecklists().groupBy { it.raceDate }.map { (date, rows) ->
            ExportedRaceChecklist(date, rows.map { it.toModel() })
        }
    )
}

private fun FuelProductEntity.toModel() = FuelProduct(id, name, carbsG)

private fun RaceChecklistEntity.toModel() = RaceChecklistEdit(itemId, text, daysBefore, hidden, doneAt)

private fun FuelLogEntry.toEntity() = FuelLogEntity(
    id = id,
    date = date,
    durationMin = durationMin,
    plannedG = plannedG,
    takenG = takenG,
    comfort = comfort.wire,
    note = note?.trim()?.ifEmpty { null },
    activityId = activityId,
    sessionKey = sessionKey,
    sweatLossMlPerHour = sweatLossMlPerHour
)

private fun FuelLogEntity.toModel() = FuelLogEntry(
    id = id,
    date = date,
    durationMin = durationMin,
    plannedG = plannedG,
    takenG = takenG,
    // An unknown value never counts as tolerated.
    comfort = StomachComfort.entries.firstOrNull { it.wire == comfort } ?: StomachComfort.MILD,
    note = note,
    activityId = activityId,
    sessionKey = sessionKey,
    sweatLossMlPerHour = sweatLossMlPerHour
)
