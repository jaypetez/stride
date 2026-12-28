package org.stride.core.science.golden

import kotlin.test.Test
import kotlinx.serialization.json.decodeFromJsonElement
import org.stride.core.science.model.Units
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.plan.RunDistance
import org.stride.core.science.plan.easeWorkout
import org.stride.core.science.plan.longestRunCheck
import org.stride.core.science.plan.recentRunSpike
import org.stride.core.science.plan.runSpike
import org.stride.core.science.pmc.SportLoad
import org.stride.core.science.pmc.loadOverview
import org.stride.core.science.pmc.splitLoads
import org.stride.core.science.wellness.readinessV2

/** readiness-v2.json and load-series.json (the revamp's readiness, two load series and single-run spike check). */
class ReadinessV2GoldenTest {
    @Test
    fun readinessV2Golden() {
        runGoldenFile(
            "readiness-v2.json",
            mapOf(
                "readinessV2" runs { c -> encode(readinessV2(goldenJson.decodeFromJsonElement(c.input))) },
                "easeWorkout" runs { c ->
                    encode(easeWorkout(c.arg<WorkoutSuggestion>("suggestion"), c.arg("readiness"), c.arg("illness")))
                }
            )
        )
    }

    @Test
    fun loadSeriesGolden() {
        runGoldenFile(
            "load-series.json",
            mapOf(
                "splitLoads" runs { c -> encode(splitLoads(c.arg<List<SportLoad>>("rows"))) },
                "loadOverview" runs { c -> encode(loadOverview(splitLoads(c.arg<List<SportLoad>>("rows")), c.arg("asOf"))) },
                "runSpike" runs { c ->
                    encode(runSpike(c.arg<RunDistance>("run"), c.arg<List<RunDistance>>("history"), c.arg<Units>("units")))
                },
                "recentRunSpike" runs { c ->
                    val resting = c.arg<Boolean?>("resting") == true
                    encode(recentRunSpike(c.arg<List<RunDistance>>("runs"), c.arg("asOf"), c.arg<Units>("units"), resting = resting))
                },
                "longestRunCheck" runs { c ->
                    val runs = c.arg<List<RunDistance>>("runs")
                    encode(longestRunCheck(runs, c.arg("asOf"), c.arg<Units>("units"), resting = c.arg("resting")))
                }
            )
        )
    }
}
