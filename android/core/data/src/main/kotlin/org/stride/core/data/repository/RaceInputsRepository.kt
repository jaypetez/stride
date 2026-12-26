package org.stride.core.data.repository

import androidx.room.withTransaction
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.StrideDatabase
import org.stride.core.database.entity.RaceConditionsEntity
import org.stride.core.database.entity.TimeTrialEntity
import org.stride.core.science.pacing.ElevationPoint
import org.stride.core.science.pacing.GPX_MAX_CHARS
import org.stride.core.science.pacing.parseGpxProfile
import org.stride.core.science.pacing.resampleProfile
import org.stride.core.science.vdot.VdotTimeTrial
import org.stride.core.shared.race.RaceConditions
import org.stride.core.shared.race.TimeTrialEntry
import org.stride.core.shared.race.TimeTrialOutcome
import org.stride.core.shared.race.TimeTrials
import org.stride.core.shared.race.VdotUserInputs

/** A course read from a GPX file, or why it cannot be used (shown as is). */
sealed interface CourseResult {
    data class Course(val profile: List<ElevationPoint>) : CourseResult

    data class Unreadable(val message: String) : CourseResult
}

/**
 * The athlete's own race inputs: time trials and race conditions. Both feed the VDOT resolver (Fitness, the Progress
 * hub, the plan's checkpoints and new plans), which reads them from Room on its next recompute. They live in the open
 * database, so demo entries stay in the demo.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class RaceInputsRepository @Inject constructor(
    private val holder: DatabaseHolder,
    private val clock: StrideClock,
    @Dispatcher(StrideDispatchers.Default) private val dispatcher: CoroutineDispatcher
) {
    /** Time trials, newest first. */
    fun observeTimeTrials(): Flow<List<VdotTimeTrial>> =
        holder.current.flatMapLatest { it.raceInputDao().observeTimeTrials() }.map { rows -> rows.map { it.toTrial() } }.flowOn(dispatcher)

    /** Recorded conditions by activity id. */
    fun observeConditions(): Flow<Map<Long, RaceConditions>> = holder.current.flatMapLatest { it.raceInputDao().observeConditions() }
        .map { rows -> rows.associate { it.activityId to it.toConditions() } }
        .flowOn(dispatcher)

    /** Checks and saves [entry]; nothing is saved when it is invalid. */
    suspend fun addTimeTrial(entry: TimeTrialEntry): TimeTrialOutcome = withContext(dispatcher) {
        TimeTrials.build(entry, clock.today().toString()).also { outcome ->
            if (outcome is TimeTrialOutcome.Valid) {
                val t = outcome.trial
                holder.db.raceInputDao().upsertTimeTrial(
                    TimeTrialEntity(t.id, t.date, t.distanceM, t.timeSec, t.altitudeM, t.tempC, t.dewPointC, clock.now().toString())
                )
            }
        }
    }

    /**
     * Checks [entry] and stores it in place of [old], in one step; nothing changes when it is invalid, or is another
     * trial already stored. Undo is the same call the other way round.
     */
    suspend fun replaceTimeTrial(old: VdotTimeTrial, entry: TimeTrialEntry): TimeTrialOutcome = withContext(dispatcher) {
        val outcome = TimeTrials.build(entry, clock.today().toString())
        if (outcome !is TimeTrialOutcome.Valid) return@withContext outcome
        val t = outcome.trial
        val db = holder.db
        db.withTransaction {
            val dao = db.raceInputDao()
            val stored = dao.allTimeTrials()
            if (t.id != old.id && stored.any { it.id == t.id }) {
                TimeTrialOutcome.Invalid(ALREADY_STORED)
            } else {
                val createdAt = stored.firstOrNull { it.id == old.id }?.createdAt ?: clock.now().toString()
                dao.deleteTimeTrial(old.id)
                dao.upsertTimeTrial(TimeTrialEntity(t.id, t.date, t.distanceM, t.timeSec, t.altitudeM, t.tempC, t.dewPointC, createdAt))
                outcome
            }
        }
    }

    suspend fun deleteTimeTrial(id: String) = withContext(dispatcher) { holder.db.raceInputDao().deleteTimeTrial(id) }

    /** Saves the conditions of race [activityId]; empty or null ones clear them. Returns why they were refused, or null. */
    suspend fun setConditions(activityId: Long, conditions: RaceConditions?): String? = withContext(dispatcher) {
        val dao = holder.db.raceInputDao()
        if (conditions == null || conditions.isEmpty) {
            dao.deleteConditions(activityId)
            return@withContext null
        }
        TimeTrials.conditionsProblem(conditions) ?: run {
            dao.upsertConditions(
                RaceConditionsEntity(activityId, conditions.altitudeM, conditions.tempC, conditions.dewPointC, clock.now().toString())
            )
            null
        }
    }

    /**
     * Reads a course from a GPX file the athlete picked, resampled to 100 m. The read stops at the size limit whatever
     * the file claims to be; nothing is stored. The caller opens and closes [input].
     */
    suspend fun readCourse(input: InputStream): CourseResult = withContext(dispatcher) {
        try {
            CourseResult.Course(resampleProfile(parseGpxProfile(input.readBounded())))
        } catch (e: IllegalArgumentException) {
            CourseResult.Unreadable(e.message ?: UNREADABLE)
        } catch (_: IOException) {
            CourseResult.Unreadable(UNREADABLE)
        }
    }

    private fun InputStream.readBounded(): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER_BYTES)
        while (true) {
            val n = read(buffer)
            if (n < 0) break
            require(out.size() + n <= GPX_MAX_CHARS) { "The GPX file is too large." }
            out.write(buffer, 0, n)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private companion object {
        const val BUFFER_BYTES = 16 * 1024
        const val ALREADY_STORED = "You already logged this time trial."
        const val UNREADABLE = "The file could not be read."
    }
}

internal fun TimeTrialEntity.toTrial() = VdotTimeTrial(id, date, distanceM, timeSec, altitudeM, tempC, dewPointC)

internal fun RaceConditionsEntity.toConditions() = RaceConditions(altitudeM, tempC, dewPointC)

/** What the VDOT resolver reads besides races, profile and training. */
suspend fun StrideDatabase.vdotUserInputs(): VdotUserInputs = VdotUserInputs(
    timeTrials = raceInputDao().allTimeTrials().map { it.toTrial() },
    raceConditions = raceInputDao().allConditions().associate { it.activityId.toString() to it.toConditions() }
)

/** Emits whenever the athlete changes a race verdict, a time trial or a race's conditions. */
internal fun StrideDatabase.observeRaceEdits(): Flow<Unit> = combine(
    raceDao().observeOverrides(),
    raceInputDao().observeTimeTrials(),
    raceInputDao().observeConditions()
) { _, _, _ -> }
