package org.stride.core.data.local

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideDispatchers
import org.stride.core.data.demo.DemoGuard
import org.stride.core.data.healthconnect.HealthConnectScheduling
import org.stride.core.data.plan.CheckInStore
import org.stride.core.data.plan.InMemoryCheckInStore
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.sync.MorningReportNotifier
import org.stride.core.data.sync.MorningReportScheduling
import org.stride.core.data.sync.NoSyncNews
import org.stride.core.data.sync.SyncLock
import org.stride.core.data.sync.SyncNewsNotifier
import org.stride.core.data.sync.SyncScheduler
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.StrideDatabase
import org.stride.core.database.clearSyncedTables
import org.stride.core.datastore.HealthConnectCursor
import org.stride.core.datastore.HealthConnectData
import org.stride.core.datastore.SecretStore
import org.stride.core.datastore.SyncNotification
import org.stride.core.datastore.UserPreferences
import org.stride.core.datastore.requireDeletingAllowed

/**
 * Deletes local data (Connect → Disconnect, Settings → Delete all data, MVP-005/021). While any demo is on, both
 * functions delete nothing and throw [org.stride.core.datastore.DemoLockedException].
 */
interface DataEraser {
    /**
     * Deletes every synced record, Garmin's and Health Connect's, and what was computed from them . What the
     * user typed stays (`StoredTables.TYPED`). While Health Connect is on, it is read again from the start.
     */
    suspend fun clearSyncedData()

    /**
     * Deletes everything Stride stores: both databases, preferences (so onboarding
     * runs again, and Health Connect is off and starts over) and every secret,
     * and cancels sync and the morning report (its job and a posted notification).
     */
    suspend fun wipeEverything()
}

/** On-device data another module owns (the coach's conversations, RVP): "Delete all data" removes it too. */
fun interface LocalDataCleaner {
    suspend fun clean()
}

@Singleton
@Suppress("LongParameterList") // everything a wipe clears or cancels
class RoomDataEraser @Inject constructor(
    @ApplicationContext private val context: Context,
    private val holder: DatabaseHolder,
    private val prefs: UserPreferences,
    private val secrets: SecretStore,
    private val sync: SyncScheduler,
    private val healthConnect: HealthConnectScheduling,
    private val morningReport: MorningReportScheduling,
    private val morningNotifier: MorningReportNotifier,
    private val plans: PlanRepository,
    private val lock: SyncLock,
    @Dispatcher(StrideDispatchers.IO) private val io: CoroutineDispatcher,
    private val cleaners: Set<@JvmSuppressWildcards LocalDataCleaner> = emptySet(),
    private val checkIns: CheckInStore = InMemoryCheckInStore(),
    private val demoLock: DemoGuard = DemoGuard(holder, prefs),
    private val news: SyncNewsNotifier = NoSyncNews
) : DataEraser {
    // Both erasers hold the sync lock, so a sync in flight finishes (or is cancelled) before
    // the tables are cleared and can never write rows back afterwards (AUD-026).
    override suspend fun clearSyncedData() {
        demoLock.requireDeletingAllowed()
        lock.withLock {
            // Again: a demo may have started while this waited for the lock.
            demoLock.requireDeletingAllowed()
            withContext(io) {
                holder.withReal { it.clearSyncedTables() }
                // A token kept past its rows would never bring them back.
                HealthConnectData.entries.forEach { prefs.setHealthConnectCursor(it, HealthConnectCursor()) }
                // A run given up on is gone too: it is new again, with its tries.
                prefs.syncMemory.clearFitFailures()
            }
        }
        // Its run is gone.
        news.cancel(SyncNotification.RUN_SYNCED)
        if (prefs.current().healthConnectEnabled) healthConnect.syncNow()
    }

    override suspend fun wipeEverything() {
        demoLock.requireDeletingAllowed()
        // Cancel first so a running sync stops at its next suspension point instead of finishing.
        sync.cancelAll()
        healthConnect.cancelAll()
        morningReport.cancel()
        lock.withLock {
            demoLock.requireDeletingAllowed()
            withContext(io) {
                holder.switchTo(false)
                holder.db.clearAllTables()
                holder.awaitRetired()
                context.deleteDatabase(StrideDatabase.DEMO_NAME)
                secrets.wipe()
                plans.wipe()
                cleaners.forEach { it.clean() }
                checkIns.clear()
                prefs.wipe()
            }
        }
        // Last, so a report posted while the wipe waited for the lock goes too.
        morningNotifier.cancel()
    }
}
