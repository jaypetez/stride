package org.stride.core.shared.today

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.stride.core.model.CheckInOutcome
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.planSessions
import org.stride.core.shared.golden.readGoldenText
import org.stride.core.shared.plan.AdaptPlan
import org.stride.core.shared.plan.AdaptRows
import org.stride.core.shared.plan.AdaptState
import org.stride.core.shared.plan.PlanAdapt
import org.stride.core.shared.plan.sources

/** What the card under an illness answer says beside a kept pain answer, with the plan and rows of check-in-answers.json. */
class CheckInOutcomesTest {
    private val json = Json { explicitNulls = false }
    private val fixture = json.parseToJsonElement(readGoldenText("check-in-answers.json")).jsonObject.getValue("fixture").jsonObject
    private val plan = json.decodeFromJsonElement(TrainingPlan.serializer(), fixture.getValue("plan"))
    private val rows = json.decodeFromJsonElement(AdaptRows.serializer(), fixture.getValue("rows"))
    private val state = json.decodeFromString(AdaptState.serializer(), fixture.getValue("stateJson").jsonPrimitive.content)
    private val savedPlan = AdaptPlan(plan, assertNotNull(state.context), state.adaptation)

    /** A day of the plan with a run on it, after the first answers of the fixture. */
    private val day = planSessions(plan).first { it.date >= "2027-01-13" && it.session.type != WorkoutType.REST }.date
    private val none = CheckInAnswers()

    private fun sore(severity: PainSeverity, note: String? = null) =
        none.sore(PainReport(PainArea.KNEE, severity, changesStride = false, note = note), day)

    private fun CheckInAnswers.outcome(symptom: CheckInSymptom): CheckInOutcome {
        val now = "${day}T12:00:00Z"
        val inputs = PlanAdapt.inputs(plan, rows.sources(plan, day, TimeZone.UTC), day, now)
        val hold = state(day, savedPlan, inputs, imperial = false, nowIso = now)
        val view = adaptedToday(savedPlan, inputs, hold.spell(), inputs.ran, day, now) { hold.painPhase }
        return hold.outcome(symptom, view, plan, inputs.ran, day)
    }

    @Test
    fun severePainRestsTheDayWhateverTheIllnessAnswer() {
        assertTrue(none.outcome(CheckInSymptom.NONE).today.isNotEmpty(), "a run without the pain")
        val fine = sore(PainSeverity.SEVERE).outcome(CheckInSymptom.NONE)
        assertFalse(fine.halted)
        assertEquals(emptyList(), fine.today)
        assertTrue(fine.changes.any { it.date == day && it.after == "Rest" && it.reason.isNotBlank() }, "${fine.changes}")
        assertTrue(fine.reasons.isNotEmpty())
        assertEquals(fine.changes.map { it.date }.distinct().sorted(), fine.changes.map { it.date })
        val cold = sore(PainSeverity.SEVERE).ill(IllnessKind.ABOVE_NECK, day, at = 0).outcome(CheckInSymptom.ABOVE_NECK)
        assertEquals(emptyList(), cold.today)
    }

    @Test
    fun aStopForPainIsAStopHere() {
        for (kept in listOf(sore(PainSeverity.MILD, "severe pain at night"), CheckInAnswers.read("{"))) {
            val said = kept.outcome(CheckInSymptom.NONE)
            assertTrue(said.halted && said.today.isEmpty() && said.changes.isEmpty() && said.reasons.isNotEmpty(), "$said")
            val alone = kept.state(day).let { checkInWithoutPlan(CheckInSymptom.valueOf(it.illness.name)).withPain(it) }
            assertTrue(alone.halted && alone.reasons.isNotEmpty(), "without a plan: $alone")
        }
    }
}
