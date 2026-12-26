package org.stride.core.data.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideLog
import org.stride.core.database.DatabaseHolder
import org.stride.core.datastore.UserPreferences

/**
 * One morning report run (MVP-028): syncs every source ([SyncSources]), then [MorningReportRunner] decides. It always
 * succeeds, so the run it appended to the chain (a retry or the next morning) goes ahead; on an error it still
 * schedules the next morning.
 */
@HiltWorker
class MorningReportWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val sources: SyncSources,
    private val prefs: UserPreferences,
    private val source: MorningReportSource,
    private val notifier: MorningReportNotifier,
    private val scheduler: MorningReportScheduling,
    private val clock: StrideClock,
    private val holder: DatabaseHolder,
    private val news: SyncAnnouncing = SyncAnnouncing {}
) : CoroutineWorker(context, params) {
    @Suppress("TooGenericExceptionCaught") // the chain must go on; cancellation is rethrown
    override suspend fun doWork(): Result {
        val windowStart = inputData.getLong(MorningReportScheduler.KEY_WINDOW_START, 0L)
            .takeIf { it > 0 }?.let(Instant::ofEpochMilli) ?: clock.now()
        var matched = false
        val runner = MorningReportRunner(
            settings = prefs::current,
            markNotified = prefs::setMorningReportLastDate,
            // Whatever the sync's outcome, the report reads what is stored.
            sync = { matched = sources.all() },
            source = source,
            notifier = notifier,
            scheduler = scheduler,
            clock = clock,
            isDemo = { holder.isDemo }
        )
        try {
            val result = runner.run(windowStart)
            StrideLog.i(TAG, "morning report: $result")
            // This run synced too, and it may be the only one of the day in the background.
            if (result != MorningRunResult.OFF && result != MorningRunResult.UNREAD) news.announce(matched)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            StrideLog.w(TAG, "morning report failed; trying again tomorrow", e)
            val settings = prefs.currentOrNull()
            when {
                settings == null -> runner.skipUnread(windowStart)
                settings.morningReportEnabled -> runner.nextMorning(settings, MorningRunResult.WINDOW_OVER)
            }
        }
        return Result.success()
    }

    private companion object {
        const val TAG = "MorningReport"
    }
}
