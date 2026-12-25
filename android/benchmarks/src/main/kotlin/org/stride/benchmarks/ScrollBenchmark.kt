package org.stride.benchmarks

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val ITERATIONS = 5

/** Frame timing while scrolling the main screens (ANDF-011, RVP-072), without and with the Baseline Profile. */
@RunWith(AndroidJUnit4::class)
class ScrollBenchmark {
    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun scrollTodayNoCompilation() = measureScroll(CompilationMode.None())

    @Test
    fun scrollTodayBaselineProfile() = measureScroll(WITH_PROFILE)

    @Test
    fun scrollRunsNoCompilation() = measureScroll(CompilationMode.None()) { openRuns() }

    @Test
    fun scrollRunsBaselineProfile() = measureScroll(WITH_PROFILE) { openRuns() }

    @Test
    fun scrollRunNoCompilation() = measureScroll(CompilationMode.None()) { openRun() }

    @Test
    fun scrollRunBaselineProfile() = measureScroll(WITH_PROFILE) { openRun() }

    @Test
    fun scrollPlanWeekNoCompilation() = measureScroll(CompilationMode.None()) { openPlanWeek() }

    @Test
    fun scrollPlanWeekBaselineProfile() = measureScroll(WITH_PROFILE) { openPlanWeek() }

    @Test
    fun scrollSessionNoCompilation() = measureScroll(CompilationMode.None()) { openSession() }

    @Test
    fun scrollSessionBaselineProfile() = measureScroll(WITH_PROFILE) { openSession() }

    @Test
    fun scrollRaceNoCompilation() = measureScroll(CompilationMode.None()) { openRace() }

    @Test
    fun scrollRaceBaselineProfile() = measureScroll(WITH_PROFILE) { openRace() }

    /** Opens the page from Today with [open] and measures only the scrolling. */
    private fun measureScroll(mode: CompilationMode, open: MacrobenchmarkScope.() -> Unit = {}) {
        // A plan from an earlier test changes Today, so every test starts from a new demo.
        var fresh = false
        rule.measureRepeated(
            packageName = TARGET_PACKAGE,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = mode,
            iterations = ITERATIONS,
            startupMode = StartupMode.WARM,
            setupBlock = {
                if (fresh) openToday() else openFreshDemo()
                fresh = true
                open()
            }
        ) {
            scrollPage()
        }
    }

    private companion object {
        val WITH_PROFILE = CompilationMode.Partial(BaselineProfileMode.Require)
    }
}
