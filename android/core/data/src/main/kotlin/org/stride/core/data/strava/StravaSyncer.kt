package org.stride.core.data.strava

import androidx.annotation.StringRes
import androidx.room.withTransaction
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.datetime.toKotlinTimeZone
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.common.StrideLog
import org.stride.core.common.StrideResult
import org.stride.core.data.R
import org.stride.core.data.healthconnect.deleteActivity
import org.stride.core.data.metrics.MetricsRecomputer
import org.stride.core.data.plan.PlanAdapter
import org.stride.core.data.plan.PlanProgressRefresher
import org.stride.core.data.sync.SyncLock
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.StrideDatabase
import org.stride.core.database.toEntity
import org.stride.core.database.toModel
import org.stride.core.datastore.SecretStore
import org.stride.core.datastore.StravaApp
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.Activity
import org.stride.core.model.DataSource
import org.stride.core.shared.fit.FitImport
import org.stride.core.shared.strava.StravaActivityLoad
import org.stride.core.shared.strava.StravaAuth
import org.stride.core.shared.strava.StravaImport
import org.stride.core.shared.strava.StravaTokens
import org.stride.core.strava.StravaClient
import org.stride.core.strava.StravaError

/** Why the last Strava sync failed. Persisted by name (`UserSettings.stravaFailure`). */
enum class StravaFailure(@StringRes val messageRes: Int) {
    /** The grant was revoked, or the app's id or secret is wrong: connect again. */
    UNAUTHORIZED(R.string.strava_failure_unauthorized),
    RATE_LIMITED(R.string.strava_failure_rate_limited),
    OFFLINE(R.string.strava_failure_offline),
    UNEXPECTED(R.string.strava_failure_unexpected);

    companion object {
        fun fromName(name: String?): StravaFailure? = entries.firstOrNull { it.name == name }

        fun of(error: StravaError): StravaFailure = when (error) {
            StravaError.Unauthorized -> UNAUTHORIZED
            StravaError.RateLimited -> RATE_LIMITED
            is StravaError.Network -> OFFLINE
            is StravaError.Http, is StravaError.Parse -> UNEXPECTED
        }
    }
}

sealed interface StravaSyncOutcome {
    data class Success(val newRuns: Int) : StravaSyncOutcome

    /** Not connected, or demo mode is on: nothing was read (expired Strava rows were still swept). */
    data object Off : StravaSyncOutcome

    data class Failed(val reason: StravaFailure) : StravaSyncOutcome
}

/**
 * Syncs the runner's Strava activities (INTEG-016) into the same Room rows the Garmin sync writes, then runs the same
 * recompute, plan matching and adaptation. Read-only on Strava's side. Strava's API terms shape every step:
 *
 * 1. **Tokens** are refreshed an hour before they expire; Strava may rotate the refresh token, so the answer is stored.
 * 2. **Read** the activities since the last one seen, but always the whole 7-day retention window, so an edit or a
 *    deletion on Strava within it is seen; the first sync reads the sync window so fitness has a history. A run another
 *    source also recorded is skipped ([StravaImport.duplicateOf]), and a stored Strava copy of it is deleted. Streams are
 *    read only for runs still inside the window.
 * 3. **Recompute**, so every stored Strava run has its load.
 * 4. **Sweep** (always, even when the read failed or Strava is disconnected): Strava runs older than 7 days are deleted
 *    after their daily load is added to `strava_swept_load` (ADR 0002), so fitness stays.
 *
 * It shares [SyncLock] with the other syncs, and settles its own failure.
 */
@Singleton
@Suppress("LongParameterList", "TooManyFunctions") // the sync pipeline's collaborators and its steps in order
class StravaSyncer @Inject constructor(
    private val client: StravaClient,
    private val holder: DatabaseHolder,
    private val prefs: UserPreferences,
    private val secrets: SecretStore,
    private val clock: StrideClock,
    private val recomputer: MetricsRecomputer,
    private val progress: PlanProgressRefresher,
    private val adapter: PlanAdapter,
    private val lock: SyncLock,
    @Dispatcher(StrideDispatchers.IO) private val io: CoroutineDispatcher
) {
    /** What one sync changed. */
    private class Changes {
        val ids = mutableSetOf<Long>()
        val newIds = mutableSetOf<Long>()
        var from: String? = null

        fun note(localDate: String) {
            from = listOfNotNull(from, localDate).min()
        }
    }

    @Suppress("TooGenericExceptionCaught") // any failure is reported; cancellation is rethrown
    suspend fun sync(): StravaSyncOutcome = lock.withLock {
        withContext(io) {
            val settings = prefs.current()
            if (settings.demoMode || holder.isDemo) return@withContext StravaSyncOutcome.Off
            val db = holder.db
            val changes = Changes()
            val outcome = try {
                read(db, changes)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (entered: DemoEntered) {
                StrideLog.w(TAG, "strava sync stopped: demo mode was entered", entered)
                StravaSyncOutcome.Off
            } catch (e: Exception) {
                StrideLog.w(TAG, "strava sync failed: ${e.javaClass.simpleName}")
                StravaSyncOutcome.Failed(StravaFailure.UNEXPECTED)
            } finally {
                // Whatever happened above: compute what was stored, then sweep. Never skipped (Strava's 7-day limit).
                withContext(NonCancellable) { finish(db, changes) }
            }
            when (outcome) {
                is StravaSyncOutcome.Failed -> prefs.setStravaFailure(outcome.reason.name)
                else -> Unit
            }
            outcome
        }
    }

    @Suppress("ReturnCount") // each step of the read can end it
    private suspend fun read(db: StrideDatabase, changes: Changes): StravaSyncOutcome {
        val app = secrets.stravaApp()
        val stored = secrets.stravaTokens()
        if (app == null || stored == null) return StravaSyncOutcome.Off
        val tokens = when (val t = fresh(app, stored)) {
            is StrideResult.Err -> return StravaSyncOutcome.Failed(StravaFailure.of(t.error))
            is StrideResult.Ok -> t.value
        }
        val now = clock.now().epochSecond
        val cursor = prefs.stravaCursor()
        val after = StravaImport.listAfter(cursor, now, prefs.current().syncWindowDays)
        val fetched = when (val r = client.activities(tokens.accessToken, after)) {
            is StrideResult.Err -> return StravaSyncOutcome.Failed(StravaFailure.of(r.error))
            is StrideResult.Ok -> r.value
        }
        ensureStillOn(db)
        // Deleted on Strava (or no longer readable): removed at once.
        val storedStrava = db.stravaDao().activities().map { it.toModel() }
        StravaImport.gone(storedStrava, fetched, after).forEach { id ->
            db.activityDao().get(id)?.let { e ->
                db.withTransaction { db.deleteActivity(id) }
                changes.note(e.localDate)
            }
        }
        for (activity in fetched) {
            val failure = import(db, tokens, activity, now, changes)
            if (failure != null) return StravaSyncOutcome.Failed(failure)
        }
        prefs.setStravaSynced(now, StravaImport.nextCursor(cursor, fetched))
        return StravaSyncOutcome.Success(changes.newIds.size)
    }

    /** Valid tokens, refreshed and stored when they are about to expire. */
    private suspend fun fresh(app: StravaApp, tokens: StravaTokens): StrideResult<StravaTokens, StravaError> {
        if (!StravaAuth.needsRefresh(tokens, clock.now().epochSecond)) return StrideResult.Ok(tokens)
        val name = prefs.current().stravaAthleteName
        return when (val r = client.refresh(app.clientId, app.clientSecret, tokens.refreshToken, name)) {
            is StrideResult.Err -> r
            is StrideResult.Ok -> r.also { secrets.saveStravaTokens(it.value) }
        }
    }

    /** Stores one listed activity; null on success, else why the sync stops. */
    private suspend fun import(db: StrideDatabase, tokens: StravaTokens, activity: Activity, now: Long, changes: Changes): StravaFailure? {
        val dao = db.activityDao()
        val zone = clock.zone()
        val nearby = dao.startedBetween(
            activity.startEpochSec - FitImport.SAME_START_TOLERANCE_SEC,
            activity.startEpochSec + FitImport.SAME_START_TOLERANCE_SEC
        ).map { it.toModel() }
        val stored = dao.get(activity.id)
        if (StravaImport.duplicateOf(activity, nearby) != null) {
            // Another source has this run: Strava's copy is not kept.
            stored?.let {
                db.withTransaction { db.deleteActivity(it.id) }
                changes.note(it.localDate)
            }
            return null
        }
        // Expired already (read on the first sync for the history): only its load will stay, so no streams.
        val wantsStreams = StravaImport.wantsStreams(activity, now)
        val summary = activity.toEntity(zone)
        val unchanged = stored != null && stored.copy(hasStreams = false) == summary
        if (unchanged && (stored.hasStreams || !wantsStreams)) return null
        val streams = if (wantsStreams) {
            when (val r = client.streams(tokens.accessToken, activity)) {
                is StrideResult.Err -> return StravaFailure.of(r.error)
                is StrideResult.Ok -> r.value
            }
        } else {
            null
        }
        ensureStillOn(db)
        val entity = summary.copy(hasStreams = streams != null)
        db.withTransaction {
            dao.upsert(listOf(entity))
            if (streams == null) db.streamDao().delete(entity.id) else db.streamDao().upsert(streams.toEntity())
        }
        stored?.let { changes.note(it.localDate) }
        changes.note(entity.localDate)
        changes.ids += entity.id
        if (stored == null) changes.newIds += entity.id
        return null
    }

    /** Recompute what changed, then sweep, then the plan steps. */
    private suspend fun finish(db: StrideDatabase, changes: Changes) {
        if (holder.db !== db) return
        // A failed recompute must not stop the sweep: Strava's limit comes first.
        changes.from?.let { from -> bestEffort("recompute") { recomputer.recompute(changes.ids, from) } }
        sweep(db)
        if (changes.from != null) {
            bestEffort("plan progress refresh") { progress.refresh() }
            bestEffort("plan adaptation") { adapter.afterSync() }
        }
    }

    /**
     * Deletes the Strava runs older than [StravaImport.RETENTION_DAYS], keeping each day's load. The loads are the ones
     * the recompute stored; the days' series do not change, so no recompute is needed afterwards.
     */
    private suspend fun sweep(db: StrideDatabase) {
        val now = clock.now().epochSecond
        val expired = StravaImport.expired(db.stravaDao().activities().map { it.toModel() }, now)
        if (expired.isEmpty()) return
        val loads = db.metricsDao().activityMetricsFor(expired.map { it.id })
            .map { StravaActivityLoad(it.activityId, it.load, it.loadMethod) }
        db.withTransaction {
            val swept = StravaImport.sweep(db.sweptStravaLoads(), expired, loads, clock.zone().toKotlinTimeZone())
            db.stravaDao().upsertSweptLoads(swept.map { it.toEntity() })
            expired.forEach { db.deleteActivity(it.id) }
        }
        StrideLog.i(TAG, "swept ${expired.size} Strava activities older than ${StravaImport.RETENTION_DAYS} days")
    }

    /** Demo mode was entered partway: stop before anything real reaches the demo database. */
    private class DemoEntered : Exception()

    private fun ensureStillOn(db: StrideDatabase) {
        if (holder.db !== db) throw DemoEntered()
    }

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

    private companion object {
        const val TAG = "Strava"
    }
}
