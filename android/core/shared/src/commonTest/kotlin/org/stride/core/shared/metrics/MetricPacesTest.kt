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

    private fun clock(ladder: PaceLadder, zone: VisualZone): Pair<String, String> {
        val lane = ladder.lanes.first { it.zone == zone }
        return RunsFormat.duration(lane.slowSec) to RunsFormat.duration(lane.fastSec)
    }
}
