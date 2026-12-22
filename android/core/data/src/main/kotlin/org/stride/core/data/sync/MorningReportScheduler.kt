package org.stride.core.data.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import org.stride.core.common.StrideClock

/** Scheduling the morning report (MVP-028); [MorningReportScheduler] is the WorkManager one (fakes in tests). */
interface MorningReportScheduling {
    /** Turns the report on, or moves it: the next run is the next [minuteOfDay], replacing any scheduled run. */
    fun schedule(minuteOfDay: Int)

    /** Keeps a scheduled run, or schedules the next [minuteOfDay] when there is none (app start). */
    fun ensureScheduled(minuteOfDay: Int)

    /** From a running report: the next run at [at], in the window that started at [windowStart]. */
    fun scheduleNext(at: Instant, windowStart: Instant)

    /** Turns the report off. */
    fun cancel()
}

/**
 * The morning report as one unique WorkManager chain ([NAME]): a one-off [MorningReportWorker] with an initial delay
 * to its time, needing the network. A run appends the next one to the chain (a retry or the next morning), so the
 * chain never holds more than one pending run; turning the setting off cancels it and changing the time replaces it.
 * The daily [SyncManager] job is separate and unchanged.
 */
@Singleton
class MorningReportScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val clock: StrideClock
) : MorningReportScheduling {
    private val workManager get() = WorkManager.getInstance(context)

    override fun schedule(minuteOfDay: Int) = enqueueMorning(minuteOfDay, ExistingWorkPolicy.REPLACE)

    override fun ensureScheduled(minuteOfDay: Int) = enqueueMorning(minuteOfDay, ExistingWorkPolicy.KEEP)

    // A run that WorkManager restarts, or one that a new time replaced, may find its next run already queued. A second
    // one would stay in the chain for good and hold every 30-minute retry back behind the next morning's run.
    // APPEND_OR_REPLACE: the new run waits for the running one to finish (it always succeeds), then its delay starts.
    override fun scheduleNext(at: Instant, windowStart: Instant) {
        val queued = workManager.getWorkInfosForUniqueWork(NAME).get()
            .any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED }
        if (queued) return
        workManager.enqueueUniqueWork(NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request(at, windowStart))
    }

    override fun cancel() {
        workManager.cancelUniqueWork(NAME)
    }

    private fun enqueueMorning(minuteOfDay: Int, policy: ExistingWorkPolicy) {
        val at = MorningSchedule.nextOccurrence(MorningSchedule.timeOf(minuteOfDay), clock.now(), clock.zone())
        workManager.enqueueUniqueWork(NAME, policy, request(at, at))
    }

    private fun request(at: Instant, windowStart: Instant): OneTimeWorkRequest = OneTimeWorkRequestBuilder<MorningReportWorker>()
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .setInitialDelay(Duration.between(clock.now(), at).coerceAtLeast(Duration.ZERO))
        .setInputData(workDataOf(KEY_WINDOW_START to windowStart.toEpochMilli()))
        .addTag(TAG)
        .build()

    companion object {
        const val NAME = "morning-report"
        const val TAG = "morning-report"

        /** The window's first run time (epoch ms): retries stop 3 h after it. */
        const val KEY_WINDOW_START = "windowStartEpochMs"
    }
}
