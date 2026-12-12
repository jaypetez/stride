package org.stride.benchmarks

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Generates `app/src/main/generated/baselineProfiles/baseline-prof.txt` (ANDF-011):
 * `./gradlew -p android :app:generateBaselineProfile` runs it on the `pixel6Api34`
 * Gradle Managed Device. The journey is the app's critical path: cold start (through
 * onboarding into the demo on a fresh install), Today, then the Runs feed.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() = rule.collect(packageName = TARGET_PACKAGE, includeInStartupProfile = true) {
        pressHome()
        startActivityAndWait()
        onboardIntoDemoIfNeeded()
        waitForToday()
        openRuns()
        scrollRuns()
    }
}
