package org.stride.core.shared.race

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainSeverity
import org.stride.core.shared.golden.checkKotlinGolden
import org.stride.core.shared.race.AfterRaceAdvice.Kind
import org.stride.core.shared.today.CheckInStep
import org.stride.core.shared.today.TodayAnswerKind

/**
 * `after-race.json`: the days after the race over the rows of `today-day.json`'s fixture, Kotlin only. Android's race page uses
 * [AfterRaceBlock]; the iOS `AfterRaceBridgeTests` replay it through the facade.
 */
class AfterRaceGoldenTest {
    private val pages = RacePageCases()
    private val finished = pages.finished
    private val notFinished = pages.entered.copy(outcome = RaceOutcome.NOT_FINISHED)

    private fun after(n: Int, vararg steps: CheckInStep, inputs: RacePlanInputs? = finished) =
        RacePageCases.Case(pages.around(n), steps.toList(), inputs)

    private fun ill(symptom: IllnessKind, n: Int) = pages.ill(symptom, pages.around(n))

    private fun sore(severity: PainSeverity, n: Int) = pages.sore(severity, pages.around(n))

    private val cases = pages.cases.filterKeys { page(pages.cases.getValue(it)) != null } + mapOf(
        "the first day for running" to after(3),
        "the last day of the block" to after(BLOCK_DAYS),
        "the day after the block" to after(BLOCK_DAYS + 1),
        "a head cold on a day for running" to after(4, ill(IllnessKind.ABOVE_NECK, 4)),
        "after a fever in the block" to after(9, ill(IllnessKind.SYSTEMIC, 3)),
        "pain on a day for running" to after(4, sore(PainSeverity.MODERATE, 4)),
        "pain with the race" to after(1, sore(PainSeverity.SEVERE, 1)),
        "a race that was not finished, with the gentle days" to after(1, inputs = notFinished.copy(recoveryWanted = true)),
        "not asked yet, with a cardiac sign" to after(1, ill(IllnessKind.CARDIAC, 1), inputs = null),
        "a race that was not started, with a cardiac sign" to
            after(1, ill(IllnessKind.CARDIAC, 1), inputs = pages.entered.copy(outcome = RaceOutcome.NOT_STARTED)),
        "after a finish, with an answer that cannot be read" to
            after(2, CheckInStep(pages.around(2), CheckInStep.Act.DAMAGED, stored = "not a check-in"))
    )

    private fun page(c: RacePageCases.Case): AfterRacePage? = AfterRacePage.of(pages.read(c).racePage(c.entries))

    private fun page(name: String): AfterRacePage = assertNotNull(page(cases.getValue(name)), name)

    @Test
    fun afterRaceGolden() {
        checkKotlinGolden(
            "after-race.json",
            buildJsonObject {
                put(
                    "meta",
                    buildJsonObject {
                        put("generator", "android/core/shared AfterRaceGoldenTest (Kotlin; no TypeScript twin)")
                        put("update", "./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true")
                        put(
                            "description",
                            "The days after the race (AfterRacePage, IOS-144) over the plan and rows of today-day.json's fixture, with " +
                                "every kind of check-in. Every answer is made up."
                        )
                    }
                )
                put(
                    "cases",
                    JsonArray(
                        cases.map { (name, c) ->
                            buildJsonObject {
                                put("name", name)
                                put("fn", "afterRace")
                                put("input", pages.input(c))
                                put("output", pages.json.encodeToJsonElement(AfterRacePage.serializer(), page(name)))
                            }
                        }
                    )
                )
            }
        )
    }

    /** Under a stop the result is a record: no day, minutes, date, question or way on, whatever the runner had said. */
    @Test
    fun aStopLeavesOnlyTheResult() {
        val stopped = cases.keys.filter { "cardiac" in it || "cannot be read" in it }
        assertEquals(4, stopped.size)
        for (name in stopped) {
            val p = page(name)
            assertTrue(p.stopped, name)
            assertEquals(RecoveryCard.PAUSED, p.recoveryCard, name)
            assertNull(p.block, name)
            assertNull(p.nextGoal, name)
            assertNull(p.correction, name)
        }
        assertEquals(RaceOutcome.FINISHED, page("after a finish, with a cardiac sign").outcome)
        for (name in cases.keys - stopped.toSet()) assertFalse(page(name).stopped, name)
    }

    /**
     * A check-in only makes the return slower. A held day moves the days after it back, so a run can land on a date that was a
     * rest day; but by any date there is no more running in all, no longer run, and hard training is no nearer.
     */
    @Test
    fun aCheckInOnlySlowsTheReturn() {
        val answers = listOf(IllnessKind.ABOVE_NECK, IllnessKind.SYSTEMIC).map { s -> { n: Int -> ill(s, n) } } +
            PainSeverity.entries.map { s -> { n: Int -> sore(s, n) } }
        for (given in 1..BLOCK_DAYS) {
            for ((i, answer) in answers.withIndex()) {
                for (n in given..minOf(given + 2, BLOCK_DAYS)) {
                    val name = "answer $i on day $given, seen on day $n"
                    val well = assertNotNull(page(after(n)))
                    val held = assertNotNull(page(after(n, answer(given))))
                    if (held.stopped) continue
                    val free = assertNotNull(well.block, name)
                    val block = assertNotNull(held.block, name)
                    for (day in block.days) {
                        val left = block.minutesUntil(day.date)
                        val all = free.minutesUntil(day.date)
                        assertTrue(left.sum() <= all.sum(), "$name: ${day.date} in all")
                        assertTrue(left.max() <= all.max(), "$name: ${day.date} at most")
                    }
                    val before = well.nextGoal?.hardFrom.orEmpty()
                    assertTrue(held.nextGoal?.hardFrom.orEmpty() >= before, name)
                }
            }
        }
    }

    /** No goal is offered before the gentle days are over: only the day from which it makes sense, never one that has passed. */
    @Test
    fun theNextGoalWaitsForTheGentleDays() {
        for (n in 1..BLOCK_DAYS) {
            val next = assertNotNull(page(after(n))?.nextGoal, "day $n")
            assertTrue(next.hardFrom.orEmpty() > pages.around(n), "day $n")
        }
        assertEquals(NextGoalOffer(null), page("the day after the block").nextGoal)
        assertEquals(NextGoalOffer(null), page("a race that was not started").nextGoal)
        for ((name, c) in cases) {
            val p = assertNotNull(page(c), name)
            if (p.recoveryCard == RecoveryCard.TOMORROW || p.recoveryCard == RecoveryCard.REST) assertNull(p.nextGoal, name)
            if (p.block?.done == false) assertNotNull(p.nextGoal?.hardFrom, name)
        }
        for (severity in PainSeverity.entries) {
            for (n in BLOCK_DAYS..BLOCK_DAYS + 3) {
                val p = assertNotNull(page(after(n, sore(severity, BLOCK_DAYS))))
                val from = p.nextGoal?.hardFrom ?: continue
                assertTrue(from > pages.around(n), "$severity on day $n")
            }
        }
    }

    /** The day never offers more than Today does, and Today offers nothing hard while the block lasts. */
    @Test
    fun theDayIsTodays() {
        for ((name, c) in cases + (1..BLOCK_DAYS).associate { "day $it" to after(it) }) {
            val advice = page(c)?.block?.today ?: continue
            val answer = pages.read(c).report().answer
            val run = answer.session?.session
            if (advice.kind != Kind.EASY) {
                assertTrue(answer.kind == TodayAnswerKind.REST || answer.kind == TodayAnswerKind.NONE, "$name: ${answer.kind}")
            } else if (run != null) {
                assertTrue(run.type == WorkoutType.EASY || run.type == WorkoutType.RECOVERY, name)
                assertTrue(advice.maxMinutes * 60.0 <= assertNotNull(run.targetDurationSec) + 60, name)
            }
        }
    }

    /** A wrong tap can be taken back: the page asks again, and on race day the race is on again. */
    @Test
    fun theOutcomeCanBeTakenBack() {
        assertEquals(OutcomeCorrection.CHANGE, page("after a finish").correction)
        assertEquals(OutcomeCorrection.CHANGE, page("a race that was not started").correction)
        assertNull(page("after the race, not asked yet").correction)
        val c = RacePageCases.Case(pages.race, racePlan = finished.copy(outcome = null, startedAt = "${pages.race}T09:30:00Z"))
        val back = pages.read(c).raceWeek(c.entries)
        assertEquals(RacePage.Kind.AHEAD, back.state.kind)
        assertEquals(true, back.ahead?.started, "the race clock goes on from the same start")
        val read = RacePassedPage(pages.race, null, RaceOutcome.FINISHED, false, null, RecoveryCard.BLOCK, null, true)
        assertEquals(OutcomeCorrection.NOT_FINISHED, OutcomeCorrection.of(read))
    }

    /** The page never says what was answered (ADR 0011). */
    @Test
    fun thePageNamesNoAnswer() {
        for (name in cases.keys) {
            val text = pages.json.encodeToString(AfterRacePage.serializer(), page(name)).lowercase()
            for (word in listOf("fever", "systemic", "above_neck", "cardiac", "knee", "pain")) assertFalse(word in text, "$name: $word")
        }
    }

    private fun AfterRaceBlock.minutesUntil(date: String): List<Int> = days.filter { it.date <= date }.map { it.maxMinutes ?: 0 }

    private companion object {
        /** The gentle days after the fixture's race. */
        const val BLOCK_DAYS = 14
    }
}
