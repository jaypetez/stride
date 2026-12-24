package org.stride.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import org.stride.core.common.StrideLog
import org.stride.core.data.sync.MorningReportNotifier
import org.stride.core.designsystem.R as DesignR
import org.stride.core.shared.morning.MorningReport
import org.stride.feature.widget.SafetyStops

/**
 * The morning report notification (MVP-028) on its own channel: the shared report's title and body; tapping it opens
 * Today through the `stride://today` deep link (NAV-021), and its buttons open today's session, the check-in and the
 * coach the same way, so they work with the app closed. One per day, so a newer one replaces the last.
 *
 * After a safety stop it shows no workout, no readiness and no way to one: only that coaching is paused, and the check-in.
 */
class AndroidMorningReportNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val stops: SafetyStops
) : MorningReportNotifier {
    override fun canNotify(): Boolean {
        val permitted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        return permitted && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    @Suppress("MissingPermission") // canNotify() is checked first; a revoked permission throws SecurityException, caught below
    override fun notify(report: MorningReport) {
        createChannel()
        // The report is never posted in demo mode, so only a real stop counts.
        val halted = report.halted || stops.isStopped(report.date, demo = false)
        val title = if (halted) context.getString(R.string.morning_report_paused) else report.title
        val body = if (halted) context.getString(R.string.morning_report_paused_why) else report.body
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(DesignR.drawable.ph_person_simple_run)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setContentIntent(open(TODAY_LINK, dismiss = false))
            .setAutoCancel(true)
            .apply {
                actions(report, halted).forEach { (label, link) -> addAction(0, context.getString(label), open(link, dismiss = true)) }
            }
            .build()
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (denied: SecurityException) {
            StrideLog.w("MorningReport", "notification permission revoked", denied)
        }
    }

    /** The buttons, as label and link: the session only when the plan has one today. */
    private fun actions(report: MorningReport, halted: Boolean): List<Pair<Int, String>> = when {
        halted -> listOf(R.string.morning_report_check_in to CHECK_IN_LINK)

        else -> listOfNotNull(
            (R.string.morning_report_open_session to "$SESSION_LINK/${report.date}").takeIf { report.planSession },
            R.string.morning_report_check_in to CHECK_IN_LINK,
            R.string.morning_report_ask_coach to COACH_LINK
        )
    }

    /** Opens [link]; every link is its own data URI, so the pending intents never overwrite each other. */
    private fun open(link: String, dismiss: Boolean): PendingIntent {
        val intent = Intent(Intent.ACTION_VIEW, link.toUri()).setPackage(context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (dismiss) intent.putExtra(EXTRA_DISMISS, true)
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    override fun cancel() = NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.morning_report_channel),
            NotificationManager.IMPORTANCE_DEFAULT
        )
            .apply { description = context.getString(R.string.morning_report_channel_description) }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "morning-report"
        const val NOTIFICATION_ID = 6_30
        const val TODAY_LINK = "stride://today"
        const val CHECK_IN_LINK = "stride://today/checkin"
        const val COACH_LINK = "stride://coach"
        private const val SESSION_LINK = "stride://plan/day"

        /** On a button's intent: MainActivity takes the notification away. */
        const val EXTRA_DISMISS = "org.stride.app.DISMISS_MORNING_REPORT"
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class MorningReportModule {
    @Binds
    abstract fun notifier(impl: AndroidMorningReportNotifier): MorningReportNotifier
}
