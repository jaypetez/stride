package org.stride.core.data.healthconnect

import androidx.annotation.StringRes
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.room.withTransaction
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.common.StrideLog
import org.stride.core.data.R
import org.stride.core.data.metrics.MetricsRecomputer
import org.stride.core.data.plan.PlanAdapter
import org.stride.core.data.plan.PlanProgressRefresher
import org.stride.core.data.sync.SyncLock
import org.stride.core.data.sync.SyncPhase
import org.stride.core.data.sync.SyncProgress
import org.stride.core.data.sync.SyncStatus
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.StrideDatabase
import org.stride.core.database.entity.ActivityEntity
import org.stride.core.database.entity.StreamEntity
import org.stride.core.database.toEntity
import org.stride.core.database.toModel
import org.stride.core.datastore.HealthConnectCursor
import org.stride.core.datastore.HealthConnectData
import org.stride.core.datastore.UserPreferences
import org.stride.core.datastore.UserSettings
import org.stride.core.model.DataSource
import org.stride.core.shared.fit.FitImport
import org.stride.core.shared.health.HealthImport
import org.stride.core.shared.health.HealthRun
import org.stride.core.shared.health.HealthSession

/** Why Health Connect was not read. Persisted by name (`UserSettings.healthConnectFailure`). */
enum class HealthConnectFailure(@StringRes val messageRes: Int) {
    UNAVAILABLE(R.string.health_connect_failure_unavailable),
    UPDATE_REQUIRED(R.string.health_connect_failure_update),
    NO_PERMISSION(R.string.health_connect_failure_permission),

    /** Rate limits, a busy or crashed service, storage: worth another try. */
    UNEXPECTED(R.string.health_connect_failure_unexpected);

    companion object {
        fun fromName(name: String?): HealthConnectFailure? = entries.firstOrNull { it.name == name }
    }
}

sealed interface HealthSyncOutcome {
    data class Success(val newRuns: Int) : HealthSyncOutcome

    /** Turned off, or demo mode is on: nothing was read. */
    data object Off : HealthSyncOutcome

    /** Stride is not open and may not read in the background: the next open reads. */
    data object NotNow : HealthSyncOutcome

    data class Failed(val reason: HealthConnectFailure) : HealthSyncOutcome
}

/**
 * Reads runs, other training sessions (for load), resting HR, HRV and sleep from Health Connect on this phone (INTEG-015) into the same Room rows the
 * Garmin sync writes, then runs the same recompute, plan matching and adaptation. Nothing is written to Health Connect
 * and nothing leaves the phone.
 *
 * - **First read, or after the changes token expired (30 days), the permissions changed or the window grew:** the whole
 *   sync window, and stored rows that are gone from Health Connect are removed. The new token is taken before reading,
 *   so a change made meanwhile is seen again rather than missed.
 * - **After that:** only what the changes token reports, plus yesterday's and today's runs again, because apps may write
 *   a run's heart rate after the run itself.
 *
 * A record is stored under an id made from its Health Connect id, so reading it again updates its row. A run Garmin or
 * another app also recorded is stored once ([HealthImport.isSameSession], [HealthImport.keepsStored]).
 *
 * It shares [SyncLock] with the Garmin sync, which it neither waits on for data nor affects: each settles its own failure.
 */
@Singleton
@Suppress("LongParameterList", "TooManyFunctions") // the sync pipeline's collaborators and its steps in order
class HealthConnectSyncer @Inject constructor(
    private val gateway: HealthConnectGateway,
    private val holder: DatabaseHolder,
    private val prefs: UserPreferences,
    private val clock: StrideClock,
    private val status: SyncStatus,
    private val recomputer: MetricsRecomputer,
    private val progress: PlanProgressRefresher,
    private val adapter: PlanAdapter,
    private val lock: SyncLock,
    @Dispatcher(StrideDispatchers.IO) private val io: CoroutineDispatcher
) {
    /** Demo mode was entered partway: stop before anything real reaches the demo database. */
    private class DemoEntered : Exception()

    /** One sync's reader, database and what it changed so far. */
    private inner class Session(
        val db: StrideDatabase,
        val reader: HealthConnectReader,
        val granted: Set<HealthConnectPermission>,
        /** The first day read. */
        val from: LocalDate
    ) {
        val changedIds = mutableSetOf<Long>()
        val newIds = mutableSetOf<Long>()

        /** Stored runs whose record is gone: another record of the same run takes over what the runner entered, before they go. */
        val goneIds = mutableSetOf<Long>()
        var changedFrom: String? = null
        val now: Instant = clock.now()

        fun note(activity: ActivityEntity) {
            changedFrom = listOfNotNull(changedFrom, activity.localDate).min()
        }
    }

    @Suppress("TooGenericExceptionCaught") // any failure must be reported; cancellation is rethrown
    suspend fun sync(): HealthSyncOutcome = lock.withLock {
        withContext(io) {
            // Settings that cannot be read: nothing is read or stored on a guess, and WorkManager tries again later.
            val settings = prefs.currentOrNull() ?: return@withContext HealthSyncOutcome.Failed(HealthConnectFailure.UNEXPECTED)
            if (!settings.healthConnectEnabled || settings.demoMode || holder.isDemo) return@withContext HealthSyncOutcome.Off
            try {
                read(settings)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (entered: DemoEntered) {
                StrideLog.w(TAG, "health connect read stopped: demo mode was entered", entered)
                HealthSyncOutcome.Off
            } catch (e: SecurityException) {
                // Only the type: a message could name what was being read.
                StrideLog.w(TAG, "health connect refused a read: ${e.javaClass.simpleName}")
                failed(HealthConnectFailure.NO_PERMISSION)
            } catch (e: Exception) {
                StrideLog.w(TAG, "health connect read failed: ${e.javaClass.simpleName}")
                failed(HealthConnectFailure.UNEXPECTED)
            }
        }
    }

    private suspend fun failed(reason: HealthConnectFailure): HealthSyncOutcome {
        prefs.setHealthConnectFailure(reason.name)
        return HealthSyncOutcome.Failed(reason)
    }

    private suspend fun read(settings: UserSettings): HealthSyncOutcome {
        val missing = when (gateway.availability()) {
            HealthConnectAvailability.AVAILABLE -> null
            HealthConnectAvailability.UPDATE_REQUIRED -> HealthConnectFailure.UPDATE_REQUIRED
            HealthConnectAvailability.UNAVAILABLE -> HealthConnectFailure.UNAVAILABLE
        }
        if (missing != null) return failed(missing)
        val client = gateway.client()
        val granted = HealthConnectPermission.of(client.permissionController.getGrantedPermissions())
        if (granted.none { it in HealthConnectPermission.SOURCES }) return failed(HealthConnectFailure.NO_PERMISSION)
        if (HealthConnectPermission.BACKGROUND !in granted && !gateway.isInForeground()) return HealthSyncOutcome.NotNow

        val db = holder.db
        val days = if (HealthConnectPermission.HISTORY in granted) {
            settings.syncWindowDays
        } else {
            // Reading further back than 30 days without the history permission is an error, not an empty result.
            minOf(settings.syncWindowDays, DAYS_WITHOUT_HISTORY)
        }
        val session = Session(
            db = db,
            reader = HealthConnectReader(client, granted, clock.zone()) { ensureStillOn(db) },
            granted = granted,
            from = clock.today().minusDays(days - 1L)
        )
        // Only a spinner: when done, the Garmin sync's own result shows again.
        val before = status.progress.value
        status.update(SyncProgress.Running(SyncPhase.CHECKING, 0, 1))
        try {
            var finished = false
            try {
                if (HealthConnectPermission.RUNS in granted) readRuns(session)
                if (HealthConnectPermission.RUNS in granted) readStrength(session)
                readWellness(session)
                finished = true
            } finally {
                // A read that stopped partway has stored some runs: compute those too, as they will not be read again.
                if (finished || session.changedFrom != null) {
                    status.update(SyncProgress.Running(SyncPhase.COMPUTING, 0, 1))
                    withContext(NonCancellable) { compute(session) }
                }
            }
        } finally {
            status.update(before)
        }
        prefs.setHealthConnectSynced(clock.now().epochSecond)
        return HealthSyncOutcome.Success(session.newIds.size)
    }

    private fun ensureStillOn(db: StrideDatabase) {
        if (holder.db !== db) throw DemoEntered()
    }

    /** The first moment of [day] here. */
    private fun startOf(day: LocalDate): Instant = day.atStartOfDay(clock.zone()).toInstant()

    /**
     * The changes since the last read, or null when everything must be read again: no token yet, different permissions,
     * a longer window, or an expired token.
     */
    private suspend fun Session.changesSince(cursor: HealthConnectCursor, scope: String): HealthChanges? {
        val token = cursor.token ?: return null
        val covered = cursor.from?.let(LocalDate::parse)?.let { !from.isBefore(it) } ?: false
        return if (cursor.scope == scope && covered) reader.changes(token) else null
    }

    private fun scopeOf(granted: Set<HealthConnectPermission>, relevant: Set<HealthConnectPermission>): String =
        HealthConnectPermission.entries.filter { it in granted && it in relevant }.joinToString(",") { it.name }

    // Runs

    private suspend fun readRuns(session: Session) {
        val cursor = prefs.healthConnectCursor(HealthConnectData.RUNS)
        val scope = scopeOf(session.granted, RUN_PERMISSIONS) + ALL_SPORTS
        val changes = session.changesSince(cursor, scope)
        if (changes == null) {
            // Different permissions: the runs already stored may gain heart rate, distance or speed.
            // Before other sports were read, the scope had no marker: the window is read once more, the runs in it are not.
            val permissions = cursor.scope?.removeSuffix(ALL_SPORTS)
            readAllRuns(session, scope, again = permissions != null && permissions != scope.removeSuffix(ALL_SPORTS))
        } else {
            readChangedRuns(session, changes)
            ensureStillOn(session.db)
            prefs.setHealthConnectCursor(HealthConnectData.RUNS, cursor.copy(token = changes.nextToken))
        }
    }

    private suspend fun readAllRuns(session: Session, scope: String, again: Boolean) {
        val token = session.reader.token(HealthConnectReader.RUN_RECORDS)
        val from = startOf(session.from)
        val found = session.reader.sessions(from, session.now)
        val ids = found.map { HealthImport.activityId(it.recordId) }.toSet()
        // Gone from Health Connect while no token was watching. Older rows than were read are left alone.
        val gone = session.db.activityDao().startedBetween(DataSource.HEALTH_CONNECT.name, from.epochSecond, session.now.epochSecond)
            .filter { it.id !in ids }
        importRuns(session, found, again, gone)
        ensureStillOn(session.db)
        prefs.setHealthConnectCursor(HealthConnectData.RUNS, HealthConnectCursor(token, scope, session.from.toString()))
    }

    private suspend fun readChangedRuns(session: Session, changes: HealthChanges) {
        val dao = session.db.activityDao()
        val records = changes.records.filterIsInstance<ExerciseSessionRecord>().filter { it.metadata.id !in changes.deletedIds }
        val runs = records.mapNotNull(session.reader::session).associateBy { it.recordId }.toMutableMap()
        // Deleted, or changed to a sport that is not read.
        val gone = changes.deletedIds + records.map { it.metadata.id }.filter { it !in runs }
        val goneRuns = gone.mapNotNull { dao.get(HealthImport.activityId(it)) }
        goneRuns.forEach { stored ->
            // Another app's record of the same session was left out because of this one.
            val start = Instant.ofEpochSecond(stored.startEpochSec)
            val end = start.plusSeconds(stored.durationSec.toLong())
            session.reader.sessions(maxOf(startOf(session.from), start.minus(AROUND)), maxOf(end, start.plus(AROUND)))
                .filter { it.recordId !in gone }
                .forEach { runs.putIfAbsent(it.recordId, it) }
        }
        session.reader.sessions(startOf(maxOf(session.from, clock.today().minusDays(1))), session.now).forEach { runs[it.recordId] = it }
        importRuns(session, runs.values.filter { it.startMs >= startOf(session.from).toEpochMilli() }, again = true, gone = goneRuns)
    }

    /**
     * Stores [found], newest first. A run already stored is only read again when it was edited, or with [again]: a
     * first read of a long history that was cut short carries on where it stopped. The [gone] runs are removed last: one
     * that another record in [found] replaces hands over how it felt, its race answer, conditions and fuel first.
     */
    private suspend fun importRuns(session: Session, found: List<HealthSession>, again: Boolean, gone: List<ActivityEntity>) {
        val dao = session.db.activityDao()
        session.goneIds += gone.map { it.id }
        val recent = startOf(clock.today().minusDays(1)).toEpochMilli()
        found.sortedByDescending { it.startMs }.forEachIndexed { i, run ->
            status.update(SyncProgress.Running(SyncPhase.IMPORTING, i, found.size))
            val stored = dao.get(HealthImport.activityId(run.recordId))
            val complete = !again && run.startMs < recent && stored != null && unchanged(stored, run)
            if (!complete && stored?.usesDenied(session.granted) != true) importRun(session, run, stored)
        }
        gone.filter { dao.get(it.id) != null }.forEach { remove(session, it) }
    }

    /** It holds data that may no longer be read: reading it again would lose that, so it stays as it was read. */
    private fun ActivityEntity.usesDenied(granted: Set<HealthConnectPermission>): Boolean = when {
        distanceM > 0 && HealthConnectPermission.DISTANCE !in granted -> true
        avgHr != null && HealthConnectPermission.HEART_RATE !in granted -> true
        else -> maxSpeedMps != null && HealthConnectPermission.SPEED !in granted
    }

    private fun unchanged(stored: ActivityEntity, run: HealthSession): Boolean {
        val summary = HealthImport.read(run, emptyList(), emptyList(), emptyList()).activity.toEntity(clock.zone())
        return summary == stored.copy(
            distanceM = summary.distanceM,
            avgHr = summary.avgHr,
            maxHr = summary.maxHr,
            avgSpeedMps = summary.avgSpeedMps,
            maxSpeedMps = summary.maxSpeedMps,
            hasStreams = summary.hasStreams
        )
    }

    private suspend fun importRun(session: Session, run: HealthSession, stored: ActivityEntity?) {
        val reader = session.reader
        val distances = reader.distances(run)
        // Without heart rate and speed first: a run Garmin already has needs no more reads.
        val summary = HealthImport.read(run, distances, emptyList(), emptyList()).activity
        val others = session.db.activityDao().startedBetween(
            summary.startEpochSec - LONGEST_SESSION_SEC,
            summary.startEpochSec + maxOf(summary.durationSec.toLong(), FitImport.SAME_START_TOLERANCE_SEC.toLong())
        ).filter { it.id != summary.id }
        val same = others.map { it.toModel() }.filter { HealthImport.isSameSession(it, summary) }
        val other = same.firstOrNull { it.source != DataSource.HEALTH_CONNECT }
        val full = if (other == null) HealthImport.read(run, distances, reader.heartRate(run), reader.speed(run)) else null
        ensureStillOn(session.db)
        if (full == null || same.any { it.id !in session.goneIds && HealthImport.keepsStored(it, full.activity) }) {
            stored?.let { remove(session, it) }
        } else {
            store(session, full, stored, others.filter { o -> same.any { it.id == o.id } })
        }
    }

    private suspend fun store(session: Session, run: HealthRun, stored: ActivityEntity?, weaker: List<ActivityEntity>) {
        val db = session.db
        val entity = run.activity.toEntity(clock.zone())
        val streams = run.streams?.toEntity()
        if (weaker.isEmpty() && entity == stored && sameSamples(streams, db.streamDao().get(entity.id))) return
        db.withTransaction {
            db.activityDao().upsert(listOf(entity))
            if (streams == null) db.streamDao().delete(entity.id) else db.streamDao().upsert(streams)
            weaker.forEach { db.replaceActivity(it.id, entity.id) }
        }
        // The day an edited run moved from is rewritten too.
        (weaker + listOfNotNull(stored, entity)).forEach(session::note)
        session.changedIds += entity.id
        if (stored == null && weaker.isEmpty() && run.activity.sport.isRun) session.newIds += entity.id
    }

    private fun sameSamples(a: StreamEntity?, b: StreamEntity?): Boolean =
        a == b &&
            a?.heartRate.contentEquals(b?.heartRate) &&
            a?.speedMps.contentEquals(b?.speedMps) &&
            a?.distanceM.contentEquals(b?.distanceM)

    private suspend fun remove(session: Session, stored: ActivityEntity) {
        ensureStillOn(session.db)
        session.db.withTransaction { session.db.deleteActivity(stored.id) }
        session.note(stored)
    }

    // Strength (RVP)

    /**
     * Which recent days had a strength session, read again each time: the scheduler looks at this week only. Those
     * the sync also stores as activities count towards total load there, never here.
     */
    private suspend fun readStrength(session: Session) {
        val from = maxOf(session.from, clock.today().minusDays(STRENGTH_DAYS))
        val found = session.reader.strength(startOf(from), session.now).filter { it.date >= from.toString() }
        ensureStillOn(session.db)
        session.db.strengthDao().replaceRecordedSince(from.toString(), found)
    }

    // Resting HR, HRV and sleep

    private suspend fun readWellness(session: Session) {
        val types = HealthConnectReader.wellnessRecords(session.granted)
        if (types.isEmpty()) return
        val cursor = prefs.healthConnectCursor(HealthConnectData.WELLNESS)
        val scope = scopeOf(session.granted, WELLNESS_PERMISSIONS)
        val changes = session.changesSince(cursor, scope)
        val next = if (changes == null) {
            HealthConnectCursor(session.reader.token(types), scope, session.from.toString()).also { storeDays(session, session.from) }
        } else {
            // A deletion only gives an id, not its day: read the window again.
            val from = if (changes.deletedIds.isNotEmpty()) {
                session.from
            } else {
                // A night also decides which HRV the day before it gets.
                changes.records.mapNotNull(session.reader::wellnessDate).minOrNull()?.let { LocalDate.parse(it).minusDays(1) }
            }
            from?.let { storeDays(session, maxOf(it, session.from)) }
            cursor.copy(token = changes.nextToken)
        }
        ensureStillOn(session.db)
        prefs.setHealthConnectCursor(HealthConnectData.WELLNESS, next)
    }

    /** Merges Health Connect's days from [from] on into the stored ones; days it no longer has lose its values. */
    private suspend fun storeDays(session: Session, from: LocalDate) {
        val dao = session.db.wellnessDao()
        val read = HealthConnectPermission.entries.filter { it in session.granted }.mapNotNull(FIELDS::get).toSet()
        val health = session.reader.days(startOf(from), session.now).filterKeys { it >= from.toString() }
        ensureStillOn(session.db)
        session.db.withTransaction {
            val stored = dao.between(from.toString(), LAST_DATE).associateBy { it.date }
            (health.keys + stored.keys).forEach { date ->
                val before = stored[date]
                val after = mergeHealthDay(date, before, health[date], read)
                when {
                    after == before -> Unit
                    after == null -> dao.delete(date)
                    else -> dao.upsert(listOf(after))
                }
            }
        }
    }

    // Afterwards, as the Garmin sync does

    private suspend fun compute(session: Session) {
        ensureStillOn(session.db)
        recomputer.recompute(session.changedIds, session.changedFrom ?: clock.today().toString())
        bestEffort("plan progress refresh") { progress.refresh() }
        bestEffort("plan adaptation") { adapter.afterSync() }
    }

    /** Plan steps never fail a read that stored data. */
    @Suppress("TooGenericExceptionCaught") // best effort; cancellation is rethrown
    private suspend fun bestEffort(what: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            StrideLog.w(TAG, "$what failed", e)
        }
    }

    companion object {
        private const val TAG = "HealthConnect"

        /** Days read without the history permission: inside the 30 days, with the night before the first one. */
        const val DAYS_WITHOUT_HISTORY = 29

        /** Marks a cursor whose window was read with every sport, not only runs. */
        private const val ALL_SPORTS = "+ALL_SPORTS"

        /** Days of strength sessions read: this week and the one before. */
        private const val STRENGTH_DAYS = 13L

        private const val LAST_DATE = "9999-12-31"
        private val AROUND: Duration = Duration.ofMinutes(5)

        private val RUN_PERMISSIONS = setOf(
            HealthConnectPermission.RUNS,
            HealthConnectPermission.DISTANCE,
            HealthConnectPermission.HEART_RATE,
            HealthConnectPermission.SPEED,
            HealthConnectPermission.HISTORY
        )
        private val WELLNESS_PERMISSIONS = setOf(
            HealthConnectPermission.RESTING_HR,
            HealthConnectPermission.HRV,
            HealthConnectPermission.SLEEP,
            HealthConnectPermission.HISTORY
        )
        private val FIELDS = mapOf(
            HealthConnectPermission.RESTING_HR to HealthField.RESTING_HR,
            HealthConnectPermission.HRV to HealthField.HRV,
            HealthConnectPermission.SLEEP to HealthField.SLEEP
        )
    }
}
