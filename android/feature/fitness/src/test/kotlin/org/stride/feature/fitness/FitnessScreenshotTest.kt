package org.stride.feature.fitness

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.core.data.insights.FitnessInsights
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.model.RaceDistance
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.testing.ScreenshotVariant
import org.stride.core.testing.captureScreenshot
import org.stride.core.testing.variantPath

/** Fitness in demo mode (MVP-016), built from the real demo pipeline. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class FitnessScreenshotTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun demoState(range: FitnessRange, elevatedRestingHr: Boolean = false): FitnessUiState {
        lateinit var state: FitnessUiState
        runTest {
            val fx = DemoDataFixture(this, tmp.root)
            fx.loadDemo()
            if (elevatedRestingHr) fx.elevateRestingHr()
            val insights = fx.insights.fitness()
            state = FitnessUiState(isLoading = false, range = range, window = pmcWindow(insights.pmc, range), insights = insights)
        }
        return state
    }

    private fun snap(name: String, state: FitnessUiState, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT) {
        for (dark in listOf(false, true)) {
            val theme = if (dark) "dark" else "light"
            captureScreenshot(
                variantPath("src/test/screenshots/fitness_$name", variant, theme),
                variant = variant,
                accessibilityChecks = !dark
            ) {
                StrideTheme(darkTheme = dark) { FitnessScreen(state = state, onSelectRange = {}) }
            }
        }
    }

    @Test
    fun demo() = snap("demo", demoState(FitnessRange.THREE_MONTHS))

    /** Full scroll height: resting HR, zones, VDOT, predictions and zone tables. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h3000dp-xxhdpi")
    fun demoFullSixMonths() = snap("demo_full_6m", demoState(FitnessRange.SIX_MONTHS))

    /** RACE-024: the resting-HR trend with its baseline band, the last mornings elevated above it. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1400dp-xxhdpi")
    fun restingHrElevated() = snap("rhr_elevated", demoState(FitnessRange.THREE_MONTHS, elevatedRestingHr = true))

    /** RACE-020: the training calendar card alone (26-week heatmap and streak tiles), from the demo pipeline. */
    @Test
    fun calendar() {
        val insights = checkNotNull(demoState(FitnessRange.THREE_MONTHS).insights)
        val heatmap = checkNotNull(insights.calendar)
        val streaks = checkNotNull(insights.streaks)
        for (dark in listOf(false, true)) {
            val theme = if (dark) "dark" else "light"
            captureScreenshot("src/test/screenshots/fitness_calendar_$theme.png", accessibilityChecks = !dark) {
                StrideTheme(darkTheme = dark) { CalendarCard(heatmap, streaks) }
            }
        }
    }

    /**
     * PLAN-065: the VDOT card with a half-marathon race plan: the predicted time as the hero numeral, the step chart with
     * its evidence marks, the estimate band to race day and the goal line, the fused predictions and the open table.
     */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h2200dp-xxhdpi")
    fun vdotProgression() {
        lateinit var insights: FitnessInsights
        runTest {
            val fx = DemoDataFixture(this, tmp.root)
            fx.loadDemo()
            fx.plans.create(PlanRequest(RaceDistance.HALF, LocalDate.parse("2027-02-28"), goalTimeSec = 6000.0))
            insights = fx.insights.fitness()
        }
        for (dark in listOf(false, true)) {
            val theme = if (dark) "dark" else "light"
            captureScreenshot("src/test/screenshots/fitness_vdot_goal_$theme.png", accessibilityChecks = !dark) {
                StrideTheme(darkTheme = dark) {
                    VdotCard(insights.vdotHistory, insights.currentVdot, insights.predictions, tableOpen = true)
                }
            }
        }
    }

    @Test
    fun empty() = snap("empty", FitnessUiState(isLoading = false))

    /** MVP-024: the backfill is still running; the PMC so far plus a note. */
    @Test
    fun importingHistory() = snap(
        "importing_history",
        demoState(FitnessRange.THREE_MONTHS).copy(hasActivities = true, importingHistory = true)
    )

    /** MVP-024: runs are stored but their fitness has not been computed yet. */
    @Test
    fun calculating() = snap("calculating", FitnessUiState(isLoading = false, hasActivities = true, importingHistory = true))

    /** AUD-032: the insights could not be computed. */
    @Test
    fun error() = snap("error", FitnessUiState(isLoading = false, loadFailed = true))

    /** AUD-035: large text and right-to-left. */
    @Test
    fun demoFont150() = snap("demo", demoState(FitnessRange.THREE_MONTHS), ScreenshotVariant.FONT_150)

    @Test
    fun demoRtl() = snap("demo", demoState(FitnessRange.THREE_MONTHS), ScreenshotVariant.RTL)
}
