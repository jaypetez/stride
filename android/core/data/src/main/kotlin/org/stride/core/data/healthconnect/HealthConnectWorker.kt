package org.stride.core.data.healthconnect

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Runs [HealthConnectSyncer]; only an unexpected failure is retried, the others need the user. */
@HiltWorker
class HealthConnectWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val syncer: HealthConnectSyncer
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = outcomeToResult(syncer.sync(), runAttemptCount)

    companion object {
        const val MAX_ATTEMPTS = 5

        fun outcomeToResult(outcome: HealthSyncOutcome, attempt: Int): Result = when {
            outcome !is HealthSyncOutcome.Failed -> Result.success()
            outcome.reason == HealthConnectFailure.UNEXPECTED && attempt + 1 < MAX_ATTEMPTS -> Result.retry()
            else -> Result.failure()
        }
    }
}

/** Scheduling the Health Connect read; [HealthConnectScheduler] is the WorkManager one (fakes in tests). */
interface HealthConnectScheduling {
    /** Reads now; a no-op when Health Connect is off. */
    fun syncNow()

    /** Idempotent: keeps an existing daily schedule. */
    fun schedulePeriodic()

    fun cancelAll()
}

/**
 * The Health Connect read as its own unique works, apart from the Garmin sync's: it needs no network, and one failing or
 * being cancelled never touches the other.
 */
@Singleton
class HealthConnectScheduler @Inject constructor(@ApplicationContext private val context: Context) : HealthConnectScheduling {
    private val workManager get() = WorkManager.getInstance(context)

    override fun syncNow() {
        val request = OneTimeWorkRequestBuilder<HealthConnectWorker>()
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SEC, TimeUnit.SECONDS)
            .build()
        workManager.enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP, request)
    }

    override fun schedulePeriodic() {
        val request = PeriodicWorkRequestBuilder<HealthConnectWorker>(1, TimeUnit.DAYS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SEC, TimeUnit.SECONDS)
            .build()
        workManager.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    override fun cancelAll() {
        workManager.cancelUniqueWork(PERIODIC)
        workManager.cancelUniqueWork(NOW)
    }

    companion object {
        const val PERIODIC = "health-connect-daily"
        const val NOW = "health-connect-now"
        private const val BACKOFF_SEC = 60L
    }
}
