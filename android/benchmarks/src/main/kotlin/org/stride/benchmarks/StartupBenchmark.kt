package org.stride.benchmarks

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val ITERATIONS = 5

/**
 * Cold startup to Today (ANDF-011), without and with the Baseline Profile.
 * `BaselineProfileMode.Require` fails the run when profileinstaller did not install
 * the profile shipped in the APK, so the nightly run also proves the release build
 * carries it.
 */
@RunWith(AndroidJUnit4::class)
class StartupBenchmark {
    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun coldStartupNoCompilation() = coldStartup(CompilationMode.None())

    @Test
    fun coldStartupBaselineProfile() = coldStartup(CompilationMode.Partial(BaselineProfileMode.Require))

    private fun coldStartup(mode: CompilationMode) {
        // A plan from an earlier test changes Today, so every test starts from a new demo.
        var fresh = false
        rule.measureRepeated(
            packageName = TARGET_PACKAGE,
            metrics = listOf(StartupTimingMetric()),
            compilationMode = mode,
            iterations = ITERATIONS,
            startupMode = StartupMode.COLD,
            setupBlock = {
                // A fresh install lands on onboarding: get into the demo once, so every measured start opens on Today.
                // COLD kills the process before measuring.
                if (!fresh) openFreshDemo()
                fresh = true
                pressHome()
            }
        ) {
            startActivityAndWait()
            waitForToday()
        }
    }
}
