package org.stride.feature.fitness

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.core.data.insights.ProgressMetrics
import org.stride.core.data.insights.ProgressOverview
import org.stride.core.data.insights.RunningLoadInsights
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.UnitSystem
import org.stride.core.science.plan.WeeksOnPlan
import org.stride.core.science.run.DurabilityRun
import org.stride.core.science.run.DurabilityTrend
import org.stride.core.science.run.RunDurability
import org.stride.core.science.run.durabilityTrend
import org.stride.core.shared.metrics.METRIC_CATALOGUE
import org.stride.core.shared.metrics.METRIC_EMPTY_TEXT
import org.stride.core.shared.metrics.MetricChange
import org.stride.core.shared.metrics.MetricDirection
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.metrics.MetricRange
import org.stride.core.shared.metrics.MetricSeriesPoint
import org.stride.core.shared.metrics.SeasonPoint
import org.stride.core.shared.metrics.metricMethod
import org.stride.core.shared.metrics.metricStatusWord
import org.stride.core.testing.ScreenshotDefaults

/** NAV-020: the hub's groups, tiles and spoken labels, and a metric page's range switch and related tiles. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = "en-rGB-w411dp-h3000dp-xxhdpi")
class ProgressScreensTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private fun metrics(demo: Boolean = true, checkIn: CheckInSymptom? = null): ProgressMetrics {
        lateinit var metrics: ProgressMetrics
        runTest {
            val fx = DemoDataFixture(this, tmp.root)
            if (demo) fx.loadDemo()
            checkIn?.let { fx.adaptation.checkIn(it) }
            metrics = fx.insights.observeMetrics().first()
        }
        return metrics
    }

    private fun hubState(metrics: ProgressMetrics) = ProgressHubUiState(
        isLoading = false,
        groups = groupTiles(metrics.tiles.tiles),
        predictionDistanceM = metrics.predictionDistanceM
    )

    private fun detailState(metrics: ProgressMetrics, id: MetricId, range: MetricRange): MetricDetailUiState =
        metricPageState(metrics.detail(id, range), metrics)

    private fun hasContentDescriptionContaining(text: String) = hasContentDescription(text, substring = true)

    @Test
    fun theHubShowsEveryGroupAndTileAsOneLabelledControl() {
        val metrics = metrics()
        val opened = mutableListOf<String>()
        compose.setContent { StrideTheme { ProgressHubScreen(state = hubState(metrics), onOpenPage = { opened += it }) } }

        for (heading in listOf("Load", "Body", "Race fitness", "Consistency")) {
            compose.onNode(isHeading() and hasText(heading)).assertExists()
        }
        for (def in METRIC_CATALOGUE) compose.onNodeWithTag("progress.tile.${def.id.wire}").assertExists().assertHasClickAction()

        // One spoken label: name, value, status, change, in that order.
        val form = metrics.tile(MetricId.FORM)
        val label = compose.onNodeWithTag("progress.tile.form").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
        val status = metricStatusWord(MetricId.FORM, form.statusKey)!!
        assertTrue(label.startsWith("Form, "), label)
        assertTrue(label.indexOf(status) > "Form, ".length, label)
        assertTrue(label.endsWith("since last week"), label)
        assertTrue("↑" !in label && "↓" !in label, "the arrow is not spoken: $label")

        compose.onNodeWithTag("progress.tile.hrv").performScrollTo().performClick()
        compose.onNodeWithTag("progress.tile.form").performScrollTo().performClick()
        // The two pages that are not metrics of the catalogue have a tile too.
        for (page in listOf("runningLoad", "durability")) compose.onNodeWithTag("progress.tile.$page").performScrollTo().performClick()
        assertEquals(listOf("hrv", "form", "runningLoad", "durability"), opened)
    }

    @Test
    fun theRaceEstimateNamesACustomRaceInTheRunnersUnits() {
        val names = mutableListOf<String>()
        compose.setContent {
            for (units in listOf(UnitSystem.METRIC, UnitSystem.IMPERIAL)) {
                for (metres in listOf(21_097.5, 12_000.0)) names += metricName(MetricId.RACE_PREDICTION, metres, units)
            }
        }
        compose.waitForIdle()
        assertEquals(
            listOf("Half marathon estimate", "12.0 km estimate", "Half marathon estimate", "7.5 mi estimate"),
            names.take(4)
        )
    }

    @Test
    fun aChangeHasItsDirectionAndNoSign() {
        val texts = mutableMapOf<Pair<MetricId, MetricDirection>, Pair<String, String>>()
        compose.setContent {
            for (def in METRIC_CATALOGUE) {
                for ((direction, delta) in listOf(MetricDirection.UP to 1.9, MetricDirection.DOWN to -1.9)) {
                    val change = MetricChange(days = 7, from = 0.0, to = delta, delta = delta, direction = direction)
                    texts[def.id to direction] = metricChangeText(def.id, change, UnitSystem.METRIC)!!
                }
            }
        }
        compose.waitForIdle()
        assertEquals("↓ 1.9 since last week" to "down 1.9 since last week", texts[MetricId.FORM to MetricDirection.DOWN])
        assertEquals("↑ 1.9 since last week" to "up 1.9 since last week", texts[MetricId.FORM to MetricDirection.UP])
        assertEquals(2 * METRIC_CATALOGUE.size, texts.size)
        for ((key, text) in texts) {
            assertTrue("$text".none { it in "+−-" }, "$key: $text")
        }
    }

    /** 4:52 to 4:50 per km is 7:49 to 7:46 per mile. */
    @Test
    fun aPacesChangeIsBetweenThePacesShown() {
        val texts = mutableListOf<String>()
        compose.setContent {
            val change = MetricChange(days = 28, from = 291.6, to = 289.5, delta = -3.0, direction = MetricDirection.DOWN)
            for (units in listOf(UnitSystem.METRIC, UnitSystem.IMPERIAL)) {
                texts += metricChangeText(MetricId.TRAINING_PACES, change, units)!!.first
            }
            val same = change.copy(from = 290.4, to = 289.6)
            texts += metricChangeText(MetricId.TRAINING_PACES, same, UnitSystem.METRIC)!!.first
        }
        compose.waitForIdle()
        assertEquals(listOf("↓ 0:02 since last month", "↓ 0:03 since last month", "No change since last month"), texts.take(3))
    }

    @Test
    fun aMetricWithoutDataShowsTheEngineEmptyReason() {
        val metrics = metrics(demo = false)
        compose.setContent { StrideTheme { ProgressHubScreen(state = hubState(metrics), onOpenPage = {}) } }
        val hrv = metrics.tile(MetricId.HRV)
        val reason = METRIC_EMPTY_TEXT.getValue(hrv.emptyReason!!)
        compose.onNodeWithTag("progress.tile.hrv").assert(hasContentDescription("HRV, no data yet, $reason"))
        compose.onNodeWithTag("progress.tile.form")
            .assert(hasContentDescriptionContaining(METRIC_EMPTY_TEXT.getValue(metrics.tile(MetricId.FORM).emptyReason!!)))
    }

    /** #1227: a stop is said in place of the pace and the race time; it is not "no data", and nothing says to test. */
    @Test
    fun aStopIsSaidInPlaceOfAPaceAndARaceTime() {
        val metrics = metrics(checkIn = CheckInSymptom.CARDIAC)
        var page by mutableStateOf<MetricId?>(null)
        compose.setContent {
            StrideTheme {
                page?.let {
                    MetricDetailScreen(detailState(metrics, it, MetricRange.THREE_MONTHS), {}, {}, {}, {}, {})
                } ?: ProgressHubScreen(state = hubState(metrics), onOpenPage = {})
            }
        }
        for (id in listOf(MetricId.TRAINING_PACES, MetricId.RACE_PREDICTION)) {
            compose.onNodeWithTag("progress.tile.${id.wire}").assert(hasContentDescriptionContaining(", Training is paused."))
                .assert(hasContentDescriptionContaining("no data yet").not())
        }
        for (id in listOf(MetricId.TRAINING_PACES, MetricId.RACE_PREDICTION)) {
            page = id
            compose.onNodeWithText("Training is paused.").assertExists()
            compose.onNodeWithTag("metric.${id.wire}.range.3m").assertDoesNotExist()
        }
        page = MetricId.FORM
        compose.onNodeWithTag("metric.form.range.3m").assertIsSelected()
        compose.onNodeWithText("What it means").assertDoesNotExist()
    }

    /** #1227: while a check-in rests today the hero says what the numbers are, not what to do with them. */
    @Test
    fun theHeroGivesNoAdviceWhileACheckInRestsToday() {
        val tiles = metrics().tiles.tiles.associateBy { it.id }
        val form = tiles.getValue(MetricId.FORM)
        var status by mutableStateOf("fresh")
        compose.setContent {
            StrideTheme {
                val shown = tiles + (MetricId.FORM to form.copy(statusKey = status))
                FitnessHero(shown, emptyList(), UnitSystem.METRIC, {}, resting = true)
            }
        }
        for ((key, sentence) in listOf(
            "fresh" to "Your fitness is above your fatigue.",
            "neutral" to "You started today neither rested nor worn down.",
            "optimal" to "Fatigue is above your fitness.",
            "overreaching" to "Fatigue is far above your fitness."
        )) {
            status = key
            compose.onNodeWithText(sentence).assertExists()
        }
    }

    private fun comparable(runs: Int): DurabilityTrend = durabilityTrend(
        (1..runs).map { DurabilityRun("$it", "2026-10-0$it", RunDurability(comparable = true, efficiencyLossPct = 4.0)) },
        "2026-07-13",
        "2026-11-01"
    )

    /** #1096: with a few comparable runs the tile says how many more a trend needs. */
    @Test
    fun theDurabilityTileSaysWhatIsMissing() {
        var trend by mutableStateOf(comparable(0))
        val metrics = metrics(demo = false)
        compose.setContent { StrideTheme { ProgressHubScreen(state = hubState(metrics).copy(durability = trend), onOpenPage = {}) } }
        val tile = compose.onNodeWithTag("progress.tile.durability")
        tile.assert(hasContentDescriptionContaining("needs 4 steady long runs"))
        for ((runs, missing) in listOf(1 to "3 more steady long runs", 2 to "2 more steady long runs", 3 to "1 more steady long run for")) {
            trend = comparable(runs)
            tile.assert(hasContentDescriptionContaining(missing)).assert(hasContentDescriptionContaining("No trend yet"))
        }
        trend = comparable(4)
        tile.assert(hasContentDescriptionContaining("more steady").not())
    }

    @Test
    fun theDurabilityPageSaysHillsAndHeatMatterAndThePlanDoesNotChange() {
        compose.setContent {
            StrideTheme {
                DurabilityScreen(DurabilityUiState(isLoading = false, trend = comparable(2)), onBack = {}, onOpenRun = {}, onAskCoach = {})
            }
        }
        compose.onNodeWithText("Hills and heat still change this number", substring = true).assertExists()
        compose.onNodeWithText("It does not change your plan.", substring = true).assertExists()
    }

    @Test
    fun theRunningLoadPageSaysSportsAreNotConverted() {
        lateinit var load: RunningLoadInsights
        runTest {
            val fx = DemoDataFixture(this, tmp.root)
            fx.loadDemo()
            load = fx.progress.observeRunningLoad(flowOf(MetricRange.THREE_MONTHS)).first()
        }
        compose.setContent {
            StrideTheme {
                RunningLoadScreen(RunningLoadUiState(isLoading = false, load = load), {}, {}, {}, {})
            }
        }
        compose.onNodeWithText("Sports are never converted into each other", substring = true).assertExists()
    }

    @Test
    fun theRangeSwitchChangesTheSeriesAndRelatedTilesOpenTheirPage() {
        val metrics = metrics()
        val opened = mutableListOf<MetricId>()
        val methods = mutableListOf<String>()
        var range by mutableStateOf(MetricRange.THREE_MONTHS)
        compose.setContent {
            StrideTheme {
                MetricDetailScreen(
                    state = detailState(metrics, MetricId.FORM, range),
                    onBack = {},
                    onSelectRange = { range = it },
                    onOpenMetric = { opened += it.id },
                    onOpenMethods = { methods += it },
                    onAskCoach = {}
                )
            }
        }
        compose.onNodeWithTag("metric.form.range.3m").assertIsSelected()
        compose.onNode(hasContentDescriptionContaining("Form over 3 months: 91 points.")).assertExists()
        for (section in listOf("What it means", "How Stride works it out", "Related")) {
            compose.onNodeWithText(section).performScrollTo().assert(isHeading())
        }

        compose.onNodeWithTag("metric.form.range.4w").performClick()
        assertEquals(MetricRange.FOUR_WEEKS, range)
        compose.onNodeWithTag("metric.form.range.4w").assertIsSelected()
        compose.onNode(hasContentDescriptionContaining("Form over 4 weeks: 28 points.")).assertExists()

        compose.onNodeWithTag("progress.tile.fitness").performScrollTo().performClick()
        assertEquals(listOf(MetricId.FITNESS), opened)
        compose.onNodeWithText("Ask the coach about this").assertExists()

        // NAV-004: the engine's method text, and a link to the load section of the Methods page.
        compose.onNodeWithText(metricMethod(metrics.detail(MetricId.FORM, MetricRange.FOUR_WEEKS))).assertExists()
        compose.onNodeWithText("Read the method").performScrollTo().performClick()
        assertEquals(listOf("load"), methods)
    }

    @Test
    fun theMethodsLinkOpensTheAnchor() {
        val metrics = metrics()
        val anchors = mutableListOf<String>()
        compose.setContent {
            StrideTheme {
                MetricDetailScreen(
                    state = detailState(metrics, MetricId.LOAD_RATIO, MetricRange.THREE_MONTHS),
                    onBack = {},
                    onSelectRange = {},
                    onOpenMetric = {},
                    onOpenMethods = { anchors += it },
                    onAskCoach = {}
                )
            }
        }
        compose.onNodeWithText("Read the method").performScrollTo().performClick()
        assertEquals(listOf("caps"), anchors)
    }

    /** The calendar stands in for the streak tile: same tag, same page, and its words are spoken. */
    @Test
    fun theCalendarIsTheStreakTile() {
        lateinit var overview: ProgressOverview
        runTest {
            val fx = DemoDataFixture(this, tmp.root)
            fx.loadDemo()
            overview = fx.progress.observeOverview().first()
        }
        val opened = mutableListOf<String>()
        val weeks = WeeksOnPlan("2026-11-01", current = 3, total = 7, inProgress = true, waiting = false, weeks = emptyList())
        val state = hubState(overview).copy(weeksOnPlan = weeks)
        compose.setContent { StrideTheme { ProgressHubScreen(state = state, onOpenPage = { opened += it }) } }
        compose.onNodeWithTag("progress.tile.streak").performScrollTo()
            .assert(hasContentDescriptionContaining("Weeks on plan, 3 weeks, This week is in progress, 7 weeks on plan in all. "))
            .assert(hasContentDescriptionContaining("Training calendar"))
            .performClick()
        assertEquals(listOf("streak"), opened)
        for (def in METRIC_CATALOGUE) compose.onNodeWithTag("progress.tile.${def.id.wire}").assertExists().assertHasClickAction()
    }

    /** #1114: without a plan nothing is said about one, and no surface pushes for a run or counts days in a row. */
    @Test
    fun withoutAPlanTheCalendarHasNoStreak() {
        lateinit var overview: ProgressOverview
        runTest {
            val fx = DemoDataFixture(this, tmp.root)
            fx.loadDemo()
            overview = fx.progress.observeOverview().first()
        }
        compose.setContent { StrideTheme { ProgressHubScreen(state = hubState(overview), onOpenPage = {}) } }
        val label = compose.onNodeWithTag(
            "progress.tile.streak"
        ).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
        assertTrue(label.startsWith("Training calendar"), label)
        assertTrue(listOf("streak", "in a row", "Run this week", "on plan").none { it in label }, label)
    }

    /** #1114: a week that did not count is never told as a loss, and never as a zero. */
    @Test
    fun theWeeksOnPlanPageStaysCalm() {
        val metrics = metrics()
        val opened = mutableListOf<String>()
        val weeks = WeeksOnPlan("2026-11-01", current = 0, total = 7, inProgress = true, waiting = false, weeks = emptyList())
        compose.setContent {
            StrideTheme {
                MetricDetailScreen(
                    state = detailState(metrics, MetricId.STREAK, MetricRange.THREE_MONTHS).copy(weeksOnPlan = weeks),
                    onBack = {},
                    onSelectRange = {},
                    onOpenMetric = {},
                    onOpenMethods = { opened += it },
                    onAskCoach = {}
                )
            }
        }
        compose.onNode(hasContentDescription("Weeks on plan, This week, In progress, 7 weeks on plan in all")).assertExists()
        compose.onNodeWithTag("metric.coach").assertDoesNotExist()
        compose.onNode(hasText("Read the method")).performScrollTo().performClick()
        assertEquals(listOf("weeks-on-plan"), opened)
    }

    /** The streak's page is about the plan when there is one, so no tile named after the weeks with a run leads there. */
    @Test
    fun weeklyVolumeLinksToTheWeeksWithARunOnlyWithoutAPlan() {
        val metrics = metrics()
        val detail = metrics.detail(MetricId.WEEKLY_VOLUME, MetricRange.THREE_MONTHS)
        val weeks = WeeksOnPlan("2026-11-01", current = 3, total = 7, inProgress = true, waiting = false, weeks = emptyList())
        assertTrue(metricPageState(detail, metrics).related.any { it.id == MetricId.STREAK })
        assertTrue(metricPageState(detail, metrics, weeksOnPlan = weeks).related.none { it.id == MetricId.STREAK })
    }

    /** At large text a month's name makes way for the one before it, left to right and right to left. */
    @Test
    fun monthLabelsNeverTouch() {
        val labels = listOf(0f..30f, 32f..60f, 40f..70f, 74f..100f)
        assertEquals(listOf(0, 2, 3), labelsThatFit(labels, gap = 4f))
        val mirrored = labels.map { 100f - it.endInclusive..100f - it.start }
        assertEquals(listOf(0, 2, 3), labelsThatFit(mirrored, gap = 4f))
        assertEquals(emptyList(), labelsThatFit(emptyList(), gap = 4f))
    }

    /** Dragging over the chart moves the headline to that day; the range switch lets it go. */
    @Test
    fun scrubbingTheChartMovesTheHeadline() {
        val metrics = metrics()
        compose.setContent {
            StrideTheme {
                MetricDetailScreen(
                    state = detailState(metrics, MetricId.FORM, MetricRange.THREE_MONTHS),
                    onBack = {},
                    onSelectRange = {},
                    onOpenMetric = {},
                    onOpenMethods = {},
                    onAskCoach = {}
                )
            }
        }
        val hint = "On this day. Tap the chart again to go back."
        compose.onNodeWithText(hint, useUnmergedTree = true).assertDoesNotExist()
        compose.onNode(hasContentDescriptionContaining("Form over 3 months: 91 points.")).performTouchInput { click(center) }
        compose.onNodeWithText(hint, useUnmergedTree = true).assertExists()
        compose.onNode(hasContentDescriptionContaining("Form over 3 months: 91 points.")).performTouchInput { click(center) }
        compose.onNodeWithText(hint, useUnmergedTree = true).assertDoesNotExist()
    }

    /** RVP-019: TalkBack steps through the charts day by day, on a metric's page and in the hub's hero. */
    @Test
    fun aMetricsChartIsSteppedThroughDayByDay() {
        val metrics = metrics()
        val state = detailState(metrics, MetricId.FITNESS, MetricRange.THREE_MONTHS)
        val series = assertNotNull(state.detail).series
        compose.setContent {
            StrideTheme(reduceMotion = true) {
                MetricDetailScreen(
                    state = state,
                    onBack = {},
                    onSelectRange = {},
                    onOpenMetric = {},
                    onOpenMethods = {},
                    onAskCoach = {}
                )
            }
        }
        stepsBackADay(series.map { it.date })
    }

    private val read get() = compose.onNode(steppable).fetchSemanticsNode().config[SemanticsProperties.StateDescription]

    /** Close readings stay apart, each with its unit in full: the axis would round them to the same number. */
    @Test
    fun aStepReadsTheMetricsOwnDecimalsAndUnit() {
        val metrics = metrics()
        val cases = listOf(
            Triple(MetricId.VDOT, UnitSystem.METRIC, listOf("45.6", "46.4")),
            Triple(MetricId.LOAD_RATIO, UnitSystem.METRIC, listOf("1.25", "1.31")),
            Triple(MetricId.WEEKLY_VOLUME, UnitSystem.METRIC, listOf("42.4 kilometres", "41.6 kilometres")),
            Triple(MetricId.WEEKLY_VOLUME, UnitSystem.IMPERIAL, listOf("26.3 miles", "25.8 miles")),
            Triple(MetricId.RESTING_HR, UnitSystem.METRIC, listOf("47 beats per minute", "48 beats per minute")),
            Triple(MetricId.FORM, UnitSystem.METRIC, listOf("minus 12.4", "+3.0"))
        )
        val values = mapOf(
            MetricId.VDOT to listOf(45.6, 46.4),
            MetricId.LOAD_RATIO to listOf(1.25, 1.31),
            MetricId.WEEKLY_VOLUME to listOf(42.4, 41.6),
            MetricId.RESTING_HR to listOf(47.0, 48.0),
            MetricId.FORM to listOf(-12.4, 3.0)
        )
        var case by mutableStateOf(cases.first())
        compose.setContent {
            val (id, units) = case
            val page = detailState(metrics, id, MetricRange.THREE_MONTHS)
            val series = values.getValue(id).mapIndexed { i, v -> MetricSeriesPoint("2026-10-0${i + 1}", v) }
            val state = page.copy(detail = page.detail?.copy(series = series), units = units, trend = null)
            StrideTheme(reduceMotion = true) {
                key(case) {
                    MetricDetailScreen(state, onBack = {}, onSelectRange = {}, onOpenMetric = {}, onOpenMethods = {}, onAskCoach = {})
                }
            }
        }
        for (next in cases) {
            case = next
            compose.waitForIdle()
            assertTrue(read.startsWith(shortDate("2026-10-02")) && read.endsWith(" ${next.third[1]}"), "${next.first}: $read")
            compose.onNode(steppable).performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
            assertTrue(read.startsWith(shortDate("2026-10-01")) && read.endsWith(" ${next.third[0]}"), "${next.first}: $read")
        }
    }

    /** The step says what the list under the chart says, lost or gained, never "-2%" or "-0%". */
    @Test
    fun aDurabilityStepSaysLostOrGained() {
        val losses = listOf(4.0, -1.6, -0.3)
        val trend = durabilityTrend(
            losses.mapIndexed { i, v -> DurabilityRun("$i", "2026-10-0${i + 1}", RunDurability(comparable = true, efficiencyLossPct = v)) },
            "2026-07-13",
            "2026-11-01"
        )
        compose.setContent {
            StrideTheme(reduceMotion = true) {
                DurabilityScreen(DurabilityUiState(isLoading = false, trend = trend), onBack = {}, onOpenRun = {}, onAskCoach = {})
            }
        }
        listOf("0.3% gained late on", "1.6% gained late on", "4.0% lost late on").forEachIndexed { back, words ->
            val at = losses.lastIndex - back
            if (back > 0) compose.onNode(steppable).performSemanticsAction(SemanticsActions.SetProgress) { it(at.toFloat()) }
            assertTrue(read.startsWith(shortDate("2026-10-0${at + 1}")) && read.endsWith(" $words"), read)
            compose.onAllNodesWithText(words).assertCountEquals(1)
        }
    }

    @Test
    fun theHeroChartIsSteppedThroughDayByDay() {
        val season = (1..30).map { SeasonPoint("2026-06-%02d".format(it), 40.0 + it, 50.0, -10.0 + it, 40.0 + it, 50.0) }
        val tiles = metrics().tiles.tiles.associateBy { it.id }
        compose.setContent { StrideTheme(reduceMotion = true) { FitnessHero(tiles, season, UnitSystem.METRIC, {}) } }
        stepsBackADay(season.map { it.date })
        assertTrue("69" in read && "50" in read && "19" in read, read)
    }

    private val steppable = SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)

    private fun stepsBackADay(dates: List<String>) {
        val chart = compose.onNode(steppable)
        fun reads(date: String) = SemanticsMatcher("reads $date") {
            it.config[SemanticsProperties.StateDescription].startsWith("${shortDate(date)}: ")
        }
        chart.assert(reads(dates.last()))
        chart.performSemanticsAction(SemanticsActions.SetProgress) { it(dates.lastIndex - 1f) }
        chart.assert(reads(dates[dates.lastIndex - 1]))
    }
}
