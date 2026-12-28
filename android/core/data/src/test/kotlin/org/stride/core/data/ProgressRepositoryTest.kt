package org.stride.core.data

import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.insights.ProgressRepository
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.data.repository.RaceRepository
import org.stride.core.data.repository.RunFeelRepository
import org.stride.core.data.repository.RunReviewRepository
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.metrics.MetricRange
import org.stride.core.shared.metrics.normalRange
import org.stride.core.shared.metrics.trend

/** What the Progress hub, running load and week review read over Room. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProgressRepositoryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun TestEnv.repository(d: CoroutineDispatcher): ProgressRepository {
        val reviews = RunReviewRepository(
            ActivityRepository(holder),
            RaceRepository(holder, clock, d),
            RunFeelRepository(holder, clock, d),
            plans,
            progress,
            adaptation,
            holder,
            prefs,
            clock,
            d
        )
        return ProgressRepository(insights(d), reviews, progress, holder, prefs, clock, d)
    }

    @Test
    fun theOverviewMatchesTheMetricPages() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, dispatcher).load(env.db)
        val repository = env.repository(dispatcher)

        val overview = repository.observeOverview().first()
        val form = overview.metrics.detail(MetricId.FORM, MetricRange.THREE_MONTHS)
        assertEquals(form.series.last().value, overview.season.last().form)
        assertEquals(form.trend()?.last()?.value, overview.sparks.getValue(MetricId.FORM).values.last())
        assertNull(overview.metrics.detail(MetricId.FITNESS, MetricRange.THREE_MONTHS).trend(), "fitness is already smooth")
        assertEquals(
            overview.metrics.detail(MetricId.RESTING_HR, MetricRange.THREE_MONTHS).normalRange(),
            overview.sparks.getValue(MetricId.RESTING_HR).normal
        )

        val month = repository.observeRunningLoad(flowOf(MetricRange.FOUR_WEEKS)).first()
        assertEquals(4, month.weeks.size)
        assertEquals(overview.loadWeeks.takeLast(4), month.weeks)
        val everything = repository.observeRunningLoad(flowOf(MetricRange.ALL)).first()
        assertTrue(everything.weeks.size > overview.loadWeeks.size)

        val first = assertNotNull(repository.observeFirstWeek().first())
        assertEquals(DayOfWeek.MONDAY, first.dayOfWeek)
        assertTrue(first < LocalDate.parse("2026-10-26"))
    }

    @Test
    fun withoutRunsThereIsNothingToShow() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val repository = TestEnv(this, dispatcher, tmp.root).repository(dispatcher)
        val overview = repository.observeOverview().first()
        assertTrue(overview.season.isEmpty())
        assertNull(overview.load)
        assertNull(overview.calendar)
        assertNull(repository.observeFirstWeek().first())
        assertNull(repository.observeRunningLoad(flowOf(MetricRange.ALL)).first().overview)
    }
}
