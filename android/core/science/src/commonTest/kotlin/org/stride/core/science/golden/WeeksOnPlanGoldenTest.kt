package org.stride.core.science.golden

import kotlin.test.Test
import kotlinx.serialization.json.JsonNull
import org.stride.core.science.plan.WeeksOnPlanInput
import org.stride.core.science.plan.mergePlanDays
import org.stride.core.science.plan.planDayRecords
import org.stride.core.science.plan.weeksOnPlan

/** weeks-on-plan.json (#1114): what keeps, ends and pauses a run of weeks on plan. */
class WeeksOnPlanGoldenTest {
    @Test
    fun weeksOnPlanGolden() {
        runGoldenFile(
            "weeks-on-plan.json",
            mapOf(
                "planDayRecords" runs { c -> encode(planDayRecords(c.arg<WeeksOnPlanInput>("input"))) },
                "mergePlanDays" runs { c -> encode(mergePlanDays(c.arg("a"), c.arg("b"))) },
                "weeksOnPlan" runs { c -> weeksOnPlan(c.arg("input"))?.let { encode(it) } ?: JsonNull }
            )
        )
    }
}
