package org.stride.benchmarks

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val ITERATIONS = 5

/** Frame timing while scrolling the Runs feed (ANDF-011), without and with the Baseline Profile. */
@RunWith(AndroidJUnit4::class)
class ScrollBenchmark {
    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun scrollRunsNoCompilation() = measureScroll(CompilationMode.None())

    @Test
    fun scrollRunsBaselineProfile() = measureScroll(CompilationMode.Partial(BaselineProfileMode.Require))

    private fun measureScroll(mode: CompilationMode) = rule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        compilationMode = mode,
        iterations = ITERATIONS,
        startupMode = StartupMode.WARM,
        setupBlock = {
            pressHome()
            startActivityAndWait()
            onboardIntoDemoIfNeeded()
            waitForToday()
            openRuns()
        }
    ) {
        scrollRuns()
    }
}
