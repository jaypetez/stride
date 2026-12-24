package org.stride.feature.widget

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.stride.core.common.ApplicationScope

/** Glance widgets and receivers are made by the system, so they reach the graph through here. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetEntryPoint {
    fun widgetUpdater(): WidgetUpdater

    @ApplicationScope
    fun applicationScope(): CoroutineScope

    companion object {
        fun of(context: Context): WidgetEntryPoint =
            EntryPointAccessors.fromApplication(context.applicationContext, WidgetEntryPoint::class.java)
    }
}

/** Tells [WidgetUpdater] when a widget is placed, removed or updated by the system. */
abstract class StrideWidgetReceiver : GlanceAppWidgetReceiver() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        WidgetEntryPoint.of(context).widgetUpdater().onPlacementChanged()
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        WidgetEntryPoint.of(context).widgetUpdater().onPlacementChanged()
    }
}

class TodayWidgetReceiver : StrideWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TodayGlanceWidget()
}

class RaceWidgetReceiver : StrideWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = RaceGlanceWidget()
}

/** Just after midnight, and when the clock or time zone changes: the widgets move to the new day. */
class DayChangeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // The alarm has no action; anything else but the two clock broadcasts is not ours.
        if (intent.action != null && intent.action !in CLOCK_ACTIONS) return
        val app = WidgetEntryPoint.of(context)
        val pending = goAsync()
        app.applicationScope().launch {
            try {
                app.widgetUpdater().onDayChanged()
            } finally {
                pending?.finish()
            }
        }
    }

    private companion object {
        val CLOCK_ACTIONS = setOf(Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED)
    }
}
