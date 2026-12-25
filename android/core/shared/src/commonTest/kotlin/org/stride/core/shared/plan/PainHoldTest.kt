package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.makeSession
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanHoldKind
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainLevel
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.PlanEditOptions
import org.stride.core.science.plan.holdOn
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.science.plan.painCheckIn
import org.stride.core.science.plan.painHolds
import org.stride.core.science.plan.painLevel
import org.stride.core.science.plan.planDayDate
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.coach.Samples
import org.stride.core.shared.today.CheckInAnswer
import org.stride.core.shared.today.PainRedFlag
import org.stride.core.shared.today.checkInHold
import org.stride.core.shared.today.painWords
import org.stride.core.shared.today.redFlag

/** A pain answer that is not saved into the plan: the shown plan follows the engine's stages, and red flags fall in two groups. */
class PainHoldTest {
    private val plan = Samples.danielsPlan

    private fun TrainingPlan.byDate() = weeks.flatMap { w -> w.days.map { planDayDate(this, w, it) to it.sessions } }.toMap()

    private fun List<WorkoutSuggestion>.minutes() = sumOf { it.targetDurationSec ?: 0.0 }

    private val hard = plan.byDate().entries.first { it.value.any(::isPlannedQuality) }.key

    private fun held(
        level: PainLevel,
        answered: String,
        today: String,
        ill: IllnessKind = IllnessKind.NONE,
        progress: PlanProgress? = null
    ): HeldPlan {
        val hold = checkInHold(CheckInAnswer(ill, answered, answered).takeIf { ill != IllnessKind.NONE }, today)
        return heldPlan(plan, progress, hold, stopped = false, today = today)
            .withPain(plan, painHolds(level, answered), eased = null, progress = progress, today = today)
    }

    @Test
    fun everyStageHoldsItsDaysAndTheRestIsAsSaved() {
        for (level in listOf(PainLevel.EASE, PainLevel.DEFER, PainLevel.STOP)) {
            val stages = painHolds(level, hard)
            for (today in listOf(hard, DateKeys.addDays(hard, 1), stages.last().to)) {
                val now = held(level, hard, today).plan.byDate()
                for ((date, planned) in plan.byDate()) {
                    val shown = now.getValue(date)
                    val stage = holdOn(stages, date).takeIf { date >= today }
                    val case = "$level, $today: $date"
                    when {
                        stage == null -> assertEquals(planned, shown, case)

                        stage.kind == PlanHoldKind.REST -> assertTrue(shown.all { it.type == WorkoutType.REST }, case)

                        else -> {
                            assertFalse(shown.any(::isPlannedQuality), case)
                            // Whole minutes: rounding may not add more than one per session.
                            assertTrue(shown.minutes() <= planned.minutes() * (stage.share ?: 1.0) + 60 * shown.size, case)
                        }
                    }
                }
            }
            assertEquals(plan, held(level, hard, DateKeys.addDays(stages.last().to, 1)).plan, "$level: the engine's stages are over")
        }
    }

    @Test
    fun theMoreCarefulOfPainAndIllnessIsLeft() {
        fun PainLevel.with(ill: IllnessKind) = held(this, hard, hard, ill).plan.byDate()
        for (level in listOf(PainLevel.EASE, PainLevel.DEFER, PainLevel.STOP)) {
            for (ill in listOf(IllnessKind.ABOVE_NECK, IllnessKind.SYSTEMIC)) {
                val both = level.with(ill)
                for (one in listOf(level.with(IllnessKind.NONE), PainLevel.CLEAR.with(ill))) {
                    for ((date, sessions) in one) {
                        val case = "$level and $ill on $date"
                        assertTrue(both.getValue(date).minutes() <= sessions.minutes(), case)
                        assertTrue(both.getValue(date).count(::isPlannedQuality) <= sessions.count(::isPlannedQuality), case)
                    }
                }
            }
        }
    }

    /** Pain takes a share of each run, so it has no longest run to name: not in the plan, its calendar or its advice. */
    @Test
    fun noPainDayNamesAMinuteLimit() {
        for (level in listOf(PainLevel.EASE, PainLevel.DEFER, PainLevel.STOP)) {
            for ((date, day) in held(level, hard, hard).days) {
                assertNull(day.maxMin, "$level on $date")
                for ((i, s) in day.now.withIndex()) {
                    assertNull(day.cutFrom(i), "$level on $date")
                    if (s != day.planned[i]) assertFalse(MINUTES.containsMatchIn(s.rationale), "$level on $date: ${s.rationale}")
                }
            }
            for (stage in painHolds(level, hard)) {
                for (now in listOf(true, false)) assertFalse(MINUTES.containsMatchIn(stage.painWords(now)), stage.painWords(now))
            }
        }
        for (severity in PainSeverity.entries) {
            for (stride in listOf(true, false)) {
                val said = PlanEditor.painWithoutPlan(PainReport(PainArea.KNEE, severity, stride), hard).messages
                assertTrue(said.none(MINUTES::containsMatchIn), "$severity: $said")
            }
        }
    }

    /** Pain shortens an illness's capped run further: its minutes would be the wrong ones then. */
    @Test
    fun aDayPainShortenedFurtherNamesNoMinutesEither() {
        val both = held(PainLevel.EASE, hard, hard, IllnessKind.ABOVE_NECK)
        val day = both.days.getValue(hard)
        assertNull(day.maxMin)
        assertTrue(day.now.minutes() < 45 * 60)
        assertTrue(day.now.none { MINUTES.containsMatchIn(it.rationale) }, "${day.now.map { it.rationale }}")
    }

    /** Every day from [from] on is a session of [type] of [minutes]; the days after [DAYS_CHANGED] stay as they are. */
    private fun planOf(type: WorkoutType, minutes: Double, from: String): TrainingPlan {
        val last = DateKeys.addDays(from, DAYS_CHANGED)
        return plan.copy(
            weeks = plan.weeks.map { w ->
                w.copy(
                    days = w.days.map { d ->
                        val date = planDayDate(plan, w, d)
                        val s = makeSession(type, minutes, THRESHOLD_MPS, date = date)
                        if (date in from..last) d.copy(sessions = listOf(s)) else d
                    }
                )
            }
        )
    }

    private fun TrainingPlan.eased(report: PainReport, on: String): TrainingPlan =
        assertNotNull(painCheckIn(this, null, report, PlanEditOptions(on, AthleteProfile(), emptyList())).plan)

    /** What the plan shows on [today] before the eased plan is saved is never less than what it shows once it is. */
    private fun assertNeverLonger(saved: TrainingPlan, report: PainReport, answered: String, illness: CheckInAnswer, case: String) {
        val stages = painHolds(painLevel(report, answered).level, answered)
        val eased = saved.eased(report, answered)
        for (n in 0..HELD_DAYS) {
            val today = DateKeys.addDays(illness.answeredOn, n)
            val hold = checkInHold(illness, today) ?: continue
            val before = heldPlan(saved, null, hold, stopped = false, today = today)
                .withPain(saved, stages, eased, progress = null, today = today)
            val after = heldPlan(eased, null, hold, stopped = false, today = today)
            val limits = generateSequence(today) { DateKeys.addDays(it, 1) }.takeWhile { it <= assertNotNull(hold.until) }
                .associateWith { day -> 45.0 * (holdOn(stages, day)?.share ?: 1.0) * 60 }
            for ((date, sessions) in after.plan.byDate().filterKeys { it >= today }) {
                val shown = before.plan.byDate().getValue(date).minutes()
                assertTrue(sessions.minutes() <= shown, "$case, seen $today: $date is ${sessions.minutes()} s, was $shown s")
                val most = limits[date] ?: continue
                assertTrue(shown <= most, "$case, seen $today: $date is $shown s before saving, at most $most")
            }
        }
    }

    private fun assertRaceHeld(held: HeldPlan, race: String, why: String) {
        val planned = plan.byDate().getValue(race).first { it.type == WorkoutType.RACE }
        val s = held.plan.byDate().getValue(race).first { it.type == WorkoutType.RACE }
        assertTrue(s.steps == null && s.targetPaceSecPerKm == null && s.targetDurationSec == null, why)
        assertEquals(planned.targetDistanceM, s.targetDistanceM, "$why: it stays in the plan")
        assertFalse("pain" in "${s.title} ${s.description} ${s.rationale}", why)
        assertTrue(held.days.getValue(race).race, "$why: nothing to send to a watch")
    }

    /** Rest or easy running: a race on any day of the stages has no targets before the eased plan is saved either. */
    @Test
    fun aRaceInsideTheStagesOfAnUnsavedAnswerIsHeld() {
        val race = plan.byDate().entries.last { d -> d.value.any { it.type == WorkoutType.RACE } }.key
        for (level in listOf(PainLevel.EASE, PainLevel.DEFER, PainLevel.STOP)) {
            val days = painHolds(level, race).let { DateKeys.daysBetween(race, it.last().to) }
            for (before in 0..days) {
                for (ill in listOf(IllnessKind.NONE, IllnessKind.ABOVE_NECK)) {
                    val answered = DateKeys.addDays(race, -before)
                    assertRaceHeld(held(level, answered, answered, ill), race, "$level, $before days before, $ill")
                    assertRaceHeld(held(level, answered, race, ill), race, "$level, $before days before, $ill, on the day")
                }
            }
        }
    }

    /** Saving the eased plan leaves the race in it as it was: a race on any day of the stages is held all the same. */
    @Test
    fun aRaceInsideTheStagesOfASavedPlanIsHeld() {
        val race = plan.byDate().entries.last { d -> d.value.any { it.type == WorkoutType.RACE } }.key
        for (level in listOf(PainLevel.EASE, PainLevel.DEFER, PainLevel.STOP)) {
            val days = painHolds(level, race).let { DateKeys.daysBetween(race, it.last().to) }
            for (before in 0..days + 1) {
                val stages = painHolds(level, DateKeys.addDays(race, -before))
                for (unnamed in listOf(null, true)) {
                    val saved = plan.copy(holds = stages.map { it.copy(unnamed = unnamed) })
                    val case = "$level, answered $before days before, unnamed $unnamed"
                    val held = heldPlan(saved, null, null, stopped = false, today = race).withRacesHeld(saved, null, race)
                    if (before <= days) assertRaceHeld(held, race, case) else assertEquals(HeldPlan(saved), held, case)
                }
            }
        }
    }

    /** A head cold and a fever, each answered on every one of [offsets] days after [FROM]. */
    private fun illnessesOn(vararg offsets: Int): List<CheckInAnswer> =
        listOf(IllnessKind.ABOVE_NECK, IllnessKind.SYSTEMIC).flatMap { ill ->
            offsets.map { DateKeys.addDays(FROM, it) }.map { CheckInAnswer(ill, it, it) }
        }

    /** Saving the eased plan never makes a run longer: every kind of session, both illnesses, every stage of every pain level. */
    @Test
    fun savingTheEasedPlanNeverMakesARunLonger() {
        val types = WorkoutType.entries - WorkoutType.RACE
        val reports = listOf(PainSeverity.MILD, PainSeverity.MODERATE, PainSeverity.SEVERE).map { PainReport(PainArea.KNEE, it, false) }
        for (type in types) {
            for (minutes in listOf(35.0, 50.0, 97.0)) {
                val saved = planOf(type, minutes, FROM)
                for (report in reports) {
                    for (illness in illnessesOn(0, 2, 5, 8, 13)) {
                        val case = "$type of $minutes min, ${report.severity}, ${illness.symptom} on ${illness.answeredOn}"
                        assertNeverLonger(saved, report, FROM, illness, case)
                    }
                }
            }
        }
    }

    /** A second answer on a plan an earlier one already eased: what is off is not taken off again, before or after saving. */
    @Test
    fun aSecondAnswerIsCountedOnceToo() {
        val saved = planOf(WorkoutType.LONG, 97.0, FROM)
        val levels = listOf(PainSeverity.MILD, PainSeverity.MODERATE, PainSeverity.SEVERE).map { PainReport(PainArea.KNEE, it, false) }
        for (first in levels) {
            for (second in levels) {
                for (illness in illnessesOn(1, 4, 8)) {
                    val case = "${first.severity}, then ${second.severity} and ${illness.symptom} on ${illness.answeredOn}"
                    assertNeverLonger(saved.eased(first, FROM), second, illness.answeredOn, illness, case)
                }
            }
        }
    }

    @Test
    fun aRunThatIsDoneStays() {
        val entry = PlanProgressEntry(
            key = "$hard.0",
            date = hard,
            index = 0,
            status = PlanSessionStatus.COMPLETED,
            source = PlanProgressSource.MATCHER
        )
        val progress = PlanProgress(planId = plan.id, updatedAt = "2026-01-01T00:00:00Z", entries = listOf(entry))
        assertEquals(plan.byDate()[hard], held(PainLevel.STOP, hard, hard, progress = progress).plan.byDate()[hard])
    }

    @Test
    fun theCalendarSaysWhatIsLeftAndNeverWhy() {
        fun ics(held: HeldPlan) =
            assertNotNull(PlanCalendar.heldIcs(held, "UTC", "2026-11-01T07:00:00Z", imperial = false)).replace("\r\n ", "")
        val words = Regex("(?i)\\b(pain|hurts?|knee|sore|injur\\w*)\\b")
        for (level in listOf(PainLevel.EASE, PainLevel.DEFER, PainLevel.STOP)) {
            val text = ics(held(level, hard, hard))
            assertNull(words.find(text), "$level: ${words.find(text)?.value}")
            val event = assertNotNull(text.split("BEGIN:VEVENT").firstOrNull { "DTSTART;VALUE=DATE:${hard.replace("-", "")}" in it })
            assertTrue("Planned: " in event, event)
            assertTrue((if (level == PainLevel.EASE) "CATEGORIES:easy" else "CATEGORIES:rest") in event, event)
        }
        // Once confirmed the saved plan says why, for the runner; the calendar still does not.
        val stages = painHolds(PainLevel.STOP, hard)
        val saved = plan.copy(
            holds = stages,
            weeks = plan.weeks.map { w ->
                w.copy(
                    days = w.days.map { d ->
                        val on = holdOn(stages, planDayDate(plan, w, d)) != null
                        if (on) d.copy(sessions = d.sessions.map { it.copy(rationale = "Easy while you come back from pain.") }) else d
                    }
                )
            }
        )
        assertNull(words.find(ics(HeldPlan(saved))))
    }

    @Test
    fun onlySeverePainAloneIsNotTheHeart() {
        fun flag(note: String?) = PainReport(PainArea.OTHER, PainSeverity.MILD, changesStride = false, note = note).redFlag()
        val heart = listOf(
            "chest pain when I run", "my chest feels tight", "short of breath", "I can't breathe", "dizzy since yesterday",
            "light-headed", "I fainted", "I passed out", "blacked out", "palpitations", "my heart was racing at night",
            "irregular heartbeat", "breathless at rest", "I collapsed after the race", "lost consciousness",
            "severe pain in my chest", "severe chest pain", "severe pain and dizzy"
        )
        for (note in heart) assertEquals(PainRedFlag.CARDIAC, flag(note), note)
        for (note in listOf("severe pain", "Severe pains in the knee", "it was a severe  pain")) {
            assertEquals(PainRedFlag.OTHER, flag(note), note)
        }
        for (note in listOf(null, "", "sore since Tuesday", "swollen")) assertNull(flag(note), note)
    }

    private companion object {
        /** The plan's second Monday. */
        const val FROM = "2026-11-16"
        const val THRESHOLD_MPS = 3.6
        const val DAYS_CHANGED = 16

        /** Longer than any illness here holds. */
        const val HELD_DAYS = 4
        val MINUTES = Regex("(?i)\\b(?:minutes?|min)\\b")
    }
}
