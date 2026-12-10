package org.stride.core.science.golden

import kotlin.test.Test
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.Units
import org.stride.core.science.model.WorkoutStep
import org.stride.core.science.plan.GlyphOptions
import org.stride.core.science.plan.StripProgressEntry
import org.stride.core.science.plan.paceLadder
import org.stride.core.science.plan.planA11ySummary
import org.stride.core.science.plan.seasonStrip
import org.stride.core.science.plan.weekIntensityVsCaps
import org.stride.core.science.plan.workoutGlyph

/**
 * plan-visuals.json (PLAN-040, ported in PLAN-050): workout glyphs, season strip, caps bars, pace ladder and the
 * accessible summary. Part of the golden parity suite; kept in its own class so the parallel matching port (PLAN-030)
 * and this one do not edit the same file.
 */
class PlanVisualsGoldenTest {
    /** The strip reads only date, status and actual distance of a progress entry; the rest of PlanProgress is ignored. */
    private fun GoldenCase.progress(): List<StripProgressEntry>? {
        val p = input["progress"]
        if (p == null || p is JsonNull) return null
        return p.jsonObject.getValue("entries").jsonArray.map { e ->
            val o = e.jsonObject
            StripProgressEntry(
                date = o.getValue("date").jsonPrimitive.content,
                status = o.getValue("status").jsonPrimitive.content,
                actualDistanceM = o["actualDistanceM"]?.jsonPrimitive?.doubleOrNull
            )
        }
    }

    @Test
    fun planVisualsGolden() {
        runGoldenFile(
            "plan-visuals.json",
            mapOf(
                "workoutGlyph" runs { c ->
                    encode(workoutGlyph(c.arg<List<WorkoutStep>>("steps"), c.arg<GlyphOptions?>("opts") ?: GlyphOptions()))
                },
                "seasonStrip" runs { c -> encode(seasonStrip(c.arg<TrainingPlan>("plan"), c.progress(), c.arg("asOf"))) },
                "weekIntensityVsCaps" runs { c -> encode(weekIntensityVsCaps(c.arg<PlanWeek>("week"))) },
                "paceLadder" runs { c -> encode(paceLadder(c.arg("vdot"), c.arg<Units>("units"))) },
                "planA11ySummary" runs { c ->
                    encode(planA11ySummary(c.arg<TrainingPlan>("plan"), c.progress(), c.arg("asOf"), c.arg<Units>("units")))
                }
            )
        )
    }
}
