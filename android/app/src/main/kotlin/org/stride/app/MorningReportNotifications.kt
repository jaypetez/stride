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

/**
 * The morning report notification (MVP-028) on its own channel: the shared report's title and body; tapping it opens
 * Today through the `stride://today` deep link (NAV-021). One per day, so a newer one replaces the last.
 */
class AndroidMorningReportNotifier @Inject constructor(@ApplicationContext private val context: Context) : MorningReportNotifier {
    override fun canNotify(): Boolean {
        val permitted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        return permitted && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    @Suppress("MissingPermission") // canNotify() is checked first; a revoked permission throws SecurityException, caught below
    override fun notify(report: MorningReport) {
        createChannel()
        val open = Intent(Intent.ACTION_VIEW, TODAY_LINK.toUri()).setPackage(context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val tap = PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(DesignR.drawable.ph_person_simple_run)
            .setContentTitle(report.title)
            .setContentText(report.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(report.body))
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (denied: SecurityException) {
            StrideLog.w("MorningReport", "notification permission revoked", denied)
        }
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
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class MorningReportModule {
    @Binds
    abstract fun notifier(impl: AndroidMorningReportNotifier): MorningReportNotifier
}
