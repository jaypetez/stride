package org.stride.core.data

import kotlin.math.exp
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.database.entity.DailyLoadEntity

/**
 * #916: the daily-load series only reaches the last recompute. Read on a later day before any sync, Today's form and a
 * new plan's guardrail seed are today's (CTL/ATL decayed through the rest days), not the last stored row's.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StaleFormTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun todayAndTheGuardrailSeedDecayTheLastStoredRowThroughToday() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        // The clock reads 2026-11-01; the last sync recomputed through 2026-10-29.
        env.db.metricsDao().upsertDailyLoads(listOf(row("2026-10-28", 0.0, 51.0, 62.0, -12.0), row("2026-10-29", 120.0, 50.0, 60.0, -11.0)))

        val form = assertNotNull(env.insights().today().form)
        assertEquals("2026-11-01", form.date)
        assertEquals(50.0 * exp(-3 / 42.0), form.ctl, 0.006)
        assertEquals(60.0 * exp(-3 / 7.0), form.atl, 0.006)
        assertEquals(50.0 * exp(-2 / 42.0) - 60.0 * exp(-2 / 7.0), form.tsb, 0.006)

        val seed = env.plans.guardrailContext()
        assertEquals(form.ctl, assertNotNull(seed.seedCtl), 0.0)
        assertEquals(form.atl, assertNotNull(seed.seedAtl), 0.0)
    }

    private fun row(date: String, load: Double, ctl: Double, atl: Double, tsb: Double) =
        DailyLoadEntity(date, load, ctl, atl, tsb, acuteLoad = null, chronicLoad = null, acwr = null)
}
