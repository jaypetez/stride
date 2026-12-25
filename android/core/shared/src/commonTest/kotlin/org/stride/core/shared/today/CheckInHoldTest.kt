package org.stride.core.shared.today

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.shared.golden.TS_TOLERANCE
import org.stride.core.shared.golden.goldenDiff
import org.stride.core.shared.golden.readGoldenText

/** Replays contracts/science-golden/check-in-hold.json (#1134, #1135, written by `pnpm science:golden`). */
class CheckInHoldTest {
    private val json = Json { encodeDefaults = true }

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

    private fun answer(e: JsonElement): CheckInAnswer? =
        if (e is JsonNull) null else json.decodeFromJsonElement(CheckInAnswer.serializer(), e)

    private fun run(fn: String, input: JsonObject): JsonElement = when (fn) {
        "checkInHold" ->
            checkInHold(answer(input.getValue("answer")), input.text("today"), input.text("cleared").toBoolean())
                ?.let { json.encodeToJsonElement(CheckInHold.serializer(), it) }

        "recordCheckIn" -> {
            val symptom = json.decodeFromJsonElement(IllnessKind.serializer(), input.getValue("symptom"))
            recordCheckIn(answer(input.getValue("previous")), symptom, input.text("today"))
                ?.let { json.encodeToJsonElement(CheckInAnswer.serializer(), it) }
        }

        "suggestionInHold" -> {
            val next = json.decodeFromJsonElement(WorkoutSuggestion.serializer(), input.getValue("next"))
            val hold = input.getValue("hold").takeUnless { it is JsonNull }
                ?.let { json.decodeFromJsonElement(CheckInHold.serializer(), it) }
            (hold?.symptom ?: IllnessKind.NONE).suggestionInHold(next, hold?.phase)
                ?.let { json.encodeToJsonElement(WorkoutSuggestion.serializer(), it) }
        }

        "planInHold" -> {
            val plan = json.decodeFromJsonElement(TrainingPlan.serializer(), input.getValue("plan"))
            val hold = input.getValue("hold").takeUnless { it is JsonNull }
                ?.let { json.decodeFromJsonElement(CheckInHold.serializer(), it) }
            val ran = input.getValue("ran").jsonArray.map { it.jsonPrimitive.content }.toSet()
            json.encodeToJsonElement(TrainingPlan.serializer(), planInHold(plan, hold, input.text("today"), ran))
        }

        else -> error("no Kotlin handler for $fn")
    } ?: JsonNull

    @Test
    fun everyCaseMatchesTheTypeScript() {
        val cases = json.parseToJsonElement(readGoldenText("check-in-hold.json")).jsonObject.getValue("cases").jsonArray
        assertTrue(cases.size > 200, "${cases.size} cases")
        val failures = cases.map { it.jsonObject }.flatMap { c ->
            val actual = run(c.text("fn"), c.getValue("input").jsonObject)
            goldenDiff(c.getValue("output"), actual, tolerance = TS_TOLERANCE).map { "${c.text("name")}: $it" }
        }
        assertEquals(emptyList(), failures)
    }

    @Test
    fun aDateThatCannotBeReadIsNeverNoHold() {
        for (bad in listOf("", "24/12/2026", "2026-02-30", "2026-13-01")) {
            assertFailsWith<IllegalArgumentException> { checkInHold(CheckInAnswer(IllnessKind.CARDIAC, bad, DAY), DAY) }
            assertFailsWith<IllegalArgumentException> { checkInHold(CheckInAnswer(IllnessKind.CARDIAC, DAY, bad), DAY) }
            assertFailsWith<IllegalArgumentException> { recordCheckIn(null, IllnessKind.NONE, bad) }
        }
    }

    @Test
    fun aFeversEasyDaysAllowOnlyEasyRunning() {
        fun run(type: WorkoutType, minutes: Double? = 45.0) =
            WorkoutSuggestion(type = type, title = "", description = "", rationale = "", targetDurationSec = minutes?.times(60))
        assertFalse(IllnessKind.SYSTEMIC.allows(run(WorkoutType.EASY)))
        assertFalse(IllnessKind.SYSTEMIC.allows(run(WorkoutType.EASY), CheckInPhase.REST))
        assertTrue(IllnessKind.SYSTEMIC.allows(run(WorkoutType.EASY), CheckInPhase.EASY))
        assertFalse(IllnessKind.SYSTEMIC.allows(run(WorkoutType.EASY, 46.0), CheckInPhase.EASY), "longer than the first runs back may be")
        assertFalse(IllnessKind.SYSTEMIC.allows(run(WorkoutType.EASY, null), CheckInPhase.EASY), "a run of unknown length may be too long")
        assertFalse(IllnessKind.SYSTEMIC.allows(run(WorkoutType.THRESHOLD), CheckInPhase.EASY))
        for (phase in CheckInPhase.entries) assertFalse(IllnessKind.CARDIAC.allows(run(WorkoutType.REST), phase))
    }

    private companion object {
        const val DAY = "2026-12-24"
    }
}
