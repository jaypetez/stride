package org.stride.feature.widget

import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideLog
import org.stride.core.data.today.TodayRepository

/**
 * What can change a widget: whatever changes Today's one answer. That is a sync, the plan, each answer to a check-in
 * (illness or pain, given, changed or withdrawn), the settings, demo mode and the date.
 */
class WidgetTriggers @Inject constructor(private val today: TodayRepository) {
    /** Emits after each change. Reads the database, so it is collected only while a widget is placed. */
    fun changes(): Flow<Unit> = today.observe().map { }

    /** The check-in answers kept now: only whether they changed matters here, nothing of them is ever drawn. */
    suspend fun answers(): List<Any?> = today.answersKept()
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

    /** The check-in answers [latest] was worked out with. */
    private var drawnWith: List<Any?>? = null

    /** This process has refreshed once: until then a widget can still show what an earlier process drew. */
    private var refreshed = false

    /** What the widgets draw; a running Glance session follows it. */
    val snapshots: StateFlow<WidgetSnapshot?> = latest.asStateFlow()

    fun start(scope: CoroutineScope) {
        placed.value = host.isPlaced()
        scope.launch {
            placed.flatMapLatest { on -> if (on) followed() else emptyFlow() }
                .debounce(SETTLE_MS)
                .collect { refresh() }
        }
    }

    /** The changes, followed again after a failure: the widgets must not stand still until the app is opened anew. */
    private fun followed(): Flow<Unit> = triggers.changes().retryWhen { e, _ ->
        StrideLog.w("WidgetUpdater", "following the widget data failed", e)
        delay(RETRY_MS)
        true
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
        return mutex.withLock {
            update()
            latest.value
        }
    }

    /**
     * Reads everything again and draws the widgets when something changed. A first read that fails draws them once too:
     * another day's text from an earlier process, or one from before a check-in, must not stay.
     */
    suspend fun refresh() {
        val draw = mutex.withLock {
            val first = !refreshed
            refreshed = true
            update() || (first && latest.value == null)
        }
        if (draw) host.redraw()
    }

    /**
     * Reads into [latest]; true when that changed. What cannot be read keeps today's text, but never another day's, nor
     * one from before a check-in was answered: that may rule out the run it shows.
     */
    private suspend fun update(): Boolean {
        // Before the day is read: an answer given meanwhile then counts as a new one.
        val answers = read("the check-in") { triggers.answers() }
        val read = read("the widget data") { source.snapshot() }
        val drawn = latest.value
        val sameAnswers = answers != null && answers == drawnWith
        val next = read ?: drawn?.takeIf { sameAnswers && it.date == clock.today().toString() }
        if (read != null) drawnWith = answers
        latest.value = next
        return next != drawn
    }

    @Suppress("TooGenericExceptionCaught") // a widget that cannot be read keeps what it shows; its own cancellation is rethrown
    private suspend fun <T> read(what: String, block: suspend () -> T?): T? = try {
        block()
    } catch (cancelled: CancellationException) {
        // Room cancels the queries of a database that closes (demo mode on or off). That ends this read, not the updater.
        currentCoroutineContext().ensureActive()
        StrideLog.w("WidgetUpdater", "reading $what was cut off", cancelled)
        null
    } catch (e: Exception) {
        StrideLog.w("WidgetUpdater", "reading $what failed", e)
        null
    }

    private fun nextMidnight(): Instant = clock.today().plusDays(1).atStartOfDay(clock.zone()).toInstant().plusSeconds(MIDNIGHT_MARGIN_SEC)

    private companion object {
        /** A sync writes many rows: draw once it is quiet. */
        const val SETTLE_MS = 750L
        const val RETRY_MS = 30_000L
        const val MIDNIGHT_MARGIN_SEC = 5L
    }
}
