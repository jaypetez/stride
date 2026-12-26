package org.stride.core.data.sync

import java.time.Duration
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideLog
import org.stride.core.data.plan.AdaptationKind
import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanChangeRef
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.plan.changeRef
import org.stride.core.database.DatabaseHolder
import org.stride.core.datastore.SecretStore
import org.stride.core.datastore.SyncNotification
import org.stride.core.datastore.UserPreferences
import org.stride.core.datastore.UserSettings
import org.stride.core.model.UnitSystem
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.plan.planSessions
import org.stride.core.shared.plan.withoutPain

/** Something a sync in the background found out. It never says why a day is held, and names no session on such a day. */
sealed interface SyncNews {
    val kind: SyncNotification

    data class RunSynced(
        /** The newest new run. */
        val activityId: Long,
        /** Its distance; null when it has none. */
        val distanceM: Double?,
        val units: UnitSystem,
        /** How many runs are new, this one included. */
        val runs: Int,
        /** The planned session it was matched to. */
        val session: String?
    ) : SyncNews {
        override val kind get() = SyncNotification.RUN_SYNCED
    }

    /** The adaptation loop changed the saved plan by itself; [change] is what "Undo" undoes. */
    data class PlanChanged(val change: PlanChangeRef, val because: AdaptationKind) : SyncNews {
        override val kind get() = SyncNotification.PLAN_CHANGED
    }

    data class KeyExpires(val on: LocalDate, val expired: Boolean) : SyncNews {
        override val kind get() = SyncNotification.KEY_EXPIRES
    }
}

/** Posts [SyncNews]; the app's implementation owns the channels, the texts and the buttons. */
interface SyncNewsNotifier {
    /** Notifications are allowed (the Android 13+ permission and the app's notification setting). */
    fun canNotify(): Boolean

    /** Stride is on screen, where the runner sees the news anyway. */
    fun isAppOpen(): Boolean

    fun notify(news: SyncNews)

    /** Takes a posted one away. */
    fun cancel(kind: SyncNotification)
}

/** Posts nothing: for a test that has no notifications. */
object NoSyncNews : SyncNewsNotifier {
    override fun canNotify() = false

    override fun isAppOpen() = false

    override fun notify(news: SyncNews) = Unit

    override fun cancel(kind: SyncNotification) = Unit
}

/**
 * A demo is on: takes away what was told about the real runs and the real plan, whose links and "Undo" would now meet
 * the demo's. The plan's own banner still offers the undo after the demo.
 */
internal fun SyncNewsNotifier.withdrawForDemo() {
    cancel(SyncNotification.RUN_SYNCED)
    cancel(SyncNotification.PLAN_CHANGED)
}

/** Tells what a background sync found; [SyncAnnouncer] implements it. */
fun interface SyncAnnouncing {
    /** [matched]: the sync finished, so new runs are matched to the plan. */
    suspend fun announce(matched: Boolean)
}

/**
 * After a sync in the background: "run synced", "plan changed" and "key expires" (RVP-024), each only with its own switch
 * on. It looks at what is stored rather than at what the sync returned, so a run stored by a sync that then failed is
 * still told by the next one, and it notes what it told, so nothing comes twice. Best effort: it never fails the sync.
 */
@Singleton
@Suppress("LongParameterList") // everything the three notifications are about
class SyncAnnouncer @Inject constructor(
    private val holder: DatabaseHolder,
    private val prefs: UserPreferences,
    private val secrets: SecretStore,
    private val plans: PlanRepository,
    private val progress: PlanProgressRepository,
    private val adaptation: PlanAdaptation,
    private val clock: StrideClock,
    private val notifier: SyncNewsNotifier
) : SyncAnnouncing {
    private val mutex = Mutex()

    @Suppress("TooGenericExceptionCaught") // best effort; cancellation is rethrown
    override suspend fun announce(matched: Boolean) {
        mutex.withLock {
            try {
                val settings = prefs.currentOrNull()
                if (settings != null && !settings.demoMode && !holder.isDemo) {
                    announce(settings, matched)
                    // A demo that started meanwhile may have withdrawn the news before it was posted.
                    if (holder.isDemo) notifier.withdrawForDemo()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                StrideLog.w(TAG, "the news of a sync could not be told: ${e::class.simpleName}")
            }
        }
    }

    private suspend fun announce(settings: UserSettings, matched: Boolean) {
        val on = settings.syncNotifications
        // Without permission nothing is posted, and nothing is noted as told either.
        if (on.isEmpty() || !notifier.canNotify()) return
        val hold = adaptation.holdToday()
        // Not matched to the plan yet: the next sync tells.
        if (matched && SyncNotification.RUN_SYNCED in on) tellRuns(settings, hold)
        if (SyncNotification.PLAN_CHANGED in on) tellPlanChange(hold)
        if (SyncNotification.KEY_EXPIRES in on) tellKeyExpiry()
    }

    private suspend fun tellRuns(settings: UserSettings, hold: CheckInHoldState) {
        val now = clock.now().epochSecond
        val since = maxOf(prefs.syncMemory.told().runsUntilEpochSec ?: return, now - RECENT.seconds)
        val runs = holder.db.activityDao().startedSince(since).filter { it.sport in GarminSyncer.RUN_SPORTS }
        val newest = runs.lastOrNull() ?: return
        if (!notifier.isAppOpen()) {
            notifier.notify(
                SyncNews.RunSynced(
                    activityId = newest.id,
                    distanceM = newest.distanceM.takeIf { it > 0 },
                    units = settings.unitSystem,
                    runs = runs.size,
                    session = if (hold.leavesTodayAlone) plannedSession(newest.id) else null
                )
            )
        }
        // The same run from Health Connect and then from Garmin starts a few seconds apart.
        prefs.syncMemory.setRunsToldUntil(newest.startEpochSec + SAME_RUN.seconds)
    }

    /** No check-in stops, rests or eases today. */
    private val CheckInHoldState.leavesTodayAlone: Boolean get() = !stopped && illness == IllnessKind.NONE && painPhase == null

    private suspend fun plannedSession(activityId: Long): String? {
        val plan = plans.current()?.plan ?: return null
        val key = progress.progress.first()?.entries?.firstOrNull { it.activityId == activityId.toString() }?.key ?: return null
        return planSessions(plan).firstOrNull { it.key == key }?.session?.title?.withoutPain()
    }

    private suspend fun tellPlanChange(hold: CheckInHoldState) {
        val stored = plans.current() ?: return
        val last = stored.adaptation?.lastChange
        val change = stored.changeRef
        val fresh = last != null && last.kind != AdaptationKind.MANUAL && last.date == clock.today().toString()
        if (change == null || !fresh || hold.stopped) return
        val name = "${change.planId}/${change.revision}/${change.key}"
        if (prefs.syncMemory.told().planChange == name) return
        // With Stride open the plan's own banner says it.
        if (!notifier.isAppOpen()) notifier.notify(SyncNews.PlanChanged(change, last.kind))
        prefs.syncMemory.setPlanChangeTold(name)
    }

    private suspend fun tellKeyExpiry() {
        val garmin = secrets.garminConnection.first()
        val expiry = garmin.keyExpiry?.takeIf { garmin.connected }
        val daysLeft = expiry?.let { ChronoUnit.DAYS.between(clock.today(), it) }
        if (expiry == null || daysLeft == null || daysLeft > KEY_WARNING_DAYS) {
            // A new key was saved, or there is none any more.
            notifier.cancel(SyncNotification.KEY_EXPIRES)
            return
        }
        if (prefs.syncMemory.told().keyExpiry == expiry.toString() || notifier.isAppOpen()) return
        notifier.notify(SyncNews.KeyExpires(expiry, expired = daysLeft < 0))
        prefs.syncMemory.setKeyExpiryTold(expiry.toString())
    }

    companion object {
        private const val TAG = "SyncAnnouncer"

        /** Older runs are history that a sync filled in, not news. An engineering default. */
        val RECENT: Duration = Duration.ofHours(36)

        /** Starts closer than this are one run from two sources. An engineering default. */
        val SAME_RUN: Duration = Duration.ofMinutes(10)

        /** How long before the Garmin key expires it is said, once. An engineering default. */
        const val KEY_WARNING_DAYS = 7L
    }
}
