package org.stride.core.data.repository

import androidx.room.withTransaction
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.data.metrics.toScience
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.StrideDatabase
import org.stride.core.database.dao.ShoeDao
import org.stride.core.database.entity.RunShoeEntity
import org.stride.core.database.entity.ShoeDefaultEntity
import org.stride.core.database.entity.ShoeEntity
import org.stride.core.database.entity.ShoeRunRow
import org.stride.core.model.SportType
import org.stride.core.science.shoes.DEFAULT_SHOE_RETIRE_KM
import org.stride.core.science.shoes.MAX_SHOE_RETIRE_KM
import org.stride.core.science.shoes.Shoe
import org.stride.core.science.shoes.ShoeDefault
import org.stride.core.science.shoes.ShoeMileage
import org.stride.core.science.shoes.ShoePick
import org.stride.core.science.shoes.ShoeRun
import org.stride.core.science.shoes.Shoes
import org.stride.core.shared.export.ExportedRunShoe
import org.stride.core.shared.export.ExportedShoe
import org.stride.core.shared.export.ExportedShoeDefault
import org.stride.core.shared.export.ExportedShoes

/** One of the runner's shoes with the distance on it. */
data class OwnedShoe(val mileage: ShoeMileage, val startKm: Double, val forRaces: Boolean)

/** The shoe one run was done in, and what else can be picked for it. */
data class RunShoe(
    /** Null when the run counts for no shoe. */
    val shoe: OwnedShoe?,
    /** The runner picked it for this run; otherwise it is the shoe that was the default then. */
    val picked: Boolean,
    /** The shoes in use, and [shoe] when it is retired. */
    val options: List<OwnedShoe>
)

/** What the runner enters about a shoe. */
data class ShoeEntry(
    /** Null for a new one. */
    val id: String? = null,
    val name: String,
    val startKm: Double = 0.0,
    val limitKm: Double = DEFAULT_SHOE_RETIRE_KM,
    val isDefault: Boolean = false,
    val forRaces: Boolean = false
) {
    val isValid: Boolean
        get() = name.isNotBlank() && startKm in 0.0..MAX_SHOE_RETIRE_KM && limitKm > 0 && limitKm <= MAX_SHOE_RETIRE_KM
}

/** How to take back a shoe that was retired or deleted. */
class ShoeUndo internal constructor(
    internal val db: StrideDatabase,
    internal val shoe: ShoeEntity,
    /** It was deleted, not retired. */
    internal val deleted: Boolean,
    internal val picks: List<RunShoeEntity>,
    /** Its times as the default. */
    internal val periods: List<ShoeDefaultEntity>,
    /** The change that ended the last of them; null when it was not the default. */
    internal val endedAt: Long?
) {
    val name: String get() = shoe.name
}

/**
 * The runner's shoes (RVP-082), entered by hand. The distance on each is counted from the stored runs by the engine
 * ([Shoes]) every time, so a deleted run, an edited distance or another pick is right at once.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class ShoeRepository @Inject constructor(
    private val holder: DatabaseHolder,
    private val clock: StrideClock,
    @Dispatcher(StrideDispatchers.Default) private val dispatcher: CoroutineDispatcher
) {
    private class Rows(
        val shoes: List<ShoeEntity>,
        val defaults: List<ShoeDefault>,
        val picks: List<ShoePick>,
        val runs: List<ShoeRun>
    )

    private val rows: Flow<Rows> = holder.current.flatMapLatest { db ->
        val dao = db.shoeDao()
        combine(dao.observeShoes(), dao.observeDefaults(), dao.observePicks(), dao.observeRuns()) { shoes, defaults, picks, runs ->
            Rows(shoes, defaults.map { it.toEngine() }, picks.map { it.toEngine() }, runs.map { it.toEngine() })
        }
    }

    /** Every shoe: the ones in use first, the default before the others, then the most run. */
    val shoes: Flow<List<OwnedShoe>> = rows.map { it.owned() }.distinctUntilChanged().flowOn(dispatcher)

    /** The shoe of [activityId]; null without any shoes, or for an activity no shoe is worn for. */
    fun observeRun(activityId: Long): Flow<RunShoe?> = rows.map { rows ->
        val run = rows.runs.firstOrNull { it.id == activityId.toString() }
        if (rows.shoes.isEmpty() || run == null || run.sport !in Shoes.SPORTS) return@map null
        val pick = rows.picks.firstOrNull { it.activityId == run.id }
        val id = Shoes.shoeOf(run, pick, rows.defaults)
        val all = rows.owned()
        RunShoe(
            shoe = all.firstOrNull { it.mileage.id == id },
            picked = pick != null,
            options = all.filter { !it.mileage.retired || it.mileage.id == id }
        )
    }.distinctUntilChanged().flowOn(dispatcher)

    /** Adds or changes a shoe. False (nothing saved) when a value makes no sense. */
    suspend fun save(entry: ShoeEntry): Boolean {
        if (!entry.isValid) return false
        write { dao ->
            val old = entry.id?.let { dao.shoe(it) }
            val shoe = ShoeEntity(
                id = old?.id ?: UUID.randomUUID().toString(),
                name = entry.name.trim().take(MAX_NAME_LENGTH).trimEnd(),
                startKm = entry.startKm,
                retireLimitKm = entry.limitKm,
                forRaces = entry.forRaces,
                retiredAt = old?.retiredAt,
                createdAt = old?.createdAt ?: clock.now().toString()
            )
            dao.upsertShoe(shoe)
            when {
                entry.isDefault && shoe.retiredAt == null -> dao.changeDefault(shoe.id)
                dao.currentDefault() == shoe.id -> dao.changeDefault(null)
                else -> Unit
            }
        }
        return true
    }

    /** Takes a shoe out of use. Its runs stay in it; when it was the default, new runs are in no shoe. */
    suspend fun retire(id: String): ShoeUndo? = write { dao ->
        val shoe = dao.shoe(id)?.takeIf { it.retiredAt == null } ?: return@write null
        val before = dao.defaults()
        dao.upsertShoe(shoe.copy(retiredAt = clock.now().toString()))
        if (dao.currentDefault() == id) dao.changeDefault(null)
        ShoeUndo(this, shoe, deleted = false, emptyList(), before.of(id), dao.defaults().newSince(before))
    }

    /** Puts a retired shoe back in use. It is not the default by itself. */
    suspend fun useAgain(id: String) = write { dao ->
        dao.shoe(id)?.let { dao.upsertShoe(it.copy(retiredAt = null)) }
        Unit
    }

    /** Deletes a shoe. Its runs stay and count for no shoe: they never move to another one by themselves. */
    suspend fun delete(id: String): ShoeUndo? = write { dao ->
        val shoe = dao.shoe(id) ?: return@write null
        val before = dao.defaults()
        val picks = dao.picks().filter { it.shoeId == id }
        dao.deleteShoe(id)
        dao.upsertPicks(picks.map { it.copy(shoeId = null) })
        dao.storeDefaults(Shoes.deleteDefault(before.map { it.toEngine() }, id, clock.now().epochSecond))
        ShoeUndo(this, shoe, deleted = true, picks, before.of(id), dao.defaults().newSince(before))
    }

    /**
     * Takes back [undo]: the shoe, the runs picked for it and its times as the default. What the runner chose since then
     * stays, one run and one change of the default at a time.
     */
    suspend fun undo(undo: ShoeUndo) = write { dao ->
        // The demo was entered or left since: its shoes are not these.
        if (this !== undo.db) return@write
        val id = undo.shoe.id
        if (undo.deleted) {
            dao.upsertShoe(undo.shoe)
        } else {
            // Retired and then deleted: that is for the other undo.
            dao.upsertShoe((dao.shoe(id) ?: return@write).copy(retiredAt = undo.shoe.retiredAt))
        }
        val stillNone = dao.picks().filter { it.shoeId == null }.map { it.activityId }.toSet()
        dao.upsertPicks(undo.picks.filter { it.activityId in stillNone })
        val now = dao.defaults()
        val last = now.lastOrNull()
        // While nothing came after the change that ended it, that one goes too, and the shoe is the default again.
        val kept = if (last?.fromEpochSec == undo.endedAt && last?.shoeId == null) now.dropLast(1) else now
        val periods = undo.periods.map { it.fromEpochSec }.toSet()
        dao.storeDefaults(
            kept.map { if (it.shoeId == null && it.fromEpochSec in periods) it.copy(shoeId = id) else it }.map { it.toEngine() }
        )
    }

    /** Says which shoe [activityId] was done in; null is none of them. */
    suspend fun pick(activityId: Long, shoeId: String?) = write { it.upsertPicks(listOf(RunShoeEntity(activityId, shoeId))) }

    /** Forgets the pick, so the run is in the shoe that was the default then. */
    suspend fun clearPick(activityId: Long) = write { it.deletePick(activityId) }

    private fun Rows.owned(): List<OwnedShoe> {
        val current = Shoes.defaultAt(defaults, clock.now().epochSecond)
        val byId = shoes.associateBy { it.id }
        val engine = shoes.map { Shoe(it.id, it.name, it.id == current, it.retiredAt != null, it.retireLimitKm, it.startKm) }
        return Shoes.report(engine, runs, picks, defaults).map { mileage ->
            val shoe = byId.getValue(mileage.id)
            OwnedShoe(mileage, shoe.startKm, shoe.forRaces)
        }
    }

    private suspend fun ShoeDao.currentDefault(): String? =
        Shoes.defaultAt(defaults().map { it.toEngine() }, clock.now().epochSecond)

    private suspend fun ShoeDao.changeDefault(shoeId: String?) {
        val day = clock.today().atStartOfDay(clock.zone()).toEpochSecond()
        val changed = Shoes.changeDefault(defaults().map { it.toEngine() }, shoeId, clock.now().epochSecond, day)
        storeDefaults(changed)
    }

    private suspend fun <T> write(block: suspend StrideDatabase.(ShoeDao) -> T): T = withContext(dispatcher) {
        val db = holder.db
        db.withTransaction { db.block(db.shoeDao()) }
    }

    private companion object {
        const val MAX_NAME_LENGTH = 60
    }
}

private suspend fun ShoeDao.storeDefaults(defaults: List<ShoeDefault>) =
    replaceDefaults(defaults.map { ShoeDefaultEntity(it.fromSec, it.shoeId) })

private fun List<ShoeDefaultEntity>.of(shoeId: String) = filter { it.shoeId == shoeId }

private fun List<ShoeDefaultEntity>.newSince(before: List<ShoeDefaultEntity>): Long? {
    val old = before.map { it.fromEpochSec }.toSet()
    return firstOrNull { it.fromEpochSec !in old }?.fromEpochSec
}

private fun ShoeDefaultEntity.toEngine() = ShoeDefault(fromEpochSec, shoeId)

private fun RunShoeEntity.toEngine() = ShoePick(activityId.toString(), shoeId)

private fun ShoeRunRow.toEngine() = ShoeRun(
    id = id.toString(),
    startSec = startEpochSec,
    sport = (SportType.entries.firstOrNull { it.name == sport } ?: SportType.OTHER).toScience(),
    distanceM = distanceM
)

/** Settings, Export all data: the shoes as they were entered; null without any. */
internal suspend fun StrideDatabase.exportedShoes(): ExportedShoes? = shoeDao().let { dao ->
    ExportedShoes(
        shoes = dao.allShoes().map {
            ExportedShoe(it.id, it.name, it.startKm, it.retireLimitKm, it.forRaces, it.retiredAt, it.createdAt)
        },
        defaults = dao.defaults().map { ExportedShoeDefault(it.fromEpochSec, it.shoeId) },
        runs = dao.picks().map { ExportedRunShoe(it.activityId, it.shoeId) }
    ).takeUnless { it.shoes.isEmpty() && it.defaults.isEmpty() && it.runs.isEmpty() }
}
