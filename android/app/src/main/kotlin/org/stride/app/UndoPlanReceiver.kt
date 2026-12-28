package org.stride.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import dagger.hilt.android.AndroidEntryPoint
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.stride.core.common.ApplicationScope
import org.stride.core.common.StrideLog
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanChangeRef
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.plan.UndoResult
import org.stride.core.data.plan.hasUndone
import org.stride.core.datastore.UserPreferences

/**
 * "Undo" on the "plan changed" notification: brings back the plan from before that one change, also with Stride closed.
 * When the plan has changed since, nothing happens but a word about it.
 */
@AndroidEntryPoint
class UndoPlanReceiver : BroadcastReceiver() {
    @Inject lateinit var adaptation: PlanAdaptation

    @Inject lateinit var plans: PlanRepository

    @Inject lateinit var prefs: UserPreferences

    @Inject lateinit var notifier: AndroidSyncNewsNotifier

    @Inject @ApplicationScope
    lateinit var appScope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        val change = changeOf(intent) ?: return
        val pending = goAsync()
        appScope.launch {
            try {
                notifier.notifyUndone(undoFromNotification(change, adaptation, plans, prefs))
            } finally {
                pending?.finish()
            }
        }
    }

    companion object {
        private const val ACTION = "org.stride.app.UNDO_PLAN_CHANGE"
        private const val PLAN = "plan"
        private const val REVISION = "revision"
        private const val KEY = "key"

        /** One pending intent for all: a newer change replaces the older one's notification, and its extras. */
        fun intent(context: Context, change: PlanChangeRef): PendingIntent = PendingIntent.getBroadcast(
            context,
            0,
            Intent(ACTION).setClass(context, UndoPlanReceiver::class.java)
                .putExtra(PLAN, change.planId)
                .putExtra(REVISION, change.revision)
                .putExtra(KEY, change.key),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        internal fun changeOf(intent: Intent): PlanChangeRef? {
            if (intent.action != ACTION || !intent.hasExtra(REVISION)) return null
            val plan = intent.getStringExtra(PLAN) ?: return null
            val key = intent.getStringExtra(KEY) ?: return null
            return PlanChangeRef(plan, intent.getIntExtra(REVISION, 0), key)
        }
    }
}

/** What the "Undo" of the "plan changed" notification did, and how the notification says it: no health words on a lock screen. */
internal enum class UndoneFromNotification(@param:StringRes val title: Int, @param:StringRes val text: Int) {
    DONE(R.string.plan_undo_done, R.string.plan_undo_done_text),

    /** The days a kept check-in holds stay easier (#1277): said without naming the check-in. */
    HELD(R.string.plan_undo_done, R.string.plan_undo_held_text),

    /** Not all longer long runs (#1219) came back. */
    LESS(R.string.plan_undo_done, R.string.plan_undo_less_text),

    /** An earlier tap undid it, and only that answer knows whether all of the plan came back. */
    ALREADY(R.string.plan_undo_done, R.string.plan_undo_already_text),

    /** The change keeps the longer long runs within limits that still hold. */
    LONG_RUNS(R.string.plan_undo_refused, R.string.plan_undo_long_runs_text),

    /** A check-in stops training or holds the days (#1277): said without naming it. */
    STAYS(R.string.plan_undo_refused, R.string.plan_undo_stays_text),
    REFUSED(R.string.plan_undo_refused, R.string.plan_undo_refused_text)
}

/**
 * Undoes [change] and says whether it is undone, also when an earlier tap did it: the second of two quick taps must not
 * answer that nothing happened. Never in demo mode, whose database may not be open yet when the app just started.
 */
internal suspend fun undoFromNotification(
    change: PlanChangeRef,
    adaptation: PlanAdaptation,
    plans: PlanRepository,
    prefs: UserPreferences
): UndoneFromNotification = try {
    val settings = prefs.currentOrNull()
    val undone = if (settings == null || settings.demoMode) null else adaptation.undo(change)
    when {
        undone == null -> UndoneFromNotification.REFUSED

        // "Easier days" is true of shorter long runs too.
        undone is UndoResult.Restored && undone.daysHeld -> UndoneFromNotification.HELD

        undone is UndoResult.Restored -> if (undone.less == null) UndoneFromNotification.DONE else UndoneFromNotification.LESS

        undone is UndoResult.Stays -> if (undone.longRuns) UndoneFromNotification.LONG_RUNS else UndoneFromNotification.STAYS

        plans.current()?.hasUndone(change) == true -> UndoneFromNotification.ALREADY

        else -> UndoneFromNotification.REFUSED
    }
} catch (e: IOException) {
    StrideLog.w("UndoPlan", "the plan could not be read or saved", e)
    UndoneFromNotification.REFUSED
}
