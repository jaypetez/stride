package org.stride.core.shared.metrics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.Units
import org.stride.core.science.plan.PaceLadder
import org.stride.core.science.plan.VisualZone
import org.stride.core.science.plan.paceLadder
import org.stride.core.science.vdot.VdotFreshness
import org.stride.core.science.vdot.VdotSource
import org.stride.core.shared.coach.buildMetricFacts
import org.stride.core.shared.runs.RunsFormat

/** Whole seconds per km turned into miles were often a second off the pace ladder. Mirrors metric-view.test.ts. */
class MetricPacesTest {
    @Test
    fun thePageShowsTheLaddersPaces() {
        for (half in 60..140) {
            val vdot = half / 2.0
            val input = MetricInput(
                vdotSteps = listOf(MetricVdotStep("2026-01-01", vdot)),
                vdotNow = MetricVdotNow(VdotSource.RACE, 10, VdotFreshness.FRESH)
            )
            val page = metricDetail(MetricId.TRAINING_PACES, MetricRange.THREE_MONTHS, input, "2026-07-09")
            for ((units, engineUnits) in listOf(UnitSystem.METRIC to Units.METRIC, UnitSystem.IMPERIAL to Units.IMPERIAL)) {
                val ladder = paceLadder(vdot, engineUnits)
                val threshold = clock(ladder, VisualZone.T).second
                val (slow, fast) = clock(ladder, VisualZone.E)
                val text = assertNotNull(metricExplanation(page, units))
                assertTrue("Threshold pace $threshold${ladder.unit}, easy $slow-$fast${ladder.unit}," in text, "$vdot: $text")
                assertEquals(threshold, RunsFormat.paceFromSecPerKm(page.headline.value, units), "$vdot")
                val facts = assertNotNull(buildMetricFacts(page, units).metric)
                assertEquals(threshold, facts.valueText, "$vdot")
                assertTrue(facts.explanationValues.filterKeys { it.endsWith("SecPerKm") }.values.all { it % 1.0 == 0.0 })
            }
        }
    }

    @Test
    fun theChangeIsBetweenThePacesAsTheyArePrinted() {
        fun page(vdot: Double) = metricDetail(
            MetricId.TRAINING_PACES,
            MetricRange.THREE_MONTHS,
            MetricInput(
                vdotSteps = listOf(MetricVdotStep("2026-01-01", vdot), MetricVdotStep("2026-07-01", vdot + 0.4)),
                vdotNow = MetricVdotNow(VdotSource.RACE, 10, VdotFreshness.FRESH)
            ),
            "2026-07-09"
        )
        for (step in 0..79) {
            val vdot = 30.3 + step / 2.0
            val page = page(vdot)
            val change = assertNotNull(page.headline.change)
            assertEquals(page.headline.value, change.to, "$vdot")
            for ((units, engineUnits) in listOf(UnitSystem.METRIC to Units.METRIC, UnitSystem.IMPERIAL to Units.IMPERIAL)) {
                fun threshold(v: Double) = paceLadder(v, engineUnits).lanes.first { it.zone == VisualZone.T }.fastSec
                val size = threshold(vdot + 0.4) - threshold(vdot)
                val shown = change.paceIn(units)
                assertEquals(size, shown.delta, "$vdot $units")
                assertEquals(if (size == 0.0) MetricDirection.FLAT else MetricDirection.DOWN, shown.direction, "$vdot $units")
                val facts = assertNotNull(buildMetricFacts(page, units).metric)
                assertEquals(facts.value, assertNotNull(facts.change).to, "$vdot $units")
                assertEquals(size, assertNotNull(facts.change).delta, "$vdot $units")
            }
        }
        assertEquals(-3.0, assertNotNull(page(41.3).headline.change).paceIn(UnitSystem.IMPERIAL).delta)
    }

    private fun clock(ladder: PaceLadder, zone: VisualZone): Pair<String, String> {
        val lane = ladder.lanes.first { it.zone == zone }
        return RunsFormat.duration(lane.slowSec) to RunsFormat.duration(lane.fastSec)
    }
}
