package org.stride.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.stride.core.common.ApplicationScope
import org.stride.core.data.sync.MorningReportScheduling
import org.stride.core.datastore.UserPreferences

/**
 * Moves the scheduled morning report (MVP-028) to the chosen time in the new zone. Its run waits a fixed delay, so after
 * a flight the first report would otherwise come at the old zone's hour.
 */
@AndroidEntryPoint
class TimeZoneChangeReceiver : BroadcastReceiver() {
    @Inject lateinit var morningReport: MorningReportScheduling

    @Inject lateinit var prefs: UserPreferences

    @Inject @ApplicationScope
    lateinit var appScope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_TIMEZONE_CHANGED) return
        val pending = goAsync()
        appScope.launch {
            try {
                prefs.current().takeIf { it.morningReportEnabled }?.let { morningReport.schedule(it.morningReportMinute) }
            } finally {
                pending?.finish()
            }
        }
    }
}
