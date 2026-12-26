package org.stride.core.shared.today

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.UnitSystem
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.science.plan.planDayDate
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.coach.Samples
import org.stride.core.shared.coach.buildPlanFactsInHold
import org.stride.core.shared.plan.PlanBuildOutcome
import org.stride.core.shared.plan.PlanBuilder
import org.stride.core.shared.plan.PlanFixtures
import org.stride.core.shared.plan.WatchWorkouts
import org.stride.core.shared.plan.easedOn

/** The check-in as iOS keeps it: text in, what it leaves of the plan out (#1134, #1135). */
class KeptCheckInTest {
    private val plan = Samples.danielsPlan

    private fun TrainingPlan.byDate(): Map<String, List<WorkoutSuggestion>> =
        weeks.flatMap { w -> w.days.map { planDayDate(this, w, it) to it.sessions } }.toMap()

    private val hard = plan.byDate().entries.first { it.value.any(::isPlannedQuality) }.key

    private fun kept(symptom: CheckInSymptom, day: String, today: String = day) =
        KeptCheckIn.of(KeptCheckIn.of(null, day).answered(symptom), today)

    @Test
    fun aCardiacAnswerStopsEveryPlanUntilCleared() {
        val later = DateKeys.addDays(hard, 90)
        for (today in listOf(hard, later)) {
            val stop = kept(CheckInSymptom.CARDIAC, hard, today)
            assertTrue(stop.stopped && stop.needsClearance)
            assertFalse(stop.canDelete)
            assertNull(stop.exported(plan, null))
            assertEquals(emptyList(), stop.watchWeek(plan, null))
            assertNull(buildPlanFactsInHold(plan, null, stop, UnitSystem.METRIC))
            val ahead = stop.shown(plan, null).byDate().filterKeys { it >= today }.values.flatten()
            assertTrue(ahead.all { it.type == WorkoutType.REST || it.type == WorkoutType.RACE })
        }
        // A milder answer never lifts it.
        val text = KeptCheckIn.of(null, hard).answered(CheckInSymptom.CARDIAC)
        for (milder in CheckInSymptom.entries) {
            assertTrue(KeptCheckIn.of(KeptCheckIn.of(text, later).answered(milder), later).stopped, "$milder")
        }
    }

    @Test
    fun aFeverRestsAndEasesEverySurface() {
        val rest = kept(CheckInSymptom.SYSTEMIC, hard)
        assertEquals(CheckInPhase.REST, rest.phase)
        assertTrue(rest.canDelete)
        assertTrue(rest.heldDays().isNotEmpty())
        assertTrue(rest.watchWeek(plan, null).none { it.date == hard })
        assertTrue(rest.shown(plan, null).byDate().getValue(hard).all { it.type == WorkoutType.REST })
        val facts = assertNotNull(buildPlanFactsInHold(plan, null, rest, UnitSystem.METRIC))
        assertEquals(emptyList(), facts.plan?.today)
        assertNull(facts.plan?.paces)
        val words = listOf("fever", "cold", "ill", "check-in", "symptom")
        assertEquals(emptyList(), words.filter { Regex("\\b$it\\b") in facts.toJson().lowercase() })

        val easy = kept(CheckInSymptom.SYSTEMIC, hard, DateKeys.addDays(assertNotNull(rest.hold?.restUntil), 1))
        assertEquals(CheckInPhase.EASY, easy.phase)
        assertEquals(listOf("E"), buildPlanFactsInHold(plan, null, easy, UnitSystem.METRIC)?.plan?.paces?.paces?.map { it.zone })
        val over = kept(CheckInSymptom.SYSTEMIC, hard, DateKeys.addDays(assertNotNull(rest.hold?.until), 1))
        assertNull(over.phase)
        assertEquals(plan, over.shown(plan, null))
    }

    @Test
    fun aHeadColdCountsThatDayOnly() {
        assertEquals(CheckInPhase.EASY, kept(CheckInSymptom.ABOVE_NECK, hard).phase)
        val next = kept(CheckInSymptom.ABOVE_NECK, hard, DateKeys.addDays(hard, 1))
        assertNull(next.phase)
        assertEquals(WatchWorkouts.week(plan, next.today), next.watchWeek(plan, null))
    }

    @Test
    fun aRaceOnAHeldDayIsNotSentToTheWatch() {
        val race = plan.byDate().entries.first { d -> d.value.any { it.type == WorkoutType.RACE } }.key
        assertTrue(WatchWorkouts.week(plan, race).any { it.date == race })
        assertTrue(kept(CheckInSymptom.SYSTEMIC, race).watchWeek(plan, null).none { it.date == race })
    }

    @Test
    fun textThatDoesNotReadStopsAndIsReplacedByTheNextAnswer() {
        for (text in listOf("", "not json", "{}", """{"symptom":"flu","answeredOn":"$hard","since":"$hard"}""")) {
            val lost = KeptCheckIn.of(text, hard)
            assertTrue(lost.unreadable && lost.stopped, text)
            assertEquals(IllnessKind.CARDIAC, lost.illness)
            assertNull(lost.exported(plan, null))
            assertNull(lost.answered(CheckInSymptom.NONE))
        }
        assertFalse(KeptCheckIn.of(null, hard).unreadable)
    }

    @Test
    fun aNewPlanGivesTheHeldDaysNothingHard() {
        val request = PlanFixtures.requests.toMap().getValue("10K race with a goal time")
        val built = PlanBuilder.build(request, PlanFixtures.context()) as PlanBuildOutcome.Built
        val day = built.plan.byDate().entries.first { it.value.any(::isPlannedQuality) }.key
        val held = kept(CheckInSymptom.SYSTEMIC, day).heldDays()
        val eased = built.easedOn(held, before = null, today = day) as PlanBuildOutcome.Built
        assertTrue(eased.validation.valid)
        assertTrue(eased.plan.byDate().getValue(day).none(::isPlannedQuality))
        assertEquals(built, built.easedOn(emptyList(), null, day))
    }

    @Test
    fun anAnswerCanBeTakenBackForTenMinutes() {
        assertTrue(KeptCheckIn.canTakeBack(1000, 1000))
        assertTrue(KeptCheckIn.canTakeBack(1000, 1599))
        assertFalse(KeptCheckIn.canTakeBack(1000, 1600))
        assertFalse(KeptCheckIn.canTakeBack(1000, 999))
    }
}
