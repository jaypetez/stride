package org.stride.feature.widget

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The day a check-in stopped coaching, kept on disk. The check-in itself is never saved (PLAN-064), so a new process
 * would show today's workout again; outside the app nobody could then see that the athlete was told to stop. So the
 * widgets and the morning report treat the day as halted until midnight. Only the date is kept, never the answer.
 *
 * Reads and writes the disk: call it off the main thread.
 */
@Singleton
class SafetyStops @Inject constructor(@ApplicationContext private val context: Context) {
    private val store by lazy { context.getSharedPreferences(FILE, Context.MODE_PRIVATE) }
    private val recorded = MutableStateFlow(0)

    /** Changes with every new stop, for observers to read [isStopped] again. */
    val changes: StateFlow<Int> = recorded.asStateFlow()

    /** Coaching was stopped on [date] (YYYY-MM-DD); [demo] keeps a stop tried out in demo mode out of the real days. */
    fun record(date: String, demo: Boolean) {
        if (isStopped(date, demo)) return
        store.edit(commit = true) { putString(key(demo), date) }
        recorded.value++
    }

    fun isStopped(date: String, demo: Boolean): Boolean = store.getString(key(demo), null) == date

    /** Forgets every stop ("Delete all data"). */
    fun clear() {
        if (store.all.isEmpty()) return
        store.edit(commit = true) { clear() }
        recorded.value++
    }

    private fun key(demo: Boolean) = if (demo) "stopped_demo" else "stopped"

    private companion object {
        const val FILE = "stride_safety_stop"
    }
}
