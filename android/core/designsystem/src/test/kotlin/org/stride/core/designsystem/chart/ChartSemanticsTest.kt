package org.stride.core.designsystem.chart

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.stride.core.designsystem.theme.StrideTheme

/** Each chart exposes one TalkBack node: the caller's description plus the data summary (RACE-005). */
@RunWith(AndroidJUnit4::class)
class ChartSemanticsTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun lineChartDescribesItsData() {
        compose.setContent {
            StrideTheme(reduceMotion = true) {
                LineChart(
                    series = listOf(LineSeries("ACWR", listOf(1.0, 1.6, Double.NaN, 1.2), Color.Red)),
                    contentDescription = "Workload ratio",
                    xLabels = listOf(AxisLabel(0, "1 Oct"), AxisLabel(3, "4 Oct")),
                    band = HorizontalBand(0.8, 1.3, Color.Green, "sweet spot"),
                    thresholds = listOf(ThresholdLine(1.5, Color.Red, "spike"))
                )
            }
        }
        compose.onNodeWithContentDescription(
            "Workload ratio. ACWR: latest 1.2, low 1, high 1.6; 4 points; sweet spot from 0.8 to 1.3; spike at 1.5."
        ).assertIsDisplayed()
    }

    @Test
    fun barsZonesAndSparklineDescribeTheirData() {
        compose.setContent {
            StrideTheme {
                StackedBarChart(
                    bars = listOf(StackedBar("W1", listOf(80.0, 20.0))),
                    segmentColors = listOf(Color.Green, Color.Red),
                    segmentNames = listOf("Easy", "Hard"),
                    contentDescription = "Intensity",
                    maxValue = 100.0,
                    yLabel = { "${it.toInt()}%" }
                )
                ZoneBars(rows = listOf(ZoneBarRow("Z2", 1f, "62 %", Color.Cyan)), contentDescription = "Zones")
                Sparkline(values = listOf(52.0, 50.0, 48.0), color = Color.Green, contentDescription = "Resting HR")
            }
        }
        compose.onNodeWithContentDescription("Intensity. W1: Easy 80%, Hard 20%.").assertExists()
        compose.onNodeWithContentDescription("Zones. Z2: 62 %.").assertExists()
        compose.onNodeWithContentDescription("Resting HR. latest 48, low 48, high 52; 3 points.").assertExists()
    }

    private fun SemanticsNodeInteraction.step(by: Int) {
        val range = fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        // TalkBack's own step: the range over its steps.
        val step = (range.range.endInclusive - range.range.start) / (range.steps + 1)
        performSemanticsAction(SemanticsActions.SetProgress) { it(range.current + by * step) }
    }

    /** RVP-019: the one node steps through the values like a slider, whatever the length of the series. */
    @Test
    fun aLineChartIsSteppedThroughValueByValue() {
        var picked by mutableStateOf<Int?>(null)
        compose.setContent {
            StrideTheme(reduceMotion = true) {
                LineChart(
                    series = listOf(LineSeries("Form", listOf(4.0, Double.NaN, -2.0) + List(200) { it.toDouble() }, Color.Red)),
                    contentDescription = "Form chart",
                    selectedIndex = picked,
                    onSelectedIndexChange = { picked = it },
                    selectionLabel = { "day $it" }
                )
            }
        }
        val chart = compose.onNodeWithContentDescription("Form chart", substring = true)
        chart.assert(hasStateDescription("day 202: Form 199"))
        chart.step(-1)
        chart.assert(hasStateDescription("day 201: Form 198"))
        assertEquals(201, picked)
        chart.step(1)
        assertEquals(202, picked)
        chart.step(1)
        assertEquals(202, picked, "the latest value is the end")
        chart.performSemanticsAction(SemanticsActions.SetProgress) { it(1f) }
        chart.assert(hasStateDescription("day 1: no value"))
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription)).assertCountEquals(1)
    }

    @Test
    fun barsAndTheProgressionAreSteppedThroughToo() {
        compose.setContent {
            StrideTheme(reduceMotion = true) {
                Column {
                    StackedBarChart(
                        bars = listOf(StackedBar("W1", listOf(80.0, 20.0)), StackedBar("W2", listOf(70.0, 30.0))),
                        segmentColors = listOf(Color.Green, Color.Red),
                        segmentNames = listOf("Easy", "Hard"),
                        contentDescription = "Intensity"
                    )
                    ProgressionChart(
                        data = progression,
                        legend = ProgressionLegend("VDOT"),
                        contentDescription = "Progression",
                        entries = listOf("1 Sep" to "VDOT 44.0", "21 Sep" to "VDOT 46.0", "11 Oct" to "VDOT 45.5")
                    )
                }
            }
        }
        val bars = compose.onNodeWithContentDescription("Intensity", substring = true)
        bars.assert(hasStateDescription("W2: Easy 70, Hard 30"))
        // Two values are one TalkBack step of a twentieth apart.
        bars.performSemanticsAction(SemanticsActions.SetProgress) { it(0.95f) }
        bars.assert(hasStateDescription("W1: Easy 80, Hard 20"))
        val steps = compose.onNodeWithContentDescription("Progression", substring = true)
        steps.step(-1)
        steps.assert(hasStateDescription("21 Sep: VDOT 46.0"))
    }

    /** The axis may round; a step reads the exact value in the caller's words, and the description keeps the axis's. */
    @Test
    fun aStepReadsItsOwnFormat() {
        compose.setContent {
            StrideTheme(reduceMotion = true) {
                Column {
                    LineChart(
                        series = listOf(LineSeries("VDOT", listOf(45.6, 46.4), Color.Green)),
                        contentDescription = "Line",
                        yLabel = { "%.0f".format(it) },
                        stepValue = { "%.1f points".format(it) }
                    )
                    StackedBarChart(
                        bars = listOf(StackedBar("W1", listOf(42.4)), StackedBar("W2", listOf(41.6))),
                        segmentColors = listOf(Color.Green),
                        segmentNames = listOf("Distance"),
                        contentDescription = "Bars",
                        yLabel = { "%.0f".format(it) },
                        stepValue = { "%.1f kilometres".format(it) }
                    )
                }
            }
        }
        val line = compose.onNodeWithContentDescription("Line", substring = true)
        line.assert(hasStateDescription("VDOT 46.4 points"))
        line.performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        line.assert(hasStateDescription("VDOT 45.6 points"))
        val bars = compose.onNodeWithContentDescription("W2: Distance 42", substring = true)
        bars.assert(hasStateDescription("W2: Distance 41.6 kilometres"))
        bars.performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        bars.assert(hasStateDescription("W1: Distance 42.4 kilometres"))
    }

    @Test
    fun aStepNeverLeavesTheChart() {
        assertEquals(4, stepTo(4, 9f, 5))
        assertEquals(0, stepTo(0, -3f, 5))
        assertEquals(2, stepTo(1, 1.2f, 5))
        assertEquals(1, stepTo(2, 1.9f, 5))
        assertEquals(3, stepTo(3, Float.NaN, 5))
        assertEquals(3, stepTo(3, 3f, 5))
    }

    private val progression = ProgressionChartData(
        steps = listOf(ProgressionStep(0, 44.0), ProgressionStep(20, 46.0), ProgressionStep(40, 45.5)),
        marks = listOf(
            ProgressionMark(20, 46.0, EvidenceMark.Used),
            ProgressionMark(30, 44.5, EvidenceMark.Unused),
            ProgressionMark(40, 45.5, EvidenceMark.Break)
        ),
        band = listOf(ProgressionBandPoint(56, 44.5, 45.5, 46.5), ProgressionBandPoint(63, 44.2, 45.5, 46.8)),
        goal = 47.0,
        yMin = 42.0,
        yMax = 48.0,
        yTicks = listOf(ProgressionTick(42.0, "42", "45:00"), ProgressionTick(45.0, "45", "42:30"), ProgressionTick(48.0, "48", null)),
        xTicks = listOf(ProgressionDateTick(0, "1 Sep"), ProgressionDateTick(28, "29 Sep"), ProgressionDateTick(56, "27 Oct")),
        fromDay = 0,
        todayDay = 56,
        endDay = 63
    )

    /** PLAN-065: the VDOT progression chart is one node: the caller's summary plus one entry per step. */
    @Test
    fun progressionChartDescribesItsSteps() {
        compose.setContent {
            StrideTheme(reduceMotion = true) {
                ProgressionChart(
                    data = progression,
                    legend = ProgressionLegend("VDOT", "80% band", "Goal", "Today"),
                    contentDescription = "VDOT from 1 Sep to 27 Oct",
                    entries = listOf("1 Sep" to "VDOT 44.0", "21 Sep" to "VDOT 46.0")
                )
            }
        }
        compose.onNodeWithContentDescription("VDOT from 1 Sep to 27 Oct. 1 Sep: VDOT 44.0; 21 Sep: VDOT 46.0.").assertIsDisplayed()
    }

    /** RTL mirrors the axes; with no band, goal or end labels the chart still draws and describes itself. */
    @Test
    fun progressionChartRightToLeftWithoutBand() {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                StrideTheme {
                    ProgressionChart(
                        data = progression.copy(
                            band = emptyList(),
                            goal = null,
                            yTicks = progression.yTicks.map { it.copy(endLabel = null) }
                        ),
                        legend = ProgressionLegend("VDOT"),
                        contentDescription = "VDOT"
                    )
                }
            }
        }
        compose.onNodeWithContentDescription("VDOT").assertIsDisplayed()
    }

    /** PLAN-050: the season strip names its phase bands, the caps rows their cap and the ladder every lane. */
    @Test
    fun planChartsDescribeTheirData() {
        compose.setContent {
            StrideTheme(reduceMotion = true) {
                SeasonStripChart(
                    columns = listOf(StripColumn("1", 40.0, 38.0, listOf("R")), StripColumn("2", 44.0, 0.0, listOf("T", "I"))),
                    bands = listOf(StripBand("Phase II", 0, 1)),
                    maxValue = 44.0,
                    contentDescription = "Season strip. Week 1 of 2.",
                    todayIndex = 0,
                    todayLabel = "Today"
                )
                ZoneBars(
                    rows = listOf(ZoneBarRow("T", 0.9f, "4.6 of 5 km", Color.Green, capFraction = 1f, capText = "near cap")),
                    contentDescription = "Intensity vs caps"
                )
                PaceLadderChart(
                    lanes = listOf(LadderLane("E", 0f, 0.3f, Color.Gray, "5:34–6:14 /km")),
                    ticks = listOf(LadderTick(0f, "6:30"), LadderTick(1f, "3:30")),
                    contentDescription = "Training paces"
                )
            }
        }
        compose.onNodeWithContentDescription("Season strip. Week 1 of 2. Phase II, weeks 1 to 2.").assertExists()
        compose.onNodeWithContentDescription("Intensity vs caps. T: 4.6 of 5 km, near cap.").assertExists()
        compose.onNodeWithContentDescription("Training paces. E: 5:34–6:14 /km.").assertExists()
    }

    /** Dragging hands every picked sample to the owner; tapping the picked one lets it go. */
    @Test
    fun scrubbingMovesTheHoistedSelection() {
        val picked = mutableListOf<Int?>()
        compose.setContent {
            var selected by remember { mutableStateOf<Int?>(null) }
            StrideTheme(reduceMotion = true) {
                LineChart(
                    series = listOf(LineSeries("Pace", List(11) { 300.0 + it }, Color.Red)),
                    contentDescription = "Pace",
                    showLegend = false,
                    selectedIndex = selected,
                    onSelectedIndexChange = {
                        picked += it
                        selected = it
                    }
                )
            }
        }
        val chart = compose.onNodeWithContentDescription("Pace", substring = true)
        chart.performTouchInput { swipeRight(startX = width * 0.4f, endX = width - 1f) }
        compose.runOnIdle {
            assertEquals(10, picked.last())
            assertEquals(picked.filterNotNull().sorted().distinct(), picked.toList<Int?>())
        }
        chart.performTouchInput { click(Offset(width - 1f, height / 2f)) }
        compose.runOnIdle { assertEquals(null, picked.last()) }
    }
}
