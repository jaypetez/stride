package org.stride.core.science.golden

import kotlin.test.Test
import kotlinx.serialization.json.JsonNull
import org.stride.core.science.strength.STRENGTH_EXERCISES
import org.stride.core.science.strength.STRENGTH_ROUTINES
import org.stride.core.science.strength.StrengthInput
import org.stride.core.science.strength.StrengthSessionSpec
import org.stride.core.science.strength.buildStrengthSession
import org.stride.core.science.strength.strengthOutlook
import org.stride.core.science.strength.strengthSession
import org.stride.core.science.strength.strengthSteps
import org.stride.core.science.strength.strengthWeek
import org.stride.core.science.strength.validateStrengthWeek

/** strength.json (RVP): the exercise library, the sessions built from it and the weekly scheduler. */
class StrengthGoldenTest {
    @Test
    fun strengthGolden() {
        runGoldenFile(
            "strength.json",
            mapOf(
                "strengthExercises" runs { encode(STRENGTH_EXERCISES) },
                "strengthRoutines" runs { encode(STRENGTH_ROUTINES) },
                "buildStrengthSession" runs { c -> encode(buildStrengthSession(c.arg<StrengthSessionSpec>("spec"))) },
                "strengthSession" runs { c -> strengthSession(c.arg("id"))?.let { encode(it) } ?: JsonNull },
                "strengthSteps" runs { c -> encode(strengthSteps(strengthSession(c.arg("id"))?.items.orEmpty())) },
                "strengthOutlook" runs { c -> encode(strengthOutlook(c.arg<StrengthInput>("input"))) },
                "validateStrengthWeek" runs { c ->
                    encode(validateStrengthWeek(strengthWeek(c.arg("weekInput"), "2026-03-30"), c.arg("input")))
                }
            )
        )
    }
}
