package org.stride.core.data.repository

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideDispatchers
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.StrideDatabase
import org.stride.core.database.entity.RacePlanEntity
import org.stride.core.shared.export.StoredRacePlan
import org.stride.core.shared.race.RacePlanInputs

/** What the runner enters about a race: pacing choices, start time, forecast, course and how it went. */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class RacePlanRepository @Inject constructor(
    private val holder: DatabaseHolder,
    @Dispatcher(StrideDispatchers.IO) private val io: CoroutineDispatcher
) {
    /** The entries for the race on [raceDate] (YYYY-MM-DD); the defaults before the first change. */
    fun observe(raceDate: String): Flow<RacePlanInputs> = holder.current
        .flatMapLatest { it.racePlanDao().observe(raceDate) }
        .map { it?.toInputs() ?: RacePlanInputs(raceDate) }
        .flowOn(io)

    suspend fun update(raceDate: String, change: (RacePlanInputs) -> RacePlanInputs) = withContext(io) {
        holder.db.racePlanDao().update(raceDate) { change(it.toInputs()).copy(raceDate = raceDate).toEntity() }
    }
}

/**
 * The race on [raceDate] now has another distance: the target, the course and the splits made ready were for the old one.
 * The start time, the forecast and the pacing choices belong to the day and stay.
 */
internal suspend fun StrideDatabase.forgetRaceDistance(raceDate: String) {
    val row = racePlanDao().get(raceDate) ?: return
    racePlanDao().upsert(row.copy(targetSec = null, courseName = null, course = null, splitsReady = false))
}

internal fun RacePlanEntity.toInputs(): RacePlanInputs = StoredRacePlan(
    raceDate = raceDate,
    targetSec = targetSec,
    negativeSplit = negativeSplit,
    mileSplits = mileSplits,
    startTime = startTime,
    tempC = tempC,
    dewPointC = dewPointC,
    courseName = courseName,
    course = course,
    splitsReady = splitsReady,
    startedAt = startedAt,
    outcome = outcome,
    recoveryWanted = recoveryWanted
).toModel()

private fun RacePlanInputs.toEntity() = RacePlanEntity(
    raceDate = raceDate,
    targetSec = targetSec,
    negativeSplit = negativeSplit,
    mileSplits = mileSplits,
    startTime = startTime,
    tempC = conditions?.tempC,
    dewPointC = conditions?.dewPointC,
    courseName = courseName.takeIf { course != null },
    course = course?.joinToString(" ") { "${it.distanceM},${it.elevationM}" },
    splitsReady = splitsReady,
    startedAt = startedAt,
    outcome = outcome?.wire,
    recoveryWanted = recoveryWanted
)
