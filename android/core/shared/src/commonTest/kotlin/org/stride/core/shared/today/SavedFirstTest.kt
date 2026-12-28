package org.stride.core.shared.today

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.PlanHoldKind
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.util.DateKeys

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
    fun aLargerShareOfAnEasyRunIsLessOfAHold() {
        val inOrder = listOf(
            freedom(CheckInPhase.STOPPED),
            freedom(CheckInPhase.REST),
            freedom(CheckInPhase.EASY, 0.5),
            freedom(CheckInPhase.EASY, 0.75),
            freedom(CheckInPhase.EASY),
            freedom(null)
        )
        assertEquals(inOrder.sorted().distinct(), inOrder)
    }

    /** What the engine's stages leave of [day], read from them alone. */
    private fun PainAnswers.left(day: String): Double {
        val given = answer ?: return 2.0
        if (given.halted) return -1.0
        val stage = given.stages.filter { day in it.from..it.to }
        return if (stage.any { it.kind == PlanHoldKind.REST }) 0.0 else stage.minOfOrNull { it.share ?: 1.0 } ?: 2.0
    }

    /** Every pain answer after every other one, on each day until its stages are over. */
    @Test
    fun noPainAnswerThatLeavesMoreOfAnyDayCountsUnsaved() {
        val days = (0..30).map { DateKeys.addDays(today, it) }
        val answers = PainSeverity.entries.flatMap { listOf(it to null, it to "Numb since yesterday") }
        for ((worse, note) in answers) {
            val before = CheckInAnswers().hurts(worse, note).pain
            for (day in days.take(25)) {
                for ((severity, next) in answers) {
                    val report = PainReport(PainArea.KNEE, severity, changesStride = false, note = next)
                    val after = before.answered(report, day) ?: continue
                    val more = days.any { it >= day && after.left(it) > before.left(it) }
                    assertEquals(more, before.easedBy(after, day), "$worse $note, on $day $severity $next")
                }
            }
        }
    }

    /**
     * A stop that could not be saved is asked about again when the same is saved once more. One that is kept is not, but its
     * question stays open until it is answered.
     */
    @Test
    fun aStopThatWasNotSavedIsAskedAboutAgain() {
        val note = "I fainted"
        val failed = CheckInAnswers().let { it.withUnsaved(it.stoppedByRun(note, today), today) }
        val again = failed.stoppedByRun("$note, windy", today)
        assertEquals(true, again.asked?.isNew)
        assertFalse(again.deniedOnRun().state(today).stopped)
        assertEquals(false, again.stoppedByRun(note, today).asked?.isNew, "saved by now")
        assertNull(failed.stoppedByRun("chest pain", today).asked, "a no to that says nothing of the fainting")
    }

    @Test
    fun theSameSignOnceMoreLeavesTheQuestionOpen() {
        val first = CheckInAnswers().stoppedByRun("I fainted", today)
        val second = first.stoppedByRun("I fainted. Windy", today)
        assertEquals(listOf(true, false), listOf(first, second).map { it.asked?.isNew })
        assertFalse(second.deniedOnRun().state(today).stopped)
        // A second save that failed asks nothing new either.
        val failed = first.withUnsaved(second, today).stoppedByRun("I fainted", today)
        assertEquals(false, failed.asked?.isNew)
        assertFalse(failed.deniedOnRun().state(today).stopped)
        // Another sign: a "no" about the first says nothing of it.
        assertTrue(second.stoppedByRun("chest pain", today).deniedOnRun().state(today).stopped)
    }

    @Test
    fun aYesClosesTheQuestion() {
        val yes = CheckInAnswers().stoppedByRun("I fainted", today).confirmedOnRun("I fainted", today)
        assertNull(yes.asked)
        assertTrue(yes.deniedOnRun().state(today).stopped)
        assertTrue(CheckInAnswers().confirmedOnRun("I fainted", today).state(today).stopped, "something ended it meanwhile")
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
        assertTrue(held.state(today).stopped)
        assertEquals(severe.illness, held.asked?.denied(held.illness), "a no still ends the stop")

        val cold = ill(IllnessKind.ABOVE_NECK)
        val fine = cold.ill(IllnessKind.NONE, today, at = 1)
        assertEquals(cold.illness, cold.withUnsaved(fine, today).illness)
        assertEquals(ill(IllnessKind.CARDIAC).illness, cold.withUnsaved(cold.ill(IllnessKind.CARDIAC, today, at = 1), today).illness)
    }
}
