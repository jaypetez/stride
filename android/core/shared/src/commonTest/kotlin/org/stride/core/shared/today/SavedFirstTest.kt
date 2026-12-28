package org.stride.core.shared.today

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity

/** Which answers count at once and which only once they are saved. */
class SavedFirstTest {
    private val today = "2026-11-10"

    private fun ill(symptom: IllnessKind) = CheckInAnswers().ill(symptom, today, at = 0)

    private fun CheckInAnswers.hurts(severity: PainSeverity, note: String? = null) =
        sore(PainReport(PainArea.KNEE, severity, changesStride = false, note = note), today)

    @Test
    fun onlyWhatEndsOrEasesAHoldWaitsForTheFile() {
        val well = CheckInAnswers()
        val cold = ill(IllnessKind.ABOVE_NECK)
        val fever = ill(IllnessKind.SYSTEMIC)
        val stop = ill(IllnessKind.CARDIAC)
        val inOrder = listOf(well, cold, fever, stop)
        for ((i, a) in inOrder.withIndex()) {
            for ((j, b) in inOrder.withIndex()) assertEquals(j < i, a.illness.easedBy(b.illness, today), "$i to $j")
        }
        assertTrue(IllnessAnswers(unreadable = true).easedBy(well.illness, today), "it may have been a stop")
        assertFalse(IllnessAnswers(unreadable = true).easedBy(stop.illness, today))

        val pains = PainSeverity.entries.sortedBy { it.ordinal }.map { well.hurts(it).pain }
        for ((i, a) in pains.withIndex()) {
            assertFalse(a.easedBy(a, today), "$i")
            assertEquals(i > 0, a.easedBy(PainAnswers(), today), "$i")
            assertFalse(PainAnswers().easedBy(a, today), "$i")
        }
        assertTrue(PainAnswers(unreadable = true).easedBy(pains.last(), today))
    }

    @Test
    fun withoutTheFileTheStricterPartOfEachAnswerHolds() {
        val severe = CheckInAnswers().hurts(PainSeverity.SEVERE)
        assertEquals(severe, severe.withUnsaved(severe.hurts(PainSeverity.NONE), today))
        // Milder pain with a warning sign in the note: the sign stops training and the worse pain stays.
        val next = severe.hurts(PainSeverity.MILD, "I fainted on Tuesday")
        val held = severe.withUnsaved(next, today)
        assertEquals(next.illness, held.illness)
        assertEquals(severe.pain, held.pain)
        assertTrue(held.state(today).stopped && held.asked === next.asked)

        val cold = ill(IllnessKind.ABOVE_NECK)
        val fine = cold.ill(IllnessKind.NONE, today, at = 1)
        assertEquals(cold.illness, cold.withUnsaved(fine, today).illness)
        assertEquals(ill(IllnessKind.CARDIAC).illness, cold.withUnsaved(cold.ill(IllnessKind.CARDIAC, today, at = 1), today).illness)
    }
}
