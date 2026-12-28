package org.stride.feature.fitness

import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Duration
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.core.data.insights.DEFAULT_METRIC_RANGE
import org.stride.core.data.insights.FitnessInsights
import org.stride.core.data.insights.ProgressOverview
import org.stride.core.data.insights.RunningLoadInsights
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.plan.RunDistance
import org.stride.core.science.plan.WeeksOnPlan
import org.stride.core.science.plan.longestRunCheck
import org.stride.core.science.plan.recentRunSpike
import org.stride.core.science.run.DurabilityReason
import org.stride.core.science.run.DurabilityRun
import org.stride.core.science.run.DurabilityTrend
import org.stride.core.science.run.RunDurability
import org.stride.core.science.run.durabilityTrend
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.metrics.MetricRange
import org.stride.core.shared.review.ReviewPlanChange
import org.stride.core.shared.review.WeekReviewModel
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

    private class Demo(
        val overview: ProgressOverview,
        val fitness: FitnessInsights,
        val durability: DurabilityTrend,
        val load: RunningLoadInsights,
        val week: WeekReviewModel
    ) {
        val metrics get() = overview.metrics
    }

    /**
     * The demo pipeline's data; [withPlan] saves a race plan two weeks earlier and matches the demo's runs to it, and
     * [checkIn] is answered today.
     */
    private fun demo(
        demo: Boolean = true,
        elevatedRestingHr: Boolean = false,
        withPlan: Boolean = false,
        checkIn: CheckInSymptom? = null
    ): Demo {
        lateinit var out: Demo
        runTest {
            val fx = DemoDataFixture(this, tmp.root)
            if (demo) fx.loadDemo()
            if (elevatedRestingHr) fx.elevateRestingHr()
            if (withPlan) {
                val now = fx.clock.instant
                fx.clock.instant = now.minus(Duration.ofDays(PLAN_AGE_DAYS))
                fx.plans.create(PlanRequest(RaceDistance.HALF, LocalDate.parse("2027-01-17"), goalTimeSec = 6000.0))
                fx.clock.instant = now
                fx.planProgress.refresh()
            }
            checkIn?.let { fx.adaptation.checkIn(it) }
            out = Demo(
                fx.progress.observeOverview().first(),
                fx.insights.observeFitness().first(),
                fx.progress.observeDurability().first(),
                fx.progress.observeRunningLoad(flowOf(DEFAULT_METRIC_RANGE)).first(),
                fx.runReviews.observeWeekReview(mondayOf(fx.clock.today())).first()
            )
        }
        return out
    }

    private fun hubState(d: Demo) = hubState(d.overview).copy(durability = d.durability, week = d.week)

    private fun detailState(d: Demo, id: MetricId, range: MetricRange = DEFAULT_METRIC_RANGE) = metricPageState(
        detail = d.metrics.detail(id, range),
        metrics = d.metrics,
        sparks = d.overview.sparks,
        fitness = d.fitness.takeIf { usesFitnessCards(id) }
    )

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
        snap(name, variant) { ProgressHubScreen(state = state, onOpenPage = {}) }

    private fun detail(
        name: String,
        state: MetricDetailUiState,
        variant: ScreenshotVariant = ScreenshotVariant.DEFAULT,
        initialPick: Int? = null
    ) = snap("metric_$name", variant) {
        MetricDetailScreen(
            state = state,
            onBack = {},
            onSelectRange = {},
            onOpenMetric = {},
            onOpenMethods = {},
            onAskCoach = {},
            initialPick = initialPick
        )
    }

    private fun week(name: String, state: WeekReviewUiState, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT) = snap(name, variant) {
        WeekReviewScreen(
            state = state,
            onBack = {},
            onPrevious = {},
            onNext = {},
            onShare = {},
            onOpenRun = {},
            onOpenSession = {}
        )
    }

    private fun weekState(review: WeekReviewModel) = WeekReviewUiState(
        isLoading = false,
        monday = LocalDate.parse(review.weekStart),
        thisMonday = LocalDate.parse(review.weekStart),
        review = review,
        hasPrevious = true
    )

    private fun durability(name: String, trend: DurabilityTrend) = snap(name) {
        DurabilityScreen(state = DurabilityUiState(isLoading = false, trend = trend), onBack = {}, onOpenRun = {}, onAskCoach = {})
    }

    private fun runningLoad(name: String, state: RunningLoadUiState, initialPick: Int? = null) = snap(name) {
        RunningLoadScreen(
            state = state,
            onBack = {},
            onSelectRange = {},
            onOpenMethods = {},
            onAskCoach = {},
            initialPick = initialPick
        )
    }

    /** Every group and tile, full height. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h2200dp-xxhdpi")
    fun hubDemo() = hub("hub_demo", hubState(demo()).copy(weeksOnPlan = ON_PLAN))

    /** Tablet (Medium, 3 columns). */
    @Test
    @Config(qualifiers = "en-rGB-w700dp-h1700dp-xhdpi")
    fun hubDemoMedium() = hub("hub_demo_medium", hubState(demo()))

    /** Tablet (Expanded, 4 columns: one row per group). */
    @Test
    @Config(qualifiers = ScreenshotDefaults.EXPANDED)
    fun hubDemoExpanded() = hub("hub_demo_expanded", hubState(demo()))

    /** #1227: a heart symptom stops training. The tiles of the paces and the race estimate say so, the others stay. */
    private fun stopped() = demo(withPlan = true, checkIn = CheckInSymptom.CARDIAC)

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h2200dp-xxhdpi")
    fun hubStopped() = hub("hub_stopped", hubState(stopped()))

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h4400dp-hdpi")
    fun hubStoppedFont200() = hub("hub_stopped", hubState(stopped()), ScreenshotVariant.FONT_200)

    @Test
    fun metricPacesStopped() = detail("paces_stopped", detailState(stopped(), MetricId.TRAINING_PACES))

    @Test
    fun metricRaceStopped() = detail("race_stopped", detailState(stopped(), MetricId.RACE_PREDICTION))

    /** The steps and what set them stay; the predicted time, the goal and its times do not. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1500dp-xxhdpi")
    fun metricVdotStopped() = detail("vdot_stopped", detailState(stopped(), MetricId.VDOT))

    /** No data: every tile with the engine's empty reason, never a blank chart or a zero. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1800dp-xxhdpi")
    fun hubEmpty() = hub("hub_empty", hubState(demo(demo = false)))

    /** RACE-024: resting HR elevated above the baseline (a warn tone). */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1400dp-xxhdpi")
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

    @Test
    fun hubLoading() = hub("hub_loading", ProgressHubUiState())

    /** AUD-035: large text (one column) and right-to-left. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h4200dp-xhdpi")
    fun hubFont200() = hub("hub_demo", hubState(demo()).copy(weeksOnPlan = ON_PLAN), ScreenshotVariant.FONT_200)

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h2200dp-xxhdpi")
    fun hubRtl() = hub("hub_demo", hubState(demo()).copy(weeksOnPlan = ON_PLAN), ScreenshotVariant.RTL)

    /** The hero while a day is picked on its chart: the numbers are that day's. */
    @Test
    fun heroPicked() {
        val state = hubState(demo())
        snap("hero_picked") { FitnessHero(state.tiles, state.season, state.units, onOpen = {}, initialPick = 40) }
    }

    /** Far more fatigue than fitness: the caution hero says so in words. */
    @Test
    fun heroOverreaching() {
        val state = hubState(demo())
        val tired = state.tiles + (MetricId.FORM to state.tiles.getValue(MetricId.FORM).copy(statusKey = "overreaching"))
        snap("hero_overreaching") { FitnessHero(tired, state.season, state.units, onOpen = {}) }
    }

    /** #1114: the weeks on plan have their own page, without a chart, a target or a coach button. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1600dp-xxhdpi")
    fun metricStreak() = detail("streak", weeksState(ON_PLAN))

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h2800dp-xhdpi")
    fun metricStreakFont200() = detail("streak", weeksState(ON_PLAN), ScreenshotVariant.FONT_200)

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1600dp-xxhdpi")
    fun metricStreakRtl() = detail("streak", weeksState(ON_PLAN), ScreenshotVariant.RTL)

    /** The 26-week calendar at 200% in both directions: a month's name that would touch the one before it is left out. */
    @Test
    fun calendarFont200() = largeCalendar(LayoutDirection.Ltr, "font200")

    @Test
    fun calendarFont200Rtl() = largeCalendar(LayoutDirection.Rtl, "font200_rtl")

    private fun largeCalendar(direction: LayoutDirection, name: String) {
        val heatmap = checkNotNull(demo().fitness.calendar)
        snap("calendar_$name", ScreenshotVariant.DEFAULT) {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalLayoutDirection provides direction, LocalDensity provides Density(density.density, 2f)) {
                CalendarCard(heatmap, ON_PLAN)
            }
        }
    }

    /** Without a plan the page counts the weeks with a run, and asks for nothing. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1800dp-xxhdpi")
    fun metricStreakNoPlan() = detail("streak_no_plan", weeksState(null))

    /** The first week, or the one after a week that did not count: under way, never a zero. */
    @Test
    fun weeksOnPlanFirstWeek() = tile("weeks_first", ON_PLAN.copy(current = 0))

    @Test
    fun weeksOnPlanFirstWeekFont200() = tile("weeks_first", ON_PLAN.copy(current = 0), ScreenshotVariant.FONT_200)

    @Test
    fun weeksOnPlanWaiting() = tile("weeks_waiting", ON_PLAN.copy(waiting = true))

    @Test
    fun weeksOnPlanWithoutAPlan() = tile("weeks_no_plan", null)

    private fun weeksState(weeks: WeeksOnPlan?) = detailState(demo(), MetricId.STREAK).copy(weeksOnPlan = weeks)

    private fun tile(name: String, weeks: WeeksOnPlan?, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT) {
        val heatmap = checkNotNull(demo().overview.calendar)
        snap(name, variant) { CalendarTile(heatmap.lastWeeks(16), weeks, onOpenPage = {}) }
    }

    /** Form: headline, range switch, one chart with form's zones, explanation, related tiles, coach. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1600dp-xxhdpi")
    fun metricForm() = detail("form", detailState(demo(), MetricId.FORM))

    @Test
    fun metricFormPicked() = detail("form_picked", detailState(demo(), MetricId.FORM), initialPick = 40)

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h2800dp-xhdpi")
    fun metricFormFont200() = detail("form", detailState(demo(), MetricId.FORM), ScreenshotVariant.FONT_200)

    @Test
    fun metricFormRtl() = detail("form", detailState(demo(), MetricId.FORM), ScreenshotVariant.RTL)

    @Test
    fun metricFitnessYear() = detail("fitness_year", detailState(demo(), MetricId.FITNESS, MetricRange.ONE_YEAR))

    @Test
    fun metricRestingHr() = detail("resting_hr", detailState(demo(elevatedRestingHr = true), MetricId.RESTING_HR))

    @Test
    fun metricSleep() = detail("sleep", detailState(demo(), MetricId.SLEEP))

    /** Weekly distance as bars, with the training calendar. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h2000dp-xxhdpi")
    fun metricWeeklyVolume() = detail("weekly_volume", detailState(demo(), MetricId.WEEKLY_VOLUME))

    /** The easy, moderate and hard split under the easy share. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h2200dp-xxhdpi")
    fun metricIntensity() = detail("intensity", detailState(demo(), MetricId.INTENSITY))

    @Test
    fun metricLoading() = detail("loading", MetricDetailUiState(metric = MetricId.FORM))

    @Test
    fun metricError() = detail("error", MetricDetailUiState(isLoading = false, loadFailed = true, metric = MetricId.FORM))

    /** Running load beside total load, over the demo's weeks. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1600dp-xxhdpi")
    fun runningLoadPage() = runningLoad("running_load", RunningLoadUiState(isLoading = false, load = demo().load))

    /** A week with a run much longer than usual, and an older week picked on the chart. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1600dp-xxhdpi")
    fun runningLoadSpike() {
        val load = demo().load
        val history = listOf("2026-10-06", "2026-10-13", "2026-10-20").map { RunDistance(it, 12_000.0) }
        val spike = recentRunSpike(history + RunDistance("2026-10-31", 18_000.0), "2026-11-01")
        runningLoad("running_load_spike", RunningLoadUiState(isLoading = false, load = load.copy(spike = spike)), initialPick = 5)
    }

    /** Two runs in the 30 days before a long one: too early to say, and never "No big jump". */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1600dp-xxhdpi")
    fun runningLoadNothingToCompare() {
        val few = listOf(RunDistance("2026-10-10", 5_000.0), RunDistance("2026-10-20", 5_000.0), RunDistance("2026-10-31", 18_000.0))
        val check = assertNotNull(longestRunCheck(few, "2026-11-01"))
        assertEquals("Not enough data yet", check.word)
        runningLoad("running_load_nothing_to_compare", RunningLoadUiState(isLoading = false, load = demo().load.copy(spike = check)))
    }

    @Test
    fun runningLoadEmpty() =
        runningLoad("running_load_empty", RunningLoadUiState(isLoading = false, load = RunningLoadInsights(null, emptyList(), null)))

    /** The demo's own long runs. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1800dp-xxhdpi")
    fun durabilityDemo() = durability("durability_demo", demo().durability)

    /** Enough comparable long runs for a trend. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1800dp-xxhdpi")
    fun durabilityImproving() = durability("durability_improving", trendOf(9.4, 11.2, 7.9, 8.3, 6.1, 5.2, -1.3))

    /** Two comparable runs: shown as they are, and no trend is claimed. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1600dp-xxhdpi")
    fun durabilityNotEnough() = durability("durability_not_enough", trendOf(6.8, 5.1))

    /** #1096: the tile with a few runs says how many more a trend needs, at the largest text. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h2400dp-xxhdpi")
    fun hubFewLongRuns() {
        val state = hubState(demo()).copy(durability = trendOf(6.8, 5.1))
        hub("hub_few_long_runs", state)
    }

    @Test
    fun durabilityEmpty() = durability("durability_empty", durabilityTrend(emptyList(), "2026-07-13", "2026-11-01"))

    private fun trendOf(vararg losses: Double): DurabilityTrend {
        val first = LocalDate.parse("2026-08-02")
        val runs = losses.mapIndexed { i, loss ->
            DurabilityRun("${i + 1}", first.plusWeeks(i * 2L).toString(), RunDurability(comparable = true, efficiencyLossPct = loss))
        }
        val hot = DurabilityRun("99", "2026-08-09", RunDurability(comparable = false, reason = DurabilityReason.HOT))
        return durabilityTrend(runs + hot, "2026-07-13", "2026-11-01")
    }

    /** A week without a plan: what was run, and how the body did. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1400dp-xxhdpi")
    fun weekWithoutPlan() = week("week_no_plan", weekState(demo().week))

    /** A plan's week: what was planned against what was done, key sessions and what matters next. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h2200dp-xxhdpi")
    fun weekWithPlan() = week("week_plan", weekState(demo(withPlan = true).week))

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h3600dp-xhdpi")
    fun weekFont200() = week("week_plan", weekState(demo(withPlan = true).week), ScreenshotVariant.FONT_200)

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h2200dp-xxhdpi")
    fun weekRtl() = week("week_plan", weekState(demo(withPlan = true).week), ScreenshotVariant.RTL)

    /** #1226: a check-in that rests and eases days of next week, as the Plan tab shows them. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h2200dp-xxhdpi")
    fun weekHeld() = week("week_held", weekState(demo(withPlan = true, checkIn = CheckInSymptom.SYSTEMIC).week))

    /** Training is stopped: nothing to come, in one neutral line. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h2200dp-xxhdpi")
    fun weekPaused() = week("week_paused", weekState(demo(withPlan = true, checkIn = CheckInSymptom.CARDIAC).week))

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h3600dp-xhdpi")
    fun weekPausedFont200() =
        week("week_paused", weekState(demo(withPlan = true, checkIn = CheckInSymptom.CARDIAC).week), ScreenshotVariant.FONT_200)

    /** Nothing run and nothing planned: a week off is not a failure. */
    @Test
    fun weekEmpty() = week("week_empty", weekState(demo(demo = false).week))

    /** A week whose plan paces went up, as the engine words them. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h2400dp-xxhdpi")
    fun weekRecord() = week("week_record", weekState(recordWeek()))

    /** The preview is the picture that is shared. */
    @Test
    fun weekShare() {
        val review = recordWeek()
        snap("week_share") { Surface { WeekShareContent(review, sending = false, onSend = {}) } }
    }

    private fun recordWeek(): WeekReviewModel = demo(withPlan = true).week.copy(
        planChanges = listOf(
            ReviewPlanChange("2026-10-28", "Your race was faster than your plan's fitness level, so your paces went up a little.")
        )
    )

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

    /** RACE-020: the training calendar card alone (26-week heatmap), with the weeks on plan as the weekly distance page shows it. */
    @Test
    fun calendar() {
        val fitness = demo().fitness
        val heatmap = checkNotNull(fitness.calendar)
        for (dark in listOf(false, true)) {
            val theme = if (dark) "dark" else "light"
            captureScreenshot("src/test/screenshots/fitness_calendar_$theme.png", accessibilityChecks = !dark) {
                StrideTheme(darkTheme = dark) { CalendarCard(heatmap, ON_PLAN, initialDay = "2026-10-20") }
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

    private companion object {
        val ON_PLAN = WeeksOnPlan("2026-11-01", current = 3, total = 7, inProgress = true, waiting = false, weeks = emptyList())

        /** From the Monday two weeks before the demo's Sunday. */
        const val PLAN_AGE_DAYS = 13L
    }
}
