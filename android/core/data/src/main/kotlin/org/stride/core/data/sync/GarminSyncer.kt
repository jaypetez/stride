package org.stride.core.data.sync

import androidx.room.withTransaction
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.common.StrideLog
import org.stride.core.common.StrideResult
import org.stride.core.data.healthconnect.deleteActivity
import org.stride.core.data.healthconnect.orStored
import org.stride.core.data.healthconnect.replaceHealthRuns
import org.stride.core.data.metrics.MetricsRecomputer
import org.stride.core.data.plan.PlanAdapter
import org.stride.core.data.plan.PlanProgressRefresher
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.StrideDatabase
import org.stride.core.database.entity.ActivityEntity
import org.stride.core.database.entity.SyncStateEntity
import org.stride.core.database.localDate
import org.stride.core.database.toEntity
import org.stride.core.database.toModel
import org.stride.core.datastore.UserPreferences
import org.stride.core.garmin.GarminClient
import org.stride.core.garmin.GarminError
import org.stride.core.garmin.dateWindows
import org.stride.core.garmin.fit.FitParser
import org.stride.core.model.Activity
import org.stride.core.model.DataSource
import org.stride.core.shared.fit.FitRoutes

/** What the worker should do next. */
sealed interface SyncOutcome {
    data class Success(val newActivities: Int) : SyncOutcome

    /** Transient (network, 429, 5xx): WorkManager retries with backoff. */
    data class Retry(val reason: SyncFailure) : SyncOutcome

    /** Permanent until the user acts (missing or rejected key). */
    data class Stop(val reason: SyncFailure) : SyncOutcome
}

/**
 * Pulls Garmin data straight onto the phone (MVP-008):
 * 1. **Incremental:** the last few days, so new runs appear first.
 * 2. **Backfill:** newest-first ≤ 28-day windows back to the configured window
 *    (default 180 days), resuming from a cursor stored in Room after each window.
 * 3. **FIT:** laps, streams and the GPS route (MAP-010, [FitRoutes]) for runs that don't have streams yet. One that fails is
 *    tried again less and less often, then only from the run page ([FitRetry], [retryDetails]).
 *    Runs imported before routes existed get one when their FIT file is next downloaded.
 *
 * Metrics are recomputed after the incremental week and after each backfill window from
 * summary-level load (MVP-024), so Fitness fills in while the sync is still running; a final
 * recompute after the FIT downloads refines them with streams.
 * Every write is an idempotent upsert, so re-running a window never duplicates. A run already read from Health Connect
 * (INTEG-015) is replaced by Garmin's, which has the FIT file.
 *
 * After the final recompute the saved plan's progress is re-matched (PLAN-062), then the plan adaptation loop runs
 * (PLAN-063: VDOT checkpoint, breaks, today's readiness). Both steps are idempotent and best effort.
 *
 * Runs are serialised by [SyncLock], and every run settles the status
 * (`Succeeded`, `Failed`, or `Idle` when cancelled), never a stuck `Running` (AUD-026).
 */
@Singleton
@Suppress("LongParameterList") // the sync pipeline's collaborators, each faked separately in tests
class GarminSyncer @Inject constructor(
    private val client: GarminClient,
    private val holder: DatabaseHolder,
    private val prefs: UserPreferences,
    private val clock: StrideClock,
    private val status: SyncStatus,
    private val recomputer: MetricsRecomputer,
    private val progress: PlanProgressRefresher,
    private val adapter: PlanAdapter,
    private val lock: SyncLock,
    @Dispatcher(StrideDispatchers.IO) private val io: CoroutineDispatcher
) : RunDetailsLoader {
    /** Measures the downloads; tests put virtual time here. */
    internal var timeSource: TimeSource = TimeSource.Monotonic

    private class Abort(val error: GarminError) : Exception()

    /** Demo mode was entered partway (#882): stop before anything of the real sync reaches the demo database. */
    private class DemoEntered : Exception()

    /** Runs one sync. Concurrent calls queue on [SyncLock] and run one after another. */
    @Suppress("TooGenericExceptionCaught") // any failure must settle the status; cancellation is rethrown
    suspend fun sync(): SyncOutcome = lock.withLock {
        withContext(io) {
            try {
                runSync()
            } catch (cancelled: CancellationException) {
                // A stopped worker or dropped network (#917): what this sync stored since its last recompute (FIT
                // streams, a backfill window) is only noted in memory, and the next sync would not compute it again.
                withContext(NonCancellable) { recomputeWhatWasImported() }
                throw cancelled
            } catch (entered: DemoEntered) {
                // Not a failure: the next sync out of demo mode resumes the backfill from the real cursor.
                StrideLog.w(TAG, "sync stopped: demo mode was entered", entered)
                SyncOutcome.Success(0)
            } catch (abort: Abort) {
                StrideLog.w(TAG, "sync stopped: ${abort.error}")
                recomputeWhatWasImported()
                failure(abort.error)
            } catch (e: Exception) {
                // Zip, Room, date-parse… failures: report them instead of spinning forever.
                StrideLog.w(TAG, "sync failed unexpectedly", e)
                recomputeWhatWasImported()
                // Persist the reason (AUD-032) so it survives process death; a broken store must not mask the failure.
                runCatching { prefs.setLastSyncFailure(SyncFailure.UNEXPECTED.name) }
                status.update(SyncProgress.Failed(SyncFailure.UNEXPECTED))
                SyncOutcome.Retry(SyncFailure.UNEXPECTED)
            } finally {
                // Cancelled (or anything that skipped the branches above): never leave the spinner on.
                if (status.progress.value is SyncProgress.Running) status.update(SyncProgress.Idle)
            }
        }
    }

    @Suppress("CyclomaticComplexMethod", "LongMethod") // one linear sync sequence; splitting hides the order of steps
    private suspend fun runSync(): SyncOutcome {
        val settings = prefs.current()
        if (settings.demoMode || holder.isDemo) return SyncOutcome.Success(0)
        val db = holder.db
        val today = clock.today()
        val target = today.minusDays(settings.syncWindowDays - 1L)
        val stored = db.syncStateDao().get()
        val state = when {
            stored == null -> SyncStateEntity(
                backfillTargetDate = target.toString(),
                backfillCursorDate = null,
                backfillComplete = false,
                lastSuccessEpochSec = null
            )

            // The user widened the sync window: resume the backfill further back.
            stored.backfillTargetDate?.let(LocalDate::parse)?.isAfter(target) == true ->
                stored.copy(backfillTargetDate = target.toString(), backfillComplete = false)

            // Still importing: aim for today's window. After a shorter one was chosen, the older target would read as reached
            // once the backfill completes, and widening the window again would fetch nothing.
            !stored.backfillComplete -> stored.copy(backfillTargetDate = target.toString())

            else -> stored
        }
        db.syncStateDao().upsert(state)

        val changes = ChangeTracker()

        // 1. Incremental: the recent week (cheap; catches edits and late uploads), reaching back to the day before the
        // last successful sync after a longer gap, so no run between the two syncs is skipped (#869).
        status.update(SyncProgress.Running(SyncPhase.CHECKING, 0, 1))
        val lastSuccessDay = state.lastSuccessEpochSec
            ?.let { Instant.ofEpochSecond(it).atZone(clock.zone()).toLocalDate() }
        // A sync that never finished stored no success, yet its incremental week reached its own day, after which the
        // backfill only goes further back (#920). Its newest Garmin activity bounds that day from below; none: the window.
        val lastFetchedDay = when {
            lastSuccessDay != null -> lastSuccessDay
            stored == null -> null
            else -> db.activityDao().newestFrom(DataSource.GARMIN.name)?.localDate?.let(LocalDate::parse) ?: target
        }
        val sinceLastSync = lastFetchedDay?.minusDays(1) ?: today
        val recentStart = maxOf(target, minOf(today.minusDays(INCREMENTAL_DAYS - 1L), sinceLastSync))
        // Oldest first: cut short, the newest stored run then still marks how far the fetch got (lastFetchedDay above).
        dateWindows(recentStart, today, WINDOW_DAYS).asReversed().forEach { w -> fetchWindow(db, w.start, w.end, changes) }
        // Summary-level load (duration + HR) needs no FIT file: show fitness now (MVP-024).
        recomputeCheckpoint(changes)

        // 2. Backfill, resumable.
        if (!state.backfillComplete) {
            val cursor = state.backfillCursorDate?.let(LocalDate::parse) ?: recentStart
            val windows = dateWindows(target, cursor.minusDays(1), WINDOW_DAYS)
            windows.forEachIndexed { i, w ->
                status.update(SyncProgress.Running(SyncPhase.IMPORTING, i, windows.size))
                fetchWindow(db, w.start, w.end, changes)
                db.syncStateDao().upsert(state.copy(backfillCursorDate = w.start.toString(), backfillComplete = w.start <= target))
                // At most one recompute per window, so fitness fills in as older runs arrive.
                recomputeCheckpoint(changes)
            }
            db.syncStateDao().upsert(
                (db.syncStateDao().get() ?: state).copy(backfillCursorDate = target.toString(), backfillComplete = true)
            )
        }

        // 3. FIT files for runs without streams.
        fetchMissingDetails(db, changes)

        // Final pass: FIT streams refine the summary-level metrics computed above.
        ensureStillOn(db)
        status.update(SyncProgress.Running(SyncPhase.COMPUTING, 0, 1))
        val (ids, from) = changes.drain()
        // Without a checkpoint recompute, a null date keeps the old full rebuild; otherwise only what FIT changed.
        recomputer.recompute(changedActivityIds = ids, fromDate = (from ?: today.takeIf { changes.checkpoints > 0 })?.toString())
        // PLAN-062: match the saved plan to the runs now that their metrics are final.
        refreshPlanProgress()
        // PLAN-063: then adapt the plan (checkpoint raise, breaks) from the progress just stored.
        adaptPlan()
        val newIds = changes.newIds
        val now = clock.now().epochSecond
        db.syncStateDao().upsert((db.syncStateDao().get() ?: state).copy(lastSuccessEpochSec = now))
        prefs.setLastSync(now)
        prefs.setGarminKeyRejected(false)
        prefs.setLastSyncFailure(null)
        status.update(SyncProgress.Succeeded(now, newIds.size))
        return SyncOutcome.Success(newIds.size)
    }

    /**
     * Newest first, but files that failed before come last, wait longer each time and are given up on ([FitRetry]).
     *
     * A lost connection says little about a file: it costs none of its tries, and the file steps behind the others for the
     * next sync. Only one that gets no answer time after time is given up on too ([FitRetry.MAX_UNANSWERED]). A server error
     * does count, as Garmin had just listed the runs, unless [MAX_OUTAGES] files in a row got no answer: then Garmin is down.
     * Of those only the last counts, so the next sync asks for another file in its place.
     *
     * A signal that drops now and then does not end the downloads, but no more than [MAX_LOST_TIME] of a sync goes into
     * files that did not come, the client's own retries included: the plan and the end of the sync come after this, and
     * WorkManager stops a worker after 10 minutes.
     */
    private suspend fun fetchMissingDetails(db: StrideDatabase, changes: ChangeTracker) {
        val memory = prefs.syncMemory
        val missing = FitRetry.queue(
            db.activityDao().idsMissingStreams(RUN_SPORTS),
            memory.fitFailures.first(),
            clock.now().epochSecond,
            memory.fitUnanswered.first()
        )
        var outages = 0
        var lost = Duration.ZERO
        // Files a server error was the answer for, until the next answer tells whether Garmin itself is down.
        val refused = mutableListOf<Long>()
        try {
            for ((i, id) in missing.withIndex()) {
                status.update(SyncProgress.Running(SyncPhase.DETAILS, i, missing.size))
                val asked = timeSource.markNow()
                val error = fetchDetails(db, id)
                if (error?.isFatal() == true) throw Abort(error)
                when (error) {
                    null -> db.activityDao().get(id)?.let { e -> changes.note(listOf(e.toModel()), newIds = setOf(id)) }
                    is GarminError.Network -> memory.noteFitUnanswered(id, clock.now().epochSecond)
                    else -> refused += id
                }
                if (error is GarminError.Network || error is GarminError.Server) {
                    outages++
                    lost += asked.elapsedNow().coerceAtMost(MAX_DOWNLOAD)
                } else {
                    outages = 0
                    noteFailures(refused)
                }
                val down = outages == MAX_OUTAGES
                if (down) refused.retainAll { it == id }
                // Stop while one more could still take its full time.
                if (down || lost + MAX_DOWNLOAD > MAX_LOST_TIME) break
            }
        } finally {
            // Also when Garmin asks to wait or the worker is stopped: those files did fail.
            withContext(NonCancellable) { noteFailures(refused) }
        }
    }

    private suspend fun noteFailures(ids: MutableList<Long>) {
        while (ids.isNotEmpty()) prefs.syncMemory.noteFitFailure(ids.removeAt(0), clock.now().epochSecond)
    }

    /** Downloads one run's FIT file and stores its laps, streams and route; the error when there is no file to read. */
    private suspend fun fetchDetails(db: StrideDatabase, id: Long): GarminError? {
        val fit = withTimeoutOrNull(MAX_DOWNLOAD) { client.fitFile(id) } ?: return GarminError.Network("too slow")
        val bytes = when (fit) {
            is StrideResult.Err -> return fit.error
            is StrideResult.Ok -> fit.value
        }
        // Only runs are fetched, so a FIT file without a session message still gets run cadence.
        val run = when (val parsed = FitParser.parse(bytes, id, fallbackIsRun = true)) {
            // An unparseable FIT is skipped: summary-level metrics still work.
            is StrideResult.Err -> {
                StrideLog.w(TAG, "skipped an unreadable FIT file: ${parsed.error}")
                return GarminError.Parse("fit")
            }

            is StrideResult.Ok -> parsed.value
        }
        ensureStillOn(db)
        val route = FitRoutes.from(run)
        db.withTransaction {
            db.lapDao().replace(id, run.laps.map { it.toEntity() })
            db.streamDao().upsert(run.streams.toEntity())
            // No GPS (treadmill, indoor): no route row, and none left from an earlier import.
            if (route != null) db.routeDao().upsert(route.toEntity()) else db.routeDao().delete(id)
            db.activityDao().markHasStreams(id)
        }
        prefs.syncMemory.clearFitFailure(id)
        return null
    }

    @Suppress("TooGenericExceptionCaught") // any failure is an answer for the run page; cancellation is rethrown
    override suspend fun retryDetails(activityId: Long): DetailsRetry = lock.withLock {
        withContext(io) {
            if (prefs.current().demoMode || holder.isDemo) return@withContext DetailsRetry.UNAVAILABLE
            try {
                retry(holder.db, activityId)
            } catch (cancelled: CancellationException) {
                // The page was left. As for a cancelled sync: streams just stored must still be computed.
                withContext(NonCancellable) { recomputeWhatWasImported() }
                throw cancelled
            } catch (e: Exception) {
                StrideLog.w(TAG, "a run's detail could not be fetched", e)
                DetailsRetry.UNAVAILABLE
            }
        }
    }

    private suspend fun retry(db: StrideDatabase, id: Long): DetailsRetry {
        // Gone, or fetched by a sync this waited for.
        val stored = db.activityDao().get(id) ?: return DetailsRetry.UNAVAILABLE
        if (stored.hasStreams) return DetailsRetry.LOADED
        prefs.syncMemory.startFitOver(id)
        return when (fetchDetails(db, id)) {
            null -> {
                ensureStillOn(db)
                recomputer.recompute(setOf(id), stored.localDate)
                refreshPlanProgress()
                DetailsRetry.LOADED
            }

            GarminError.KeyMissing -> DetailsRetry.KEY

            GarminError.KeyInvalid -> {
                prefs.setGarminKeyRejected(true)
                DetailsRetry.KEY
            }

            is GarminError.Network -> {
                prefs.syncMemory.noteFitUnanswered(id, clock.now().epochSecond)
                DetailsRetry.OFFLINE
            }

            is GarminError.RateLimited -> DetailsRetry.BUSY

            else -> {
                prefs.syncMemory.noteFitFailure(id, clock.now().epochSecond)
                DetailsRetry.UNAVAILABLE
            }
        }
    }

    /** Throws [DemoEntered] once the holder no longer serves [db], the real database this sync started on. */
    private fun ensureStillOn(db: StrideDatabase) {
        if (holder.db !== db) throw DemoEntered()
    }

    /** Fetches one window into [db], the database the sync started on, never whichever one the holder serves now. */
    private suspend fun fetchWindow(db: StrideDatabase, start: LocalDate, end: LocalDate, changes: ChangeTracker) {
        ensureStillOn(db)
        val activities = when (val r = client.activities(start, end)) {
            is StrideResult.Err -> throw Abort(r.error)
            is StrideResult.Ok -> r.value
        }
        val wellness = when (val r = client.wellness(start, end)) {
            is StrideResult.Err -> throw Abort(r.error)
            is StrideResult.Ok -> r.value
        }
        // Before the look-up too: it reads the database, which closes soon after a switch.
        ensureStillOn(db)
        val deleted = deletedOnGarmin(db, start, end, activities.map { it.id }.toSet())
        ensureStillOn(db)
        val existing = db.activityDao().existingIds(activities.map { it.id }).toSet()
        val stored = existing.mapNotNull { db.activityDao().get(it) }.associateBy { it.id }
        // Keep hasStreams for activities we already decoded.
        val withStreamFlag = activities.map { a ->
            if (a.id in existing) a.copy(hasStreams = stored[a.id]?.hasStreams ?: false) else a
        }
        val entities = withStreamFlag.map { it.toEntity(clock.zone()) }
        // A stored activity edited on Garmin since (time, distance, HR, sport, name) is recomputed too (#919).
        val edited = entities.mapNotNull { e -> stored[e.id]?.takeIf { it != e } }
        val replaced = db.withTransaction {
            deleted.forEach { db.deleteActivity(it.id) }
            db.activityDao().upsert(entities)
            // A day re-fetched while one Health endpoint failed (and was skipped) has nulls for that endpoint's
            // fields; keep what an earlier sync stored for them instead of erasing it (#918).
            val storedWellness = db.wellnessDao().between(start.toString(), end.toString()).associateBy { it.date }
            db.wellnessDao().upsert(wellness.map { it.toEntity().orStored(storedWellness[it.date]) })
            db.replaceHealthRuns(activities)
        }
        changes.note(
            // The day an edited activity moved from, or a deleted one was on, is rewritten too.
            activities + (edited + deleted).map { it.toModel() } + replaced,
            newIds = activities.map { it.id }.filterNot { it in existing }.toSet(),
            editedIds = edited.map { it.id }.toSet()
        )
    }

    /**
     * The stored Garmin activities in the window that the athlete deleted on Garmin (#1141). Missing from the list is
     * not enough: a malformed entry is skipped and an activity can sit on a neighbouring day. Only a 404 for the
     * activity itself counts.
     */
    private suspend fun deletedOnGarmin(db: StrideDatabase, start: LocalDate, end: LocalDate, listed: Set<Long>): List<ActivityEntity> {
        val missing = db.activityDao().between(start.toString(), end.toString())
            .filter { it.source == DataSource.GARMIN.name && it.id !in listed }
        val deleted = mutableListOf<ActivityEntity>()
        for (activity in missing.take(MAX_DELETION_CHECKS)) {
            val error = (client.activityDetail(activity.id) as? StrideResult.Err)?.error
            if (error == GarminError.Http(HTTP_NOT_FOUND)) deleted += activity
            // Throttled or a rejected key: the rest is checked by a later sync.
            if (error?.isFatal() == true) break
        }
        return deleted
    }

    /**
     * Mid-sync recompute (MVP-024): refreshes per-activity metrics and the daily load series for
     * what changed since the last checkpoint, so Fitness renders long before the backfill and FIT
     * downloads finish. Skipped when nothing changed, so the work stays bounded by the window count.
     */
    private suspend fun recomputeCheckpoint(changes: ChangeTracker) {
        if (holder.isDemo) throw DemoEntered()
        if (!changes.dirty) return
        val (ids, from) = changes.drain()
        recomputer.recompute(changedActivityIds = ids, fromDate = from?.toString())
        changes.checkpoints++
    }

    /** What changed since the last recompute, plus the cumulative new ids for the outcome. */
    private inner class ChangeTracker {
        val newIds = mutableSetOf<Long>()
        private val pendingIds = mutableSetOf<Long>()
        private var pendingFrom: LocalDate? = null
        var checkpoints = 0

        val dirty: Boolean get() = pendingFrom != null

        /** [editedIds] are recomputed like [newIds] but not counted as new runs. */
        fun note(activities: List<Activity>, newIds: Set<Long>, editedIds: Set<Long> = emptySet()) {
            this.newIds += newIds
            pendingIds += newIds
            pendingIds += editedIds
            activities.forEach { a ->
                val d = LocalDate.parse(a.localDate(clock.zone()))
                if (pendingFrom?.let { d < it } != false) pendingFrom = d
            }
        }

        /** Returns and clears the pending ids and earliest changed date. */
        fun drain(): Pair<Set<Long>, LocalDate?> {
            val drained = pendingIds.toSet() to pendingFrom
            pendingIds.clear()
            pendingFrom = null
            return drained
        }
    }

    /**
     * A sync that stops partway (failed or cancelled) has already saved some runs. Compute their metrics anyway so
     * Today and Fitness reflect them instead of staying empty until a fully clean sync.
     */
    @Suppress("TooGenericExceptionCaught") // best effort: never mask the original failure
    private suspend fun recomputeWhatWasImported() {
        if (holder.isDemo) return
        try {
            recomputer.recompute(changedActivityIds = null, fromDate = null)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            StrideLog.w(TAG, "recompute after a failed sync also failed", e)
        }
    }

    /** Plan progress is best effort: a matcher failure is logged and never fails a sync that imported data. */
    @Suppress("TooGenericExceptionCaught") // best effort; cancellation is rethrown
    private suspend fun refreshPlanProgress() {
        try {
            progress.refresh()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            StrideLog.w(TAG, "plan progress refresh failed", e)
        }
    }

    /** The adaptation loop is best effort too: a failure is logged and the plan stays as it was. */
    @Suppress("TooGenericExceptionCaught") // best effort; cancellation is rethrown
    private suspend fun adaptPlan() {
        try {
            adapter.afterSync()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            StrideLog.w(TAG, "plan adaptation failed; the plan is unchanged", e)
        }
    }

    private suspend fun failure(error: GarminError): SyncOutcome {
        val (outcome, reason) = when (error) {
            GarminError.KeyMissing -> SyncOutcome.Stop(SyncFailure.KEY_MISSING) to SyncFailure.KEY_MISSING

            GarminError.KeyInvalid -> {
                prefs.setGarminKeyRejected(true)
                SyncOutcome.Stop(SyncFailure.KEY_INVALID) to SyncFailure.KEY_INVALID
            }

            is GarminError.Network -> SyncOutcome.Retry(SyncFailure.OFFLINE) to SyncFailure.OFFLINE

            is GarminError.RateLimited -> SyncOutcome.Retry(SyncFailure.RATE_LIMITED) to SyncFailure.RATE_LIMITED

            is GarminError.Server -> SyncOutcome.Retry(SyncFailure.SERVER) to SyncFailure.SERVER

            is GarminError.Http, is GarminError.Parse -> SyncOutcome.Retry(SyncFailure.UNEXPECTED) to SyncFailure.UNEXPECTED
        }
        prefs.setLastSyncFailure(reason.name)
        status.update(SyncProgress.Failed(reason))
        return outcome
    }

    private fun GarminError.isFatal() = this == GarminError.KeyInvalid || this == GarminError.KeyMissing || this is GarminError.RateLimited

    companion object {
        private const val TAG = "GarminSyncer"
        const val WINDOW_DAYS = 28
        const val INCREMENTAL_DAYS = 7

        /** Detail downloads in a row that find no connection or a broken Garmin before the sync stops asking. An engineering default. */
        const val MAX_OUTAGES = 3

        /** The longest one detail download may take, retries included. An engineering default. */
        val MAX_DOWNLOAD = 100.seconds

        /** The most time one sync spends on detail downloads that fail for want of an answer. An engineering default. */
        val MAX_LOST_TIME = 5.minutes

        /** Requests one window may spend on finding deleted activities, so an odd answer cannot flood Garmin. */
        const val MAX_DELETION_CHECKS = 20
        private const val HTTP_NOT_FOUND = 404
        val RUN_SPORTS = listOf("RUN", "TRAIL_RUN", "TREADMILL_RUN")
    }
}
