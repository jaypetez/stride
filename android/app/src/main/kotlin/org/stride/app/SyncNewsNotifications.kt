package org.stride.app

import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import org.stride.core.common.StrideLog
import org.stride.core.data.local.LocalDataCleaner
import org.stride.core.data.plan.AdaptationKind
import org.stride.core.data.plan.PlanChangeRef
import org.stride.core.data.sync.SyncNews
import org.stride.core.data.sync.SyncNewsNotifier
import org.stride.core.datastore.SyncNotification
import org.stride.core.designsystem.R as DesignR
import org.stride.core.ui.Format

/** One kind's channel, id and what a lock screen may show of it. */
private enum class NewsChannel(
    val kind: SyncNotification,
    val id: String,
    val notificationId: Int,
    @param:StringRes val title: Int,
    @param:StringRes val description: Int
) {
    RUN(SyncNotification.RUN_SYNCED, "run-synced", 7_01, R.string.run_synced_channel, R.string.run_synced_channel_description),
    PLAN(SyncNotification.PLAN_CHANGED, "plan-changed", 7_02, R.string.plan_changed_channel, R.string.plan_changed_channel_description),
    KEY(SyncNotification.KEY_EXPIRES, "key-expires", 7_03, R.string.key_expires_channel, R.string.key_expires_channel_description);

    companion object {
        fun of(kind: SyncNotification) = entries.first { it.kind == kind }
    }
}

/**
 * "Run synced", "Your plan changed" and "Your Garmin key expires" (RVP-024), each on its own channel. Tapping one opens its
 * page through a `stride://` link; "Undo" works without opening the app ([UndoPlanReceiver]). Why the plan changed is
 * said in one of a few fixed sentences, never the plan's own reasons, which can be about the runner's health.
 */
class AndroidSyncNewsNotifier @Inject constructor(@ApplicationContext private val context: Context) :
    SyncNewsNotifier,
    LocalDataCleaner {
    override fun canNotify(): Boolean = context.mayNotify()

    override fun isAppOpen(): Boolean {
        val state = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(state)
        return state.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    override fun notify(news: SyncNews) = when (news) {
        is SyncNews.RunSynced -> post(NewsChannel.RUN, runTitle(news), runText(news), runLink(news))

        is SyncNews.PlanChanged -> post(NewsChannel.PLAN, text(R.string.plan_changed), planText(news.because), PLAN_LINK) {
            // On a locked phone it asks to unlock first (Android 12+).
            addAction(
                NotificationCompat.Action.Builder(0, text(R.string.plan_changed_undo), UndoPlanReceiver.intent(context, news.change))
                    .setAuthenticationRequired(true)
                    .build()
            )
        }

        is SyncNews.KeyExpires -> post(
            NewsChannel.KEY,
            text(if (news.expired) R.string.key_expired else R.string.key_expires),
            if (news.expired) text(R.string.key_expired_text) else context.getString(R.string.key_expires_text, Format.day(news.on)),
            KEY_LINK
        )
    }

    /** Says in place of the "plan changed" notification what its "Undo" did. */
    fun notifyUndone(undone: Boolean) = post(
        NewsChannel.PLAN,
        text(if (undone) R.string.plan_undo_done else R.string.plan_undo_refused),
        text(if (undone) R.string.plan_undo_done_text else R.string.plan_undo_refused_text),
        PLAN_LINK
    ) {
        setSilent(true)
        setTimeoutAfter(UNDONE_SHOWN_MS)
    }

    override fun cancel(kind: SyncNotification) = NotificationManagerCompat.from(context).cancel(NewsChannel.of(kind).notificationId)

    /** "Delete all data". */
    override suspend fun clean() = SyncNotification.entries.forEach(::cancel)

    private fun text(@StringRes res: Int): String = context.getString(res)

    private fun runTitle(news: SyncNews.RunSynced): String {
        val metres = news.distanceM
        return when {
            news.runs > 1 -> context.resources.getQuantityString(R.plurals.runs_synced, news.runs, news.runs)
            metres == null -> text(R.string.run_synced)
            else -> context.getString(R.string.run_synced_distance, Format.distanceWithUnit(metres, news.units, 1))
        }
    }

    private fun runText(news: SyncNews.RunSynced): String =
        news.session?.let { context.getString(R.string.run_synced_session, it) } ?: text(R.string.run_synced_open)

    /** Runs from Health Connect have negative ids, which no link can name: their list has them. */
    private fun runLink(news: SyncNews.RunSynced): String =
        if (news.runs == 1 && news.activityId > 0) "$RUNS_LINK/${news.activityId}" else RUNS_LINK

    private fun planText(because: AdaptationKind): String = text(
        when (because) {
            AdaptationKind.CHECKPOINT_RAISE -> R.string.plan_changed_raise
            AdaptationKind.GAP -> R.string.plan_changed_gap
            AdaptationKind.EASED -> R.string.plan_changed_eased
            AdaptationKind.MANUAL -> R.string.plan_changed_text
        }
    )

    @Suppress("MissingPermission") // canNotify() is checked first; a revoked permission throws SecurityException, caught below
    private fun post(
        channel: NewsChannel,
        title: String,
        text: String,
        link: String,
        more: NotificationCompat.Builder.() -> Unit = {}
    ) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel.id, text(channel.title), NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = text(channel.description) }
        )
        val open = Intent(Intent.ACTION_VIEW, link.toUri()).setPackage(context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val notification = NotificationCompat.Builder(context, channel.id)
            .setSmallIcon(DesignR.drawable.ph_person_simple_run)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(
                PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            )
            .setAutoCancel(true)
            .privateOnLockScreen(context, channel.id, channel.title)
            .apply(more)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(channel.notificationId, notification)
        } catch (denied: SecurityException) {
            StrideLog.w("SyncNews", "notification permission revoked", denied)
        }
    }

    internal companion object {
        const val PLAN_LINK = "stride://plan"
        const val RUNS_LINK = "stride://progress/runs"
        const val KEY_LINK = "stride://you/garmin"
        private val UNDONE_SHOWN_MS = TimeUnit.MINUTES.toMillis(1)

        fun channelId(kind: SyncNotification): String = NewsChannel.of(kind).id

        fun notificationId(kind: SyncNotification): Int = NewsChannel.of(kind).notificationId
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class SyncNewsModule {
    @Binds
    abstract fun notifier(impl: AndroidSyncNewsNotifier): SyncNewsNotifier

    @Binds
    @IntoSet
    abstract fun cleaner(impl: AndroidSyncNewsNotifier): LocalDataCleaner
}
