package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.makeSession
import org.stride.core.science.model.PlanHold
import org.stride.core.science.model.PlanHoldCause
import org.stride.core.science.model.PlanHoldKind
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.PlanDayRecord
import org.stride.core.science.plan.holdOn
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.science.plan.planDayDate
import org.stride.core.science.vdot.VdotTimeTrial
import org.stride.core.shared.race.VdotUserInputs
import org.stride.core.shared.today.CheckInAnswer
import org.stride.core.shared.today.CheckInAnswers
import org.stride.core.shared.today.IllnessAnswers
import org.stride.core.shared.today.over

/** What the plan form shows before a plan is made (IOS-128): the same plan that is saved, and nothing during a stop. */
class PlanFormTest {
    private val none = CheckInAnswers()
    private val race = PlanFixtures.requests.toMap().getValue("10K race with a goal time")
    private val soon = race.copy(raceDate = "2026-12-20")

    private fun ill(kind: IllnessKind) = none.ill(kind, PlanFixtures.TODAY, at = 0)

    private fun sore(severity: PainSeverity, note: String? = null) =
        none.sore(PainReport(PainArea.KNEE, severity, changesStride = true, note = note), PlanFixtures.TODAY, emptyList()).answers

    private fun form(request: PlanFormRequest = race, kept: CheckInAnswers = none) = PlanForm(request, PlanFixtures.context(), kept)

    private fun predictions(timeSec: Double) = AdaptRows(
        vdotInputs = VdotUserInputs(timeTrials = listOf(VdotTimeTrial("t", "2026-12-06", 5_000.0, timeSec)))
    ).formPredictions(PlanFixtures.TODAY, TimeZone.UTC)

    @Test
    fun theLengthIsWholeWeeksThatEndOnRaceDay() {
        fun length(date: String?, weeks: Int = 8) = PlanBuilder.formLength(
            PlanFormRequest(kind = if (date == null) PlanKind.BUILD else PlanKind.RACE, raceDate = date, weeks = weeks),
            PlanFixtures.TODAY
        )
        assertEquals(PlanFormLength(1, "2026-12-14"), length("2026-12-20"))
        assertEquals(PlanFormLength(12, "2026-12-14"), length("2027-03-07"))
        assertEquals(PlanFormLength(12, "2026-12-17"), length("2027-03-10"))
        assertEquals(PlanFormLength(24, "2027-07-19"), length("2028-01-02"))
        assertEquals(PlanFormLength(6, "2026-12-14"), length(null, weeks = 6))
    }

    @Test
    fun thePreviewIsThePlanThatIsSaved() {
        val answers = mapOf("no answer" to none, "sore" to sore(PainSeverity.MODERATE), "ill" to ill(IllnessKind.SYSTEMIC))
        for ((answer, kept) in answers) {
            for ((request, asked) in PlanFixtures.requests) {
                val name = "$request, $answer"
                val built = assertIs<PlanBuildOutcome.Built>(form(asked, kept).build(), name)
                val preview = assertNotNull(form(asked, kept).preview(imperial = false, predictions = null), name)
                assertTrue(preview.fits, name)
                // The saved plan as the Season view draws it under the same answer.
                val hold = kept.state(PlanFixtures.TODAY)
                val shown = hold.over(built.plan, null, PlanFixtures.TODAY)
                assertEquals(PlanSeason.build(shown, hold, null, PlanFixtures.TODAY, false, built.safety), preview.season, name)
                assertEquals(built.plan.weeks.map { it.weekNumber }, preview.season?.bars?.map { it.weekNumber }, name)
                val length = PlanBuilder.formLength(asked, PlanFixtures.TODAY)
                assertEquals(length, PlanFormLength(built.plan.weeks.size, built.plan.startDate), name)
                if (kept == none) assertEquals(emptyList(), preview.lightDays, name)
            }
        }
    }

    /** A deleted plan eases no day of the new one (Android's PlanRepository.create): a sore knee alone does. */
    @Test
    fun theRestDaysOfADeletedPlanDoNotCarryOver() {
        val sore = sore(PainSeverity.MODERATE)
        val context = PlanFixtures.context()
        val healthy = assertIs<PlanBuildOutcome.Built>(form().build()).plan
        val alone = assertIs<PlanBuildOutcome.Built>(form(kept = sore).build()).plan
        val weeks = healthy.weeks.map { w -> w.copy(days = w.days.map { it.copy(sessions = emptyList()) }) }
        val rested = healthy.copy(id = "old", weeks = weeks)

        val afterDeleted = PlanForm(race, context, sore, deleted = rested)
        assertEquals(alone, assertIs<PlanBuildOutcome.Built>(afterDeleted.build()).plan)
        val preview = assertNotNull(afterDeleted.preview(false, null))
        assertEquals(form(kept = sore).preview(false, null), preview)
        assertTrue(preview.lightDays.isNotEmpty(), "the knee's own limits stay")
        // A saved plan it replaces does keep its rest days.
        val replaced = PlanForm(race, context, sore, before = rested).build()
        assertTrue((replaced as? PlanBuildOutcome.Built)?.plan?.weeks != alone.weeks)
    }

    private fun TrainingPlan.byDate() = weeks.flatMap { w -> w.days.map { planDayDate(this, w, it) to it.sessions } }.toMap()

    /** This plan with 25 easy minutes on every day, or what [stages] leaves of them. */
    private fun TrainingPlan.withEasyDays(stages: List<PlanHold> = emptyList()) = copy(
        id = "old",
        holds = stages.ifEmpty { null },
        weeks = weeks.map { w ->
            w.copy(
                days = w.days.map { d ->
                    val date = planDayDate(this, w, d)
                    val stage = holdOn(stages, date)
                    val minutes = if (stage?.kind == PlanHoldKind.REST) 0.0 else 25.0 * (stage?.share ?: 1.0)
                    val type = if (minutes == 0.0) WorkoutType.REST else WorkoutType.EASY
                    d.copy(sessions = listOf(makeSession(type, minutes, 3.5, date = date)))
                }
            )
        }
    )

    /** The twin of Android's HeldDaysRebuildTest: also when the old one already had the pain's stages in it. */
    @Test
    fun aNewPlanGivesAHeldDayNoMoreThanTheOldOne() {
        val sore = sore(PainSeverity.SEVERE)
        val healthy = assertIs<PlanBuildOutcome.Built>(form().build()).plan
        val stages = assertNotNull(sore.state(PlanFixtures.TODAY).pain).stages
        val until = stages.maxOf { it.to }
        assertTrue(until > healthy.startDate)
        fun worse(before: TrainingPlan, now: TrainingPlan): List<String> {
            fun minutes(plan: TrainingPlan, day: String) = plan.byDate()[day].orEmpty().sumOf { it.targetDurationSec ?: 0.0 } / 60
            return now.byDate().filter { (day, sessions) ->
                day <= until && (sessions.any(::isPlannedQuality) || minutes(now, day) > minutes(before, day) + 0.01)
            }.keys.toList()
        }
        assertTrue(worse(healthy.withEasyDays(), healthy).isNotEmpty(), "without an answer it does")
        for (before in listOf(healthy.withEasyDays(), healthy.withEasyDays(stages))) {
            val form = PlanForm(race, PlanFixtures.context(), sore, before = before)
            val built = assertIs<PlanBuildOutcome.Built>(form.build())
            assertEquals(emptyList(), worse(before, built.plan), "the old plan had the stages: ${before.holds != null}")
            assertNull(built.plan.holds)
        }
    }

    /** Time off belongs to the plan it was taken in: the new one runs on those days. */
    @Test
    fun theTimeOffOfTheOldPlanIsNotTakenOver() {
        val sore = sore(PainSeverity.MODERATE)
        val old = assertIs<PlanBuildOutcome.Built>(form().build()).plan.copy(id = "old")
        val away = PlanHold("2027-01-18", "2027-01-24", PlanHoldKind.REST, cause = PlanHoldCause.TIME_OFF)
        fun after(before: TrainingPlan) =
            assertIs<PlanBuildOutcome.Built>(PlanForm(race, PlanFixtures.context(), sore, before = before).build()).plan
        assertEquals(after(old), after(old.copy(holds = listOf(away))))
    }

    /** No plan, pace or goal time is talked about while training is stopped. */
    @Test
    fun aStopShowsNothing() {
        val stops = listOf(ill(IllnessKind.CARDIAC), sore(PainSeverity.MODERATE, note = "chest pain when I run"))
        for (kept in stops) {
            assertTrue(kept.state(PlanFixtures.TODAY).stopped)
            assertNull(form(kept = kept).preview(imperial = false, predictions(1_500.0)))
        }
        val unreadable = CheckInAnswers.read("{")
        assertNull(form(kept = unreadable).preview(imperial = false, predictions = null))
    }

    @Test
    fun theGoalTimeIsJudgedInTheWordsOfTheRacePage() {
        fun goal(sec: Double?, kept: CheckInAnswers = none, request: PlanFormRequest = race) =
            assertNotNull(form(request.copy(goalTimeSec = sec), kept).preview(imperial = false, predictions(1_350.0))).goal
        assertEquals("Within reach", goal(3_000.0)?.ratingText)
        assertEquals("Too fast for now", goal(1_900.0)?.ratingText)
        assertNull(goal(null))
        val unknown = assertNotNull(form().preview(imperial = false, predictions = null))
        assertEquals("Not rated yet", unknown.goal?.ratingText)
        // A race that a check-in holds has no target.
        val fever = ill(IllnessKind.SYSTEMIC)
        assertNotNull(goal(3_000.0, fever))
        assertNull(goal(3_000.0, sore(PainSeverity.SEVERE), soon))
    }

    /** The days that stay light are told before the plan is made, and each is one the shown plan really has. */
    @Test
    fun theDaysAnAnswerKeepsLightAreTold() {
        // A week of fever, answered again on the day before the plan starts: its easy days reach the first long run.
        val eve = "2026-12-13"
        val fever = IllnessAnswers(CheckInAnswer(IllnessKind.SYSTEMIC, answeredOn = eve, since = "2026-12-05"))
        val forms = listOf(
            PlanForm(race, PlanFixtures.context().copy(today = eve), CheckInAnswers(fever)),
            form(kept = sore(PainSeverity.MODERATE)),
            form(kept = sore(PainSeverity.SEVERE))
        )
        forms.forEachIndexed { i, form ->
            val preview = assertNotNull(form.preview(imperial = false, predictions = null))
            assertTrue(preview.lightDays.isNotEmpty(), "form $i")
            assertEquals(preview.lightDays.sortedBy { it.date }, preview.lightDays)
            assertTrue(preview.lightDays.all { it.before != it.after }, "${preview.lightDays}")
            assertTrue(preview.lightDays.none { "fever" in "$it" || "pain" in "$it" || "knee" in "$it" })
        }
    }

    @Test
    fun aRefusedSwitchSaysWhyAndLeavesNormalLongRuns() {
        val marathon = PlanFixtures.requests.toMap().getValue("marathon over 24 weeks with a goal time")
        val asked = marathon.copy(preferences = PlanPreferences(extraLongRuns = true))
        val preview = assertNotNull(form(asked).preview(imperial = false, predictions = null))
        val switch = assertNotNull(preview.longRuns)
        assertFalse(switch.available)
        assertFalse(switch.on)
        assertTrue(switch.detail.isNotBlank())
        assertEquals(assertNotNull(form(marathon).preview(false, null)).season, preview.season)
        assertNull(assertNotNull(form().preview(false, null)).longRuns, "no marathon")

        val ready = LongerLongRuns.marathon.copy(preferences = PlanPreferences(extraLongRuns = true))
        val on = assertNotNull(PlanForm(ready, LongerLongRuns.context(70.0), none).preview(imperial = false, predictions = null))
        assertTrue(assertNotNull(on.longRuns).on)
    }

    /** Four weeks of 70 km up to today, Sunday 13 December, without the runs on [off] and with one on each of [also]. */
    private fun ran(off: Set<String> = emptySet(), also: List<String> = emptyList()): PlanBuildContext {
        val context = LongerLongRuns.context(70.0)
        val runs = context.activities.filterNot { it.localDate in off } +
            also.map { PlanActivityRow(it, it, "RUN", 14_000.0, 4_667.0) }
        return context.copy(activities = runs.sortedBy { it.localDate })
    }

    /** The last day the plan leaves out longer long runs (#1219); the form and the saved plan must agree on them. */
    private fun waitsUntil(context: PlanBuildContext, log: PlanDayLog = PlanDayLog(), asks: Boolean? = true): String? {
        val request = LongerLongRuns.marathon.copy(preferences = PlanPreferences(extraLongRuns = asks))
        val form = PlanForm(request, context, none, log = log)
        val plan = assertIs<PlanBuildOutcome.Built>(form.build()).plan
        val switch = assertNotNull(assertNotNull(form.preview(imperial = false, predictions = null)).longRuns)
        assertEquals(plan.weeks.any { it.extraLongRun == true }, switch.on)
        return plan.longRunsNotUntil
    }

    @Test
    fun longerLongRunsWaitAfterFiveDaysWithoutARun() {
        assertNull(waitsUntil(ran()))
        // Off from the 7th to the 11th: 14 days from the last of them.
        val off = setOf("2026-12-08", "2026-12-10", "2026-12-11")
        assertEquals("2026-12-25", waitsUntil(ran(off, also = listOf("2026-12-12"))))
    }

    @Test
    fun longerLongRunsWaitAfterTwoPlannedRunsThatDidNotHappen() {
        val context = ran(off = setOf("2026-12-10"))
        assertNull(waitsUntil(context), "two days off alone are no break")
        val missed = PlanDayLog(days = listOf("2026-12-09", "2026-12-10").map { PlanDayRecord(it, missed = 1, open = 0) })
        assertEquals("2026-12-24", waitsUntil(context, missed))
        assertNull(waitsUntil(context, missed, asks = null), "a plan with normal long runs waits for nothing")
        val one = PlanDayLog(days = missed.days.take(1))
        assertNull(waitsUntil(context, one), "one missed run is no break")
        assertNull(waitsUntil(ran(), missed), "a run on the second day ends it")
    }

    @Test
    fun aRequestThatCannotBeAPlanSaysWhy() {
        val early = assertNotNull(form(race.copy(raceDate = "2026-12-13")).preview(imperial = false, predictions = null))
        assertFalse(early.fits)
        assertNull(early.season)
        assertEquals(listOf("Pick a race date on or after 2026-12-20, so the plan has at least one full week."), early.refusals)
        val custom = race.copy(distance = RaceDistance.CUSTOM, customDistanceM = null)
        assertEquals(listOf("A custom race is between 1 and 100 km."), form(custom).preview(false, null)?.refusals)
    }
}
