package org.stride.feature.fitness

import androidx.compose.runtime.Composable
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.core.data.insights.DEFAULT_METRIC_RANGE
import org.stride.core.data.insights.FitnessInsights
import org.stride.core.data.insights.ProgressMetrics
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.model.RaceDistance
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.metrics.MetricRange
import org.stride.core.shared.metrics.metricExplanation
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.testing.ScreenshotVariant
import org.stride.core.testing.captureScreenshot
import org.stride.core.testing.variantPath

/**
 * The Fitness tab as the Progress hub and its metric pages (NAV-020), built from the real demo pipeline, light and
 * dark, phone and tablet; plus the VDOT and calendar cards the metric pages reuse.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class FitnessScreenshotTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private class Demo(val metrics: ProgressMetrics, val fitness: FitnessInsights)

    private fun demo(demo: Boolean = true, elevatedRestingHr: Boolean = false): Demo {
        lateinit var out: Demo
        runTest {
            val fx = DemoDataFixture(this, tmp.root)
            if (demo) fx.loadDemo()
            if (elevatedRestingHr) fx.elevateRestingHr()
            out = Demo(fx.insights.metrics(), fx.insights.fitness())
        }
        return out
    }

    private fun hubState(d: Demo) = ProgressHubUiState(
        isLoading = false,
        groups = groupTiles(d.metrics.tiles.tiles),
        predictionDistanceM = d.metrics.predictionDistanceM
    )

    private fun detailState(d: Demo, id: MetricId, range: MetricRange = DEFAULT_METRIC_RANGE): MetricDetailUiState {
        val detail = d.metrics.detail(id, range)
        return MetricDetailUiState(
            isLoading = false,
            metric = id,
            range = range,
            detail = detail,
            explanation = metricExplanation(detail),
            related = detail.related.map(d.metrics::tile),
            predictionDistanceM = d.metrics.predictionDistanceM,
            fitness = d.fitness.takeIf { usesFitnessCards(id) }
        )
    }

    private fun snap(name: String, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT, content: @Composable () -> Unit) {
        for (dark in listOf(false, true)) {
            val theme = if (dark) "dark" else "light"
            captureScreenshot(
                variantPath("src/test/screenshots/progress_$name", variant, theme),
                variant = variant,
                accessibilityChecks = !dark
            ) {
                StrideTheme(darkTheme = dark) { content() }
            }
        }
    }

    private fun hub(name: String, state: ProgressHubUiState, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT) =
        snap(name, variant) { ProgressHubScreen(state = state, onOpenMetric = {}) }

    private fun detail(name: String, state: MetricDetailUiState) = snap("metric_$name") {
        MetricDetailScreen(state = state, onBack = {}, onSelectRange = {}, onOpenMetric = {}, onOpenMethods = {}, onAskCoach = {})
    }

    /** Every group and tile, full height. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1800dp-xxhdpi")
    fun hubDemo() = hub("hub_demo", hubState(demo()))

    /** Tablet (Medium, 3 columns). */
    @Test
    @Config(qualifiers = "en-rGB-w700dp-h1400dp-xhdpi")
    fun hubDemoMedium() = hub("hub_demo_medium", hubState(demo()))

    /** Tablet (Expanded, 4 columns: one row per group). */
    @Test
    @Config(qualifiers = ScreenshotDefaults.EXPANDED)
    fun hubDemoExpanded() = hub("hub_demo_expanded", hubState(demo()))

    /** No data: every tile with the engine's empty reason, never a blank chart or a zero. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1600dp-xxhdpi")
    fun hubEmpty() = hub("hub_empty", hubState(demo(demo = false)))

    /** RACE-024: resting HR elevated above the baseline (a warn tone). */
    @Test
    fun hubRestingHrElevated() = hub("hub_rhr_elevated", hubState(demo(elevatedRestingHr = true)))

    /** MVP-024: the backfill is still running; the tiles so far plus a note. */
    @Test
    fun hubImportingHistory() = hub("hub_importing_history", hubState(demo()).copy(importingHistory = true))

    /** MVP-024: runs are stored but their daily loads have not been computed yet. */
    @Test
    fun hubCalculating() = hub("hub_calculating", ProgressHubUiState(isLoading = false, isCalculating = true))

    /** AUD-032: the tiles could not be computed. */
    @Test
    fun hubError() = hub("hub_error", ProgressHubUiState(isLoading = false, loadFailed = true))

    /** AUD-035: large text (one column) and right-to-left. */
    @Test
    fun hubFont150() = hub("hub_demo", hubState(demo()), ScreenshotVariant.FONT_150)

    @Test
    fun hubRtl() = hub("hub_demo", hubState(demo()), ScreenshotVariant.RTL)

    /** Form: headline, range switch, the engine's series, the PMC card, explanation, related tiles, coach. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h2400dp-xxhdpi")
    fun metricForm() = detail("form", detailState(demo(), MetricId.FORM))

    /** The load ratio: sweet-spot band and spike line, a Methods link. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1800dp-xxhdpi")
    fun metricLoadRatio() = detail("load_ratio", detailState(demo(), MetricId.LOAD_RATIO, MetricRange.FOUR_WEEKS))

    /** HRV: the wellness rows Android already stores, with the engine's normal range. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1800dp-xxhdpi")
    fun metricHrv() = detail("hrv", detailState(demo(), MetricId.HRV))

    /** HRV without readings: the engine's empty reason in place of the headline and the chart. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1600dp-xxhdpi")
    fun metricHrvEmpty() = detail("hrv_empty", detailState(demo(demo = false), MetricId.HRV))

    /** The VDOT page on a tablet: the step chart and race estimates under the series. */
    @Test
    @Config(qualifiers = "en-rGB-w700dp-h2600dp-xhdpi")
    fun metricVdotMedium() = detail("vdot_medium", detailState(demo(), MetricId.VDOT, MetricRange.ALL))

    /** RACE-020: the training calendar card alone (26-week heatmap and streak tiles), as the streak page shows it. */
    @Test
    fun calendar() {
        val fitness = demo().fitness
        val heatmap = checkNotNull(fitness.calendar)
        val streaks = checkNotNull(fitness.streaks)
        for (dark in listOf(false, true)) {
            val theme = if (dark) "dark" else "light"
            captureScreenshot("src/test/screenshots/fitness_calendar_$theme.png", accessibilityChecks = !dark) {
                StrideTheme(darkTheme = dark) { CalendarCard(heatmap, streaks) }
            }
        }
    }

    /**
     * PLAN-065: the VDOT card with a half-marathon race plan, as the VDOT page shows it: the predicted time as the hero
     * numeral, the step chart with its evidence marks, the estimate band to race day and the goal line, the fused
     * predictions and the open table.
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
}
