package org.stride.core.designsystem.chart

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.ext.junit.runners.AndroidJUnit4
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
}
