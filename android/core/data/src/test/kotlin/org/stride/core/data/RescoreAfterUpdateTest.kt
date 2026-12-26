package org.stride.core.data

import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.coroutines.CoroutineContext
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.metrics.ScienceMetricsRecomputer
import org.stride.core.database.toEntity
import org.stride.core.model.Activity
import org.stride.core.model.DataSource
import org.stride.core.model.SportType

/** #1072: walks and hikes an earlier version scored by running pace are scored again when the updated app starts. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RescoreAfterUpdateTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private class CountingDispatcher(private val delegate: CoroutineDispatcher) : CoroutineDispatcher() {
        var dispatched = 0

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            dispatched++
            delegate.dispatch(context, block)
        }
    }

    private fun activity(id: Long, date: LocalDate, sport: SportType) = Activity(
        id = id,
        name = sport.label,
        sport = sport,
        startEpochSec = date.atTime(7, 0).toEpochSecond(ZoneOffset.UTC),
        timeZone = "UTC",
        durationSec = 7200.0,
        movingTimeSec = 7200.0,
        distanceM = 9000.0,
        elevationGainM = 30.0,
        avgHr = null,
        maxHr = null,
        avgSpeedMps = 1.25,
        maxSpeedMps = 2.0,
        avgCadenceSpm = null,
        calories = 500.0,
        source = DataSource.GARMIN
    )

    /** Every walk's and hike's row as the version before stored it, with the daily loads that came of it. */
    private suspend fun TestEnv.storeAsBefore() {
        val today = clock.today()
        val all = (0L..20L).map { back ->
            activity(back + 1, today.minusDays(back), if (back % 3 == 0L) SportType.HIKE else SportType.WALK)
        }
        db.activityDao().upsert(all.map { it.toEntity(clock.zone()) })
        recomputer.recompute(null, null)
        db.metricsDao().upsertActivityMetrics(db.metricsDao().allActivityMetrics().map { it.copy(load = it.load * 4, loadMethod = "rtss") })
        db.metricsDao().replaceDailyLoadsFrom(
            "0000-01-01",
            db.metricsDao().allDailyLoads().map { it.copy(load = it.load * 4, ctl = it.ctl * 4, atl = it.atl * 4, tsb = it.tsb * 4) }
        )
    }

    @Test
    fun oldWalksAreScoredAgainWithoutASyncOffTheCallersThreadAndTodayShowsIt() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.storeAsBefore()
        val before = assertNotNull(env.today().current().data.form)

        val background = CountingDispatcher(StandardTestDispatcher(testScheduler))
        val recomputer = ScienceMetricsRecomputer(env.holder, env.prefs, env.clock, background)
        assertTrue(recomputer.recomputeIfOutdated())
        assertTrue(background.dispatched > 0, "worked out on the injected background dispatcher")
        assertTrue(env.db.metricsDao().allActivityMetrics().none { it.loadMethod == "rtss" })
        val after = assertNotNull(env.today().current().data.form)
        assertEquals(before.date, after.date)
        assertTrue(after.ctl < before.ctl / 2, "Today shows the new form: ${before.ctl} -> ${after.ctl}")
        assertEquals(null, env.prefs.settings.first().lastSyncFailure)

        val stored = env.db.metricsDao().allActivityMetrics()
        assertFalse(recomputer.recomputeIfOutdated(), "only once")
        assertEquals(stored, env.db.metricsDao().allActivityMetrics())
    }

    @Test
    fun anEmptyHistoryAndOneOfThisVersionAreLeftAlone() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        assertFalse(env.recomputer.recomputeIfOutdated())
        env.db.activityDao().upsert(listOf(activity(1, env.clock.today(), SportType.WALK).toEntity(env.clock.zone())))
        env.recomputer.recompute(null, null)
        assertFalse(env.recomputer.recomputeIfOutdated())
        val rows = env.db.metricsDao().allActivityMetrics()
        env.db.metricsDao().upsertActivityMetrics(rows.map { it.copy(engineVersion = it.engineVersion - 1) })
        assertTrue(env.recomputer.recomputeIfOutdated(), "an older engine")
    }
}
