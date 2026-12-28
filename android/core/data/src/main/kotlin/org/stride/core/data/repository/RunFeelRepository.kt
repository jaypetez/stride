package org.stride.core.data.repository

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.entity.RunFeelEntity
import org.stride.core.model.RunFeel

/**
 * How runs felt: an optional 1-10 effort and a short note per run, stored on the phone. It changes no engine number. The
 * note is private: never log it.
 */
@Singleton
class RunFeelRepository @Inject constructor(
    private val holder: DatabaseHolder,
    private val clock: StrideClock,
    @Dispatcher(StrideDispatchers.Default) private val dispatcher: CoroutineDispatcher
) {
    /** How [activityId] felt; null when nothing was entered. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(activityId: Long): Flow<RunFeel?> =
        holder.current.flatMapLatest { db -> db.runFeelDao().observe(activityId).map { it?.toModel() } }

    /**
     * Saves how [activityId] felt, replacing what was there; an entry with neither effort nor note is removed. Throws
     * [IllegalArgumentException] on an effort outside 1..10. The pages save through [RunFeelCheckIn], which screens the note.
     */
    internal suspend fun save(activityId: Long, effort: Int?, note: String?) {
        val feel = RunFeel.of(activityId, effort, note, clock.now().toString())
        withContext(dispatcher) {
            val dao = holder.db.runFeelDao()
            if (feel == null) dao.delete(activityId) else dao.upsert(feel.toEntity())
        }
    }

    suspend fun delete(activityId: Long) = withContext(dispatcher) { holder.db.runFeelDao().delete(activityId) }
}

internal fun RunFeelEntity.toModel() = RunFeel(activityId = activityId, effort = effort, note = note, updatedAt = updatedAt)

internal fun RunFeel.toEntity() = RunFeelEntity(activityId = activityId, effort = effort, note = note, updatedAt = updatedAt)
