package org.stride.feature.widget

import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideLog
import org.stride.core.data.insights.InsightsRepository
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanRepository
import org.stride.core.datastore.UserPreferences

/** What can change a widget: a sync, the plan, a check-in, the settings and demo mode, and the date. */
class WidgetTriggers @Inject constructor(
    private val insights: InsightsRepository,
    private val adaptation: PlanAdaptation,
    private val plans: PlanRepository,
    private val progress: PlanProgressRepository,
    private val prefs: UserPreferences
) {
    /** Emits after each change (a check-in counts without a plan too). Reads the database: collect it only while a widget is placed. */
    fun changes(): Flow<Unit> = merge(
        combine(insights.observeToday(), adaptation.state, plans.plan, progress.progress, prefs.settings) { _, _, _, _, _ -> },
        adaptation.answered.map { }
    )
}

/**
 * Keeps the placed widgets current. The app starts it once per process ([start]); with no widget on a home screen it
 * reads nothing. Midnight and clock changes come through [DayChangeReceiver].
 */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@Singleton
class WidgetUpdater @Inject constructor(
    private val source: WidgetSource,
    private val triggers: WidgetTriggers,
    private val host: WidgetHost,
    private val clock: StrideClock
) {
    private val latest = MutableStateFlow<WidgetSnapshot?>(null)
    private val placed = MutableStateFlow(false)
    private val mutex = Mutex()

    /** What the widgets draw; a running Glance session follows it. */
    val snapshots: StateFlow<WidgetSnapshot?> = latest.asStateFlow()

    fun start(scope: CoroutineScope) {
        placed.value = host.isPlaced()
        scope.launch {
            placed.flatMapLatest { on -> if (on) triggers.changes() else emptyFlow() }
                .debounce(SETTLE_MS)
                .collect { refresh() }
        }
    }

    /** A widget was added, removed or asked to update by the system (which also happens after a restart). */
    fun onPlacementChanged() {
        val on = host.isPlaced()
        placed.value = on
        // Nothing follows the changes without a widget, so the next one placed must not start from an old day's text.
        if (!on) latest.value = null
        host.wakeAt(if (on) nextMidnight() else null)
    }

    /** The day may have changed: read it again, draw, and wait for the next midnight. */
    suspend fun onDayChanged() {
        if (!host.isPlaced()) return
        host.wakeAt(nextMidnight())
        refresh()
    }

    /** The snapshot to draw now: the last one while it is today's, else a new one. */
    suspend fun current(): WidgetSnapshot? {
        latest.value?.takeIf { it.date == clock.today().toString() }?.let { return it }
        return mutex.withLock { read()?.also { latest.value = it } }
    }

    /** Reads everything again and draws the widgets when something changed. */
    suspend fun refresh() {
        val changed = mutex.withLock {
            val next = read()
            (next != null && next != latest.value).also { if (it) latest.value = next }
        }
        if (changed) host.redraw()
    }

    @Suppress("TooGenericExceptionCaught") // a widget that cannot be read keeps what it shows; cancellation is rethrown
    private suspend fun read(): WidgetSnapshot? = try {
        source.snapshot()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        StrideLog.w("WidgetUpdater", "reading the widget data failed", e)
        null
    }

    private fun nextMidnight(): Instant = clock.today().plusDays(1).atStartOfDay(clock.zone()).toInstant().plusSeconds(MIDNIGHT_MARGIN_SEC)

    private companion object {
        /** A sync writes many rows: draw once it is quiet. */
        const val SETTLE_MS = 750L
        const val MIDNIGHT_MARGIN_SEC = 5L
    }
}
