package org.stride.core.designsystem.chart

import androidx.compose.ui.graphics.Color
import kotlin.test.assertEquals
import org.junit.Test

class ChartSummaryTest {
    private val phrases = ChartSummaryPhrases(
        series = "%1\$s: latest %2\$s, low %3\$s, high %4\$s",
        unnamedSeries = "latest %1\$s, low %2\$s, high %3\$s",
        points = { n -> if (n == 1) "$n point" else "$n points" },
        band = "%1\$s from %2\$s to %3\$s",
        threshold = "%1\$s at %2\$s",
        row = "%1\$s: %2\$s",
        segment = "%1\$s %2\$s",
        phaseBand = "%1\$s, weeks %2\$s to %3\$s",
        cap = "%1\$s: %2\$s, %3\$s",
        noValue = "no value"
    )

    @Test
    fun linesSummariseLatestLowHighCountAndReferences() {
        val text = ChartSummary.lines(
            base = "Acute to chronic workload ratio",
            series = listOf(LineSeries("ACWR", listOf(1.0, 1.6, Double.NaN, 0.9, 1.2), Color.Red)),
            phrases = phrases,
            format = ChartMath::defaultLabel,
            band = HorizontalBand(0.8, 1.3, Color.Green, "sweet spot"),
            thresholds = listOf(ThresholdLine(1.5, Color.Red, "spike"), ThresholdLine(2.0, Color.Red))
        )
        assertEquals(
            "Acute to chronic workload ratio. ACWR: latest 1.2, low 0.9, high 1.6; 5 points; sweet spot from 0.8 to 1.3; spike at 1.5.",
            text
        )
    }

    @Test
    fun keepsTheCallersFullStopAndSkipsEmptySeries() {
        val text = ChartSummary.lines(
            base = "Pace over time.",
            series = listOf(LineSeries("", listOf(300.0, 320.0), Color.Blue), LineSeries("Empty", listOf(Double.NaN), Color.Red)),
            phrases = phrases,
            format = { "%d:%02d".format(it.toInt() / 60, it.toInt() % 60) }
        )
        assertEquals("Pace over time. latest 5:20, low 5:00, high 5:20; 2 points.", text)
    }

    @Test
    fun barsListEveryBarsSegmentsAndTheTarget() {
        val text = ChartSummary.bars(
            base = "Weekly intensity",
            bars = listOf(StackedBar("14 Sep", listOf(82.0, 10.0, 8.0)), StackedBar("21 Sep", listOf(74.0, 16.0))),
            segmentNames = listOf("Easy", "Moderate", "Hard"),
            phrases = phrases,
            format = { "${it.toInt()}%" },
            target = ThresholdLine(80.0, Color.Green, "80/20")
        )
        assertEquals(
            "Weekly intensity. 14 Sep: Easy 82%, Moderate 10%, Hard 8%; 21 Sep: Easy 74%, Moderate 16%; 80/20 at 80%.",
            text
        )
    }

    @Test
    fun zonesListEachRow() {
        val rows = listOf(ZoneBarRow("Z1", 0.1f, "5 %", Color.Gray), ZoneBarRow("Z2", 1f, "62 %", Color.Cyan))
        assertEquals("Time in zones. Z1: 5 %; Z2: 62 %.", ChartSummary.zones("Time in zones", rows, phrases))
    }

    @Test
    fun capsRowsNameTheirCap() {
        val rows = listOf(
            ZoneBarRow("E", 0.7f, "30 km", Color.Gray),
            ZoneBarRow("T", 0.9f, "4.6 of 5 km", Color.Green, capFraction = 1f, capText = "near cap")
        )
        assertEquals("Intensity vs caps. E: 30 km; T: 4.6 of 5 km, near cap.", ChartSummary.zones("Intensity vs caps", rows, phrases))
    }

    @Test
    fun stripNamesEachPhaseBandWithItsWeeks() {
        val columns = (1..6).map { StripColumn("$it", planned = 40.0 + it, done = 0.0) }
        val bands = listOf(StripBand("Phase I", 0, 2), StripBand("Phase II", 3, 5), StripBand("Phase III", 6, 7))
        assertEquals(
            "Season strip. Week 1 of 6. Phase I, weeks 1 to 3; Phase II, weeks 4 to 6.",
            ChartSummary.strip("Season strip. Week 1 of 6.", columns, bands, phrases)
        )
    }

    @Test
    fun ladderListsEveryLane() {
        val lanes = listOf(LadderLane("E", 0f, 0.3f, Color.Gray, "5:34–6:14 /km"), LadderLane("T", 0.6f, 0.6f, Color.Green, "4:15 /km"))
        assertEquals("Paces. E: 5:34–6:14 /km; T: 4:15 /km.", ChartSummary.ladder("Paces", lanes, phrases))
    }

    @Test
    fun emptyDataLeavesTheBaseUntouched() {
        assertEquals("Nothing yet", ChartSummary.lines("Nothing yet ", emptyList(), phrases, ChartMath::defaultLabel))
        assertEquals("a; b.", ChartSummary.combine("", listOf("a", "b")))
    }

    @Test
    fun segmentsSplitAtGapsAndKeepTheirXPositions() {
        val segments = LineSegments.split(
            listOf(
                LineSeries("a", listOf(Double.NaN, 1.0, 2.0, Double.NaN, Double.NaN, 3.0), Color.Red),
                LineSeries("b", listOf(4.0, 5.0), Color.Blue)
            )
        )
        assertEquals(
            listOf(LineSegment(0, 1, listOf(1.0, 2.0)), LineSegment(0, 5, listOf(3.0)), LineSegment(1, 0, listOf(4.0, 5.0))),
            segments
        )
    }
}
