package org.stride.feature.fitness

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.core.data.insights.ProgressMetrics
import org.stride.core.data.insights.ProgressOverview
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.shared.metrics.METRIC_CATALOGUE
import org.stride.core.shared.metrics.METRIC_EMPTY_TEXT
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.metrics.MetricRange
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

    private fun metrics(demo: Boolean = true): ProgressMetrics {
        lateinit var metrics: ProgressMetrics
        runTest {
            val fx = DemoDataFixture(this, tmp.root)
            if (demo) fx.loadDemo()
            metrics = fx.insights.metrics()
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
    fun aMetricWithoutDataShowsTheEngineEmptyReason() {
        val metrics = metrics(demo = false)
        compose.setContent { StrideTheme { ProgressHubScreen(state = hubState(metrics), onOpenPage = {}) } }
        val hrv = metrics.tile(MetricId.HRV)
        val reason = METRIC_EMPTY_TEXT.getValue(hrv.emptyReason!!)
        compose.onNodeWithTag("progress.tile.hrv").assert(hasContentDescription("HRV, no data yet, $reason"))
        compose.onNodeWithTag("progress.tile.form")
            .assert(hasContentDescriptionContaining(METRIC_EMPTY_TEXT.getValue(metrics.tile(MetricId.FORM).emptyReason!!)))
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
        compose.setContent { StrideTheme { ProgressHubScreen(state = hubState(overview), onOpenPage = { opened += it }) } }
        compose.onNodeWithTag("progress.tile.streak").performScrollTo()
            .assert(hasContentDescriptionContaining("Week streak, "))
            .assert(hasContentDescriptionContaining("Training calendar"))
            .performClick()
        assertEquals(listOf("streak"), opened)
        for (def in METRIC_CATALOGUE) compose.onNodeWithTag("progress.tile.${def.id.wire}").assertExists().assertHasClickAction()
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
}
