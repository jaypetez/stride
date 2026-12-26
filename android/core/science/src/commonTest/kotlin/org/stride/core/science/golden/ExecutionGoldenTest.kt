package org.stride.core.science.golden

import kotlin.test.Test
import kotlin.test.assertTrue
import org.stride.core.science.plan.executionReport
import org.stride.core.science.run.durabilityRunsMissing
import org.stride.core.science.run.durabilityTrend
import org.stride.core.science.run.runDurability
import org.stride.core.science.run.runSplits

/** Execution scoring, durability and run splits against `execution.json` and `durability.json`. */
class ExecutionGoldenTest {
    @Test
    fun execution() {
        val cases = runGoldenFile(
            "execution.json",
            mapOf("executionReport" runs { c -> encode(executionReport(c.arg("session"), c.arg("activity"), c.arg("options"))) })
        )
        assertTrue(cases >= MIN_EXECUTION_CASES)
    }

    @Test
    fun durabilityAndSplits() {
        runGoldenFile(
            "durability.json",
            mapOf(
                "runDurability" runs { c -> encode(runDurability(c.arg("activity"), c.arg("options"))) },
                "durabilityTrend" runs { c -> encode(durabilityTrend(c.arg("runs"), c.arg("from"), c.arg("to"))) },
                "durabilityRunsMissing" runs { c -> encode(durabilityRunsMissing(c.arg("compared"))) },
                "runSplits" runs { c -> encode(runSplits(c.arg("activity"), c.arg("laps"), c.arg("unitM"))) }
            )
        )
    }

    private companion object {
        const val MIN_EXECUTION_CASES = 25
    }
}
