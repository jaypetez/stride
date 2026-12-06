package org.stride.core.data.repository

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
import org.stride.core.data.metrics.personalRecords
import org.stride.core.data.metrics.resolve
import org.stride.core.data.metrics.storageKey
import org.stride.core.data.metrics.toEntries
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.entity.RaceOverrideEntity
import org.stride.core.model.PersonalRecordsTable
import org.stride.core.model.RaceEntry
import org.stride.core.model.RaceVerdict

/**
 * Races and personal records (RACE-016). The recompute pipeline scores runs and fills the PR ledger; this
 * repository applies the user's race overrides on read (an override always wins) and folds the PR table.
 * Setting a verdict only writes the override, so it survives every re-score and re-sync.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class RaceRepository @Inject constructor(
    private val holder: DatabaseHolder,
    private val clock: StrideClock,
    @Dispatcher(StrideDispatchers.Default) private val dispatcher: CoroutineDispatcher
) {
    /** Scored runs (races and near-misses), newest first, with the user's verdicts applied. */
    fun observeRaces(): Flow<List<RaceEntry>> = holder.current.flatMapLatest { db ->
        combine(db.raceDao().observeResults(), db.raceDao().observeOverrides()) { results, overrides ->
            resolve(results, overrides).toEntries(results.associate { it.activityId to it.startEpochSec })
        }
    }.flowOn(dispatcher)

    /** Ids of the runs that are races after the user's verdicts (the runs list badge). */
    fun observeRaceIds(): Flow<Set<Long>> =
        observeRaces().map { races -> races.filter { it.isRace }.map { it.activityId }.toSet() }.distinctUntilChanged()

    /** The PR table as of today: segment efforts plus whole-race times of confirmed races. */
    fun observePersonalRecords(): Flow<PersonalRecordsTable> = holder.current.flatMapLatest { db ->
        combine(db.bestEffortDao().observeAll(), db.raceDao().observeResults(), db.raceDao().observeOverrides()) {
                efforts,
                results,
                overrides
            ->
            personalRecords(efforts, resolve(results, overrides), clock.today().toString())
        }
    }.flowOn(dispatcher)

    /** Records the user's verdict for [activityId]; null clears it, so the scorer decides again. */
    suspend fun setVerdict(activityId: Long, verdict: RaceVerdict?) = withContext(dispatcher) {
        val dao = holder.db.raceDao()
        if (verdict == null) {
            dao.deleteOverride(activityId)
        } else {
            dao.upsertOverride(RaceOverrideEntity(activityId, verdict.storageKey(), clock.now().toString()))
        }
    }
}
