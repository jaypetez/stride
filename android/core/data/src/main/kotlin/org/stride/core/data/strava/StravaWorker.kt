package org.stride.core.data.strava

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

/** Runs [StravaSyncer]. Offline or throttled is retried later; a revoked grant needs the runner. */
@HiltWorker
class StravaWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val syncer: StravaSyncer
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = outcomeToResult(syncer.sync(), runAttemptCount)

    companion object {
        const val MAX_ATTEMPTS = 5

        fun outcomeToResult(outcome: StravaSyncOutcome, attempt: Int): Result = when {
            outcome !is StravaSyncOutcome.Failed -> Result.success()
            outcome.reason != StravaFailure.UNAUTHORIZED && attempt + 1 < MAX_ATTEMPTS -> Result.retry()
            else -> Result.failure()
        }
    }
}

/** Scheduling the Strava sync; [StravaScheduler] is the WorkManager one (fakes in tests). */
interface StravaScheduling {
    fun syncNow()

    /** Idempotent: keeps an existing daily schedule. */
    fun schedulePeriodic()

    fun cancelAll()
}

/**
 * The Strava sync as its own unique works. No network constraint on purpose: the daily run also sweeps Strava data older
 * than 7 days, which must happen offline too.
 */
@Singleton
class StravaScheduler @Inject constructor(@ApplicationContext private val context: Context) : StravaScheduling {
    private val workManager get() = WorkManager.getInstance(context)

    override fun syncNow() {
        val request = OneTimeWorkRequestBuilder<StravaWorker>()
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SEC, TimeUnit.SECONDS)
            .build()
        workManager.enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP, request)
    }

    override fun schedulePeriodic() {
        val request = PeriodicWorkRequestBuilder<StravaWorker>(1, TimeUnit.DAYS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SEC, TimeUnit.SECONDS)
            .build()
        workManager.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    override fun cancelAll() {
        workManager.cancelUniqueWork(PERIODIC)
        workManager.cancelUniqueWork(NOW)
    }

    companion object {
        const val PERIODIC = "strava-daily"
        const val NOW = "strava-now"
        private const val BACKOFF_SEC = 120L
    }
}
