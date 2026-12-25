package org.stride.feature.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.glance.appwidget.updateAll
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import javax.inject.Inject

/** The home screen's side of the widgets, faked in tests. */
interface WidgetHost {
    /** At least one of the widgets is on a home screen. */
    fun isPlaced(): Boolean

    /** Draws every placed widget again. */
    suspend fun redraw()

    /** Wakes [DayChangeReceiver] at [at], just after midnight; null cancels it. */
    fun wakeAt(at: Instant?)
}

class GlanceWidgetHost @Inject constructor(@ApplicationContext private val context: Context) : WidgetHost {
    override fun isPlaced(): Boolean {
        val manager = AppWidgetManager.getInstance(context) ?: return false
        return listOf(TodayWidgetReceiver::class.java, RaceWidgetReceiver::class.java)
            .any { manager.getAppWidgetIds(ComponentName(context, it)).isNotEmpty() }
    }

    override suspend fun redraw() {
        TodayGlanceWidget().updateAll(context)
        RaceGlanceWidget().updateAll(context)
    }

    override fun wakeAt(at: Instant?) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val wake = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, DayChangeReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        // Inexact is fine (no exact-alarm permission): a few minutes past midnight.
        if (at == null) alarms.cancel(wake) else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), wake)
    }
}
