package org.stride.core.shared.fuel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.makeSession
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.RecoveryBlock
import org.stride.core.science.plan.RecoveryParams
import org.stride.core.science.plan.RecoverySignal
import org.stride.core.science.plan.recoveryBlock
import org.stride.core.science.plan.validateRecoveryBlock
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.morning.morningReport
import org.stride.core.shared.today.CheckInAnswer
import org.stride.core.shared.today.TodayAnswerKind
import org.stride.core.shared.today.TodayData
import org.stride.core.shared.today.TodayVolume
import org.stride.core.shared.today.checkInHold
import org.stride.core.shared.today.suggestionInHold
import org.stride.core.shared.today.todayAnswer
import org.stride.core.shared.widget.TodayWidgets

/** Today, the widget and the morning report on every day of the recovery block, against the block itself. */
class RecoveryDaysTest {
    private val hard = makeSession(WorkoutType.THRESHOLD, 50.0, THRESHOLD_MPS)

    private fun day(n: Int) = DateKeys.addDays(RACE, n)

    private fun block(distanceM: Double, today: String, signals: List<RecoverySignal> = emptyList()): RecoveryBlock =
        recoveryBlock(RecoveryParams(RACE, distanceM, today, USUAL_MIN, signals))

    private fun RecoveryBlock.on(date: String) =
        RecoveryModel(this, dayNumber = 1, totalDays = days.size, nextPlanFrom = endDate, offerNextGoal = false).dayOn(date)

    private fun data(today: String, next: WorkoutSuggestion?) = TodayData(
        today = today, isEmpty = false, form = null, band = null, acwr = null, acwrFlag = null, lastRun = null,
        thisWeek = TodayVolume(0.0, 0.0, 0.0, 0), lastWeek = TodayVolume(0.0, 0.0, 0.0, 0),
        wellness = null, nextWorkout = next, readiness = null, hasPlan = false, plan = null
    )

    /** Everything drawn from [data] agrees with [block] on its day. */
    private fun assertFollows(block: RecoveryBlock, data: TodayData, why: String) {
        val wanted = block.days.single { it.date == data.today }
        val answer = todayAnswer(data, null, null, imperial = false)
        val widget = TodayWidgets.build(data, null, null, imperial = false)
        val report = morningReport(data, emptyList(), imperial = false).body
        if (wanted.type == WorkoutType.REST) {
            assertEquals(TodayAnswerKind.REST, answer.kind, why)
            assertNull(answer.session, why)
            assertEquals("rest", widget.kind, why)
            assertTrue("rest day" in report, "$why: $report")
        } else {
            val run = answer.session?.session
            assertEquals(TodayAnswerKind.SUGGESTED, answer.kind, why)
            assertEquals(WorkoutType.EASY, run?.type, why)
            assertEquals(wanted.maxMinutes * 60.0, run?.targetDurationSec, why)
            assertTrue("Easy run" in report, "$why: $report")
        }
        assertTrue("hreshold" !in "$widget $report", why)
    }

    @Test
    fun aHardSuggestionBecomesTheBlocksDayOnEveryDayOfIt() {
        for (distance in DISTANCES) {
            val length = block(distance, day(1)).days.size
            for (n in 1..length) {
                val block = block(distance, day(n))
                assertFollows(block, data(day(n), block.on(day(n))?.leaves(hard)), "$distance, day $n")
            }
            assertNull(block(distance, day(length + 1)).on(day(length + 1)), "over: the suggestion is its own again")
        }
    }

    /** A fever reported on days 3 and 6, then pain: each covered day rests, and the block is that much longer afterwards too. */
    @Test
    fun aFeverAndPainInBetweenRestTheirDaysAndLengthenTheBlock() {
        val fever = CheckInAnswer(IllnessKind.SYSTEMIC, answeredOn = day(6), since = day(3))
        val until = requireNotNull(checkInHold(fever, day(6))?.until)
        val sick = DateKeys.daysBetween(day(3), until) + 1
        val pain = PainDays(DateKeys.addDays(until, 1), DateKeys.addDays(until, 3))
        for (distance in DISTANCES) {
            val clean = block(distance, day(1)).days.size
            for (n in 6..clean + sick + 3) {
                val today = day(n)
                val hold = checkInHold(fever, today)
                val illness = hold?.symptom ?: IllnessKind.NONE
                val signals = recoverySignals(RACE, today, fever, illness, listOf(pain))
                val block = block(distance, today, signals)
                val why = "$distance, day $n"
                val next = illness.suggestionInHold(requireNotNull(block.on(today)?.leaves(hard)), hold?.phase)
                assertFollows(block, data(today, next).copy(illness = illness, checkInPhase = hold?.phase), why)
                assertEquals(emptyList(), validateRecoveryBlock(block, USUAL_MIN), why)
                assertTrue(block.days.filter { it.date in day(3)..minOf(today, until) }.all { it.held }, why)
                if (today > requireNotNull(pain.to)) assertEquals(sick + 3, block.extendedByDays, why)
                assertEquals(today >= requireNotNull(pain.to), block.seeProfessional, "$why: the third day of pain")
            }
        }
    }

    @Test
    fun onlyCoveredDaysAfterTheRaceAreSignals() {
        val cold = CheckInAnswer(IllnessKind.ABOVE_NECK, answeredOn = day(-1), since = day(-3))
        val before = recoverySignals(RACE, day(9), cold, IllnessKind.NONE, listOf(PainDays(day(-2), day(2))))
        assertEquals(listOf(day(1), day(2)), before.filter { it.pain }.map { it.date })
        assertTrue(before.all { it.date > RACE })
        val open = recoverySignals(RACE, day(4), pain = listOf(PainDays(day(3), null)), lowDays = listOf(day(1)))
        assertEquals(listOf(day(1), day(3), day(4)), open.map { it.date })
        val unread = recoverySignals(RACE, day(4), illnessToday = IllnessKind.CARDIAC)
        assertEquals(listOf(RecoverySignal(day(4), illness = IllnessKind.CARDIAC)), unread)
        assertEquals(emptyList(), recoverySignals(RACE, day(9)), "a deleted answer leaves nothing")
    }

    /** The card takes the smaller number and never changes the block around it. */
    @Test
    fun theCardNeverOffersMoreThanToday() {
        val block = block(MARATHON, day(7))
        val run = block.days.first { it.maxMinutes >= 20 }
        val model = RecoveryModel(block, run, dayNumber = 1, totalDays = block.days.size, nextPlanFrom = day(29), offerNextGoal = false)
        fun answer(next: WorkoutSuggestion?) = todayAnswer(data(run.date, next), null, null, imperial = false)
        fun shown(next: WorkoutSuggestion?, held: Boolean = false) = model.asToday(answer(next), held)
        assertEquals(model, shown(run.leaves(hard)))
        assertEquals(12, shown(makeSession(WorkoutType.EASY, 12.75, THRESHOLD_MPS)).today?.maxMinutes)
        assertEquals(model, shown(null), "nothing to limit it")
        for (rest in listOf(shown(makeSession(WorkoutType.REST, 0.0, THRESHOLD_MPS)), shown(null, held = true))) {
            assertEquals(WorkoutType.REST to 0, rest.today?.let { it.type to it.maxMinutes })
            assertEquals(rest.today, rest.dayOn(run.date))
            assertEquals(block.days.filter { it != run }, rest.block.days.filter { it.date != run.date })
            assertEquals(block.extendedByDays to block.endDate, rest.block.extendedByDays to rest.block.endDate)
        }
    }

    /** The stricter of the block and the suggestion wins. */
    @Test
    fun theBlockNeverAddsToTheSuggestion() {
        val easyDay = block(MARATHON, day(1)).days.first { it.maxMinutes >= 20 }
        val short = makeSession(WorkoutType.RECOVERY, 10.0, THRESHOLD_MPS)
        assertEquals(short.copy(rationale = RECOVERY_EASY), easyDay.leaves(short))
        val rest = makeSession(WorkoutType.REST, 0.0, THRESHOLD_MPS)
        assertEquals(rest, easyDay.leaves(rest))
        assertNull(easyDay.leaves(null), "no pace to go on")
        assertEquals(WorkoutType.REST, block(MARATHON, day(1)).days.first().leaves(null)?.type)
    }

    private companion object {
        const val RACE = "2026-07-19"
        const val MARATHON = 42_195.0
        const val USUAL_MIN = 300.0
        const val THRESHOLD_MPS = 3.7
        val DISTANCES = listOf(10_000.0, 21_097.5, MARATHON)
    }
}
