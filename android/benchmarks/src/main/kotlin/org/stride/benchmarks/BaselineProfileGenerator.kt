package org.stride.benchmarks

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The generator stops earlier once an iteration finds nothing new; this only bounds the nightly job. */
private const val MAX_ITERATIONS = 5

/**
 * Generates `app/src/main/generated/baselineProfiles/` (ANDF-011, RVP-072):
 * `./gradlew -p android :app:generateBaselineProfile` runs it on the `pixel6Api34` Gradle Managed Device and merges the
 * two journeys into `baseline-prof.txt`. `startup-prof.txt` holds the first one alone: R8 puts that code first in the
 * app, so it must stay what a start needs.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    /** A cold start to Today, the first time through onboarding into the demo. */
    @Test
    fun startup() = rule.collect(
        packageName = TARGET_PACKAGE,
        maxIterations = MAX_ITERATIONS,
        includeInStartupProfile = true
    ) { openToday() }

    /** Today, the Runs feed, a run, the plan's week, a session and the race page, each opened and scrolled. */
    @Test
    fun screens() = rule.collect(packageName = TARGET_PACKAGE, maxIterations = MAX_ITERATIONS) {
        val pages = listOf<() -> Unit>({}, { openRuns() }, { openRun() }, { openPlanWeek() }, { openSession() }, { openRace() })
        pages.forEach { open ->
            openToday()
            open()
            scrollPage()
        }
    }
}
