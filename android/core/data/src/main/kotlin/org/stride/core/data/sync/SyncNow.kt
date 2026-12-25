package org.stride.core.data.sync

import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.util.concurrent.Executor

/**
 * Queues [request] as the unique work [name] the user asked for now. A run that is going or about to start is kept, but
 * one that failed and is waiting out its backoff (up to hours) is replaced: keeping it would make the tap do nothing.
 */
internal fun WorkManager.enqueueNow(name: String, request: OneTimeWorkRequest) {
    val infos = getWorkInfosForUniqueWork(name)
    // A listener, not get(): the callers are on the main thread.
    infos.addListener(
        {
            val waitingToRetry = runCatching { infos.get() }.getOrDefault(emptyList())
                .any { it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount > 0 }
            enqueueUniqueWork(name, if (waitingToRetry) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, request)
        },
        Executor { it.run() }
    )
}
