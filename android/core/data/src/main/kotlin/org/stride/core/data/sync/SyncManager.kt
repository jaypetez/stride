package org.stride.core.data.sync

import android.content.Context
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.StateFlow
import org.stride.core.data.healthconnect.HealthConnectScheduling

/** What screens need from sync: progress plus "sync now" (pull-to-refresh). Lets ViewModels be tested without WorkManager. */
interface SyncController {
    val progress: StateFlow<SyncProgress>

    /** Pull-to-refresh / after connecting: sync every source now. */
    fun syncNow()
}

/** Scheduling on top of [SyncController]; [SyncManager] is the WorkManager-backed implementation (fakes in tests). */
interface SyncScheduler : SyncController {
    /** Idempotent: keeps an existing schedule. */
    fun schedulePeriodic()

    /** Cancels the Garmin sync's periodic and one-off jobs (disconnect / delete all data). */
    fun cancelAll()
}

/**
 * Schedules Garmin sync: a daily periodic job plus expedited one-offs for pull-to-refresh.
 * The two are separate unique works, so they can run at the same time; [GarminSyncer]
 * serialises them on [SyncLock] (AUD-026).
 */
@Singleton
class SyncManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val status: SyncStatus,
    private val healthConnect: HealthConnectScheduling
) : SyncScheduler {
    override val progress: StateFlow<SyncProgress> = status.progress

    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    override fun schedulePeriodic() {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.DAYS)
            .setConstraints(network)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SEC, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /**
     * Expedited on Android 12 and newer when quota allows. Older versions run expedited work as a foreground service,
     * which fails without a notification from the worker, so there it is an ordinary job.
     */
    override fun syncNow() {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(network)
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            }
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SEC, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP, request)
        // Its own job: it needs no network and does nothing while Health Connect is off (INTEG-015).
        healthConnect.syncNow()
    }

    override fun cancelAll() {
        WorkManager.getInstance(context).cancelUniqueWork(PERIODIC)
        WorkManager.getInstance(context).cancelUniqueWork(NOW)
        status.update(SyncProgress.Idle)
    }

    companion object {
        const val PERIODIC = "garmin-sync-daily"
        const val NOW = "garmin-sync-now"
        private const val BACKOFF_SEC = 60L
    }
}
