package org.stride.core.data.local

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Optional
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideDispatchers
import org.stride.core.data.demo.DemoScenarios
import org.stride.core.data.healthconnect.HealthConnectScheduling
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.sync.MorningReportNotifier
import org.stride.core.data.sync.MorningReportScheduling
import org.stride.core.data.sync.SyncLock
import org.stride.core.data.sync.SyncScheduler
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.StrideDatabase
import org.stride.core.datastore.HealthConnectCursor
import org.stride.core.datastore.HealthConnectData
import org.stride.core.datastore.SecretStore
import org.stride.core.datastore.UserPreferences

/** Deletes local data (Connect → Disconnect, Settings → Delete all data, MVP-005/021). */
interface DataEraser {
    /**
     * Deletes every synced record, Garmin's and Health Connect's (the real database only; demo data is untouched). While
     * Health Connect is on, it is read again from the start.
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
    private val scenarios: Optional<DemoScenarios> = Optional.empty(),
    private val cleaners: Set<@JvmSuppressWildcards LocalDataCleaner> = emptySet()
) : DataEraser {
    // Both erasers hold the sync lock, so a sync in flight finishes (or is cancelled) before
    // the tables are cleared and can never write rows back afterwards (AUD-026).
    override suspend fun clearSyncedData() {
        lock.withLock {
            withContext(io) {
                clearSyncedDataLocked()
                // A token kept past its rows would never bring them back.
                HealthConnectData.entries.forEach { prefs.setHealthConnectCursor(it, HealthConnectCursor()) }
            }
        }
        if (prefs.current().healthConnectEnabled) healthConnect.syncNow()
    }

    private suspend fun clearSyncedDataLocked() {
        if (holder.isDemo) {
            // The real database is closed (or closing) while demo mode is active: delete its file.
            holder.awaitRetired()
            context.deleteDatabase(StrideDatabase.NAME)
        } else {
            // Strength preferences and the log are the athlete's own, not synced: they stay.
            val strength = holder.db.strengthDao()
            val preferences = strength.preferences()
            val logs = strength.allLogs()
            holder.db.clearAllTables()
            preferences?.let { strength.upsertPreferences(it) }
            strength.insertLogs(logs)
        }
        // The runs come back with the next sync; give their FIT files a fresh start too.
        prefs.clearUnreadableFits()
    }

    override suspend fun wipeEverything() {
        // Cancel first so a running sync stops at its next suspension point instead of finishing.
        sync.cancelAll()
        healthConnect.cancelAll()
        morningReport.cancel()
        lock.withLock {
            withContext(io) {
                // A debug scenario has its own preferences: leave it first, so the wipe clears the real ones.
                if (scenarios.isPresent) scenarios.get().leave()
                holder.switchTo(false)
                holder.db.clearAllTables()
                holder.awaitRetired()
                context.deleteDatabase(StrideDatabase.DEMO_NAME)
                secrets.wipe()
                plans.wipe()
                cleaners.forEach { it.clean() }
                prefs.wipe()
            }
        }
        // Last, so a report posted while the wipe waited for the lock goes too.
        morningNotifier.cancel()
    }
}
