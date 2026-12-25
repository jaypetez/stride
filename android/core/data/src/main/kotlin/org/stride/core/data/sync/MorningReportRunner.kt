package org.stride.core.data.sync

import java.io.IOException
import java.time.Instant
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideLog
import org.stride.core.datastore.UserSettings
import org.stride.core.shared.morning.MorningReport

/** Posts the morning report notification (MVP-028); the app's implementation owns the channel and the icon. */
interface MorningReportNotifier {
    /** Notifications are allowed (the Android 13+ permission and the app's notification setting). */
    fun canNotify(): Boolean

    /** Posts [report]; tapping it opens Today. */
    fun notify(report: MorningReport)

    /** Removes a posted report ("Delete all data"). */
    fun cancel()
}

/** What a morning report run did. */
enum class MorningRunResult {
    /** The setting is off: nothing scheduled. */
    OFF,

    /** Demo mode is on: its invented data is never read or posted, and the next morning is scheduled. */
    DEMO,

    /** Today already had its report: the next morning is scheduled. */
    ALREADY_NOTIFIED,

    /** Sleep is in and the notification was posted. */
    NOTIFIED,

    /** Sleep is in but notifications are not allowed: nothing posted. */
    NOT_ALLOWED,

    /** No sleep yet: another try in 30 minutes. */
    RETRY,

    /** The settings could not be read: nothing synced, posted or stored, and another try is scheduled. */
    UNREAD,

    /** No sleep by the end of the 3-hour window: nothing posted, the next morning is scheduled. */
    WINDOW_OVER
}

/**
 * One morning report run (MVP-028), apart from WorkManager so it is tested with fakes: sync, check last night's sleep
 * in the shared report, notify once a day, and schedule what comes next (a retry or the next morning).
 */
class MorningReportRunner(
    /** The settings now; fails with an IOException while they cannot be read. */
    private val settings: suspend () -> UserSettings,
    private val markNotified: suspend (date: String) -> Unit,
    private val sync: suspend () -> Unit,
    private val source: MorningReportSource,
    private val notifier: MorningReportNotifier,
    private val scheduler: MorningReportScheduling,
    private val clock: StrideClock,
    private val isDemo: () -> Boolean
) {
    /** Runs the try of the window that started at [windowStart]. */
    suspend fun run(windowStart: Instant): MorningRunResult {
        val before = try {
            settings()
        } catch (e: IOException) {
            StrideLog.w("MorningReport", "the settings could not be read; skipping this run", e)
            return skipUnread(windowStart)
        }
        return when {
            !before.morningReportEnabled -> MorningRunResult.OFF
            demo(before) -> nextMorning(before, MorningRunResult.DEMO)
            before.morningReportLastDate == clock.today().toString() -> nextMorning(before, MorningRunResult.ALREADY_NOTIFIED)
            else -> syncAndCheck(windowStart)
        }
    }

    private suspend fun syncAndCheck(windowStart: Instant): MorningRunResult {
        sync()
        // Demo mode may have been entered during the sync: its database must not be read as the user's.
        val synced = settings()
        return if (synced.morningReportEnabled && demo(synced)) nextMorning(synced, MorningRunResult.DEMO) else check(windowStart)
    }

    private suspend fun check(windowStart: Instant): MorningRunResult {
        val report = source.report()
        // The sync may take minutes: read the setting again, so a change made meanwhile wins.
        val current = settings()
        val retry = MorningSchedule.nextRetry(windowStart, clock.now())
        return when {
            !current.morningReportEnabled -> MorningRunResult.OFF

            demo(current) -> nextMorning(current, MorningRunResult.DEMO)

            !report.sleepArrived && retry != null -> {
                scheduler.scheduleNext(retry, windowStart)
                MorningRunResult.RETRY
            }

            !report.sleepArrived -> nextMorning(current, MorningRunResult.WINDOW_OVER)

            else -> nextMorning(current, notifyOnce(current, report))
        }
    }

    private fun demo(settings: UserSettings) = settings.demoMode || isDemo()

    private suspend fun notifyOnce(current: UserSettings, report: MorningReport): MorningRunResult = when {
        current.morningReportLastDate == report.date -> MorningRunResult.ALREADY_NOTIFIED

        !notifier.canNotify() -> MorningRunResult.NOT_ALLOWED

        else -> {
            notifier.notify(report)
            markNotified(report.date)
            MorningRunResult.NOTIFIED
        }
    }

    /**
     * Skips a run whose settings could not be read, and keeps the chain alive without guessing them: a retry in this
     * window, else tomorrow at the time this window started.
     */
    fun skipUnread(windowStart: Instant): MorningRunResult {
        val retry = MorningSchedule.nextRetry(windowStart, clock.now())
        if (retry != null) {
            scheduler.scheduleNext(retry, windowStart)
        } else {
            val at = MorningSchedule.nextOccurrence(windowStart.atZone(clock.zone()).toLocalTime(), clock.now(), clock.zone())
            scheduler.scheduleNext(at, at)
        }
        return MorningRunResult.UNREAD
    }

    /** Schedules the next occurrence of the chosen time (tomorrow's, as today's has passed) and returns [result]. */
    suspend fun nextMorning(current: UserSettings, result: MorningRunResult): MorningRunResult {
        val at = MorningSchedule.nextOccurrence(MorningSchedule.timeOf(current.morningReportMinute), clock.now(), clock.zone())
        scheduler.scheduleNext(at, at)
        return result
    }
}
