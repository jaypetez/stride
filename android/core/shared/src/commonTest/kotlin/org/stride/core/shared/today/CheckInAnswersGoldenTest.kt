package org.stride.core.shared.today

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.model.AthleteProfile as AppProfile
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.hasHardWork
import org.stride.core.science.plan.planDayDate
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.demo.DemoDataGenerator
import org.stride.core.shared.golden.checkKotlinGolden
import org.stride.core.shared.metrics.PlanMatcher
import org.stride.core.shared.plan.AdaptPlan
import org.stride.core.shared.plan.AdaptRows
import org.stride.core.shared.plan.AdaptState
import org.stride.core.shared.plan.PlanAdapt
import org.stride.core.shared.plan.PlanBuildOutcome
import org.stride.core.shared.plan.PlanBuilder
import org.stride.core.shared.plan.PlanEditor
import org.stride.core.shared.plan.PlanFixtures
import org.stride.core.shared.plan.sources

/** One thing the runner or the clock does. */
@Serializable
internal data class CheckInStep(
    val today: String,
    @SerialName("do") val act: Act,
    val symptom: IllnessKind? = null,
    val report: PainReport? = null,
    /** How long after the last illness answer it is taken back. */
    val minutesLater: Int? = null,
    /** What the phone's file says instead, for one that is damaged. */
    val kept: KeptTexts? = null
) {
    @Serializable
    enum class Act {
        @SerialName("illness")
        ILLNESS,

        @SerialName("pain")
        PAIN,

        @SerialName("take_back")
        TAKE_BACK,

        @SerialName("cleared")
        CLEARED,

        @SerialName("delete_illness")
        DELETE_ILLNESS,

        @SerialName("delete_pain")
        DELETE_PAIN,

        /** The app is opened: days nothing can count any more go. */
        @SerialName("open")
        OPEN,

        @SerialName("damaged")
        DAMAGED
    }
}

/**
 * Writes and checks contracts/science-golden/check-in-answers.json (IOS-114): what is kept of the pain and illness check-ins,
 * what it means and what it leaves of a saved plan, step by step. The plan is the 10K one of plan-models.json on the same day,
 * with the demo season's runs. The iOS facade's `CheckInAnswersBridgeTests` replays it, and plan-models.json's pain cases
 * from the same `fixture`.
 */
class CheckInAnswersGoldenTest {
    private val json = Json {
        explicitNulls = false
        encodeDefaults = true
    }

    private val built = assertIs<PlanBuildOutcome.Built>(
        PlanBuilder.build(PlanFixtures.requests.toMap().getValue("10K race with a goal time"), PlanFixtures.context())
    )
    private val plan: TrainingPlan = built.plan
    private val stored = AdaptPlan(plan, built.context)

    private val rows: AdaptRows = run {
        val activities = DemoDataGenerator.generate(LocalDate.parse(DAY)).activities.map { it.activity }
        val matched = PlanMatcher(plan, activities, AppProfile(), LocalDate.parse(DAY), TimeZone.UTC)
            .match(emptyList(), emptyList(), now(DAY))
        AdaptRows(activities = activities, profile = AppProfile(), entries = matched.entries, overrides = matched.overrides)
    }

    private fun now(day: String) = "${day}T12:00:00Z"

    private fun inputs(day: String) = PlanAdapt.inputs(plan, rows.sources(plan, day, TimeZone.UTC), day, now(day))

    private fun day(n: Int) = DateKeys.addDays(DAY, n)

    private fun ill(n: Int, symptom: IllnessKind) = CheckInStep(day(n), CheckInStep.Act.ILLNESS, symptom = symptom)

    private fun sore(n: Int, severity: PainSeverity, note: String? = null, since: Int? = null) = CheckInStep(
        day(n),
        CheckInStep.Act.PAIN,
        report = PainReport(PainArea.KNEE, severity, changesStride = false, since = since?.let(::day), note = note)
    )

    private fun act(n: Int, act: CheckInStep.Act) = CheckInStep(day(n), act)

    private fun open(vararg days: Int) = days.map { act(it, CheckInStep.Act.OPEN) }

    private fun takeBack(n: Int, minutes: Int) = CheckInStep(day(n), CheckInStep.Act.TAKE_BACK, minutesLater = minutes)

    private fun damaged(n: Int, kept: KeptTexts) = CheckInStep(day(n), CheckInStep.Act.DAMAGED, kept = kept)

    private val scenarios: List<Pair<String, List<CheckInStep>>> = listOf(
        "a fever: rest, then easy days, then over" to listOf(ill(0, IllnessKind.SYSTEMIC)) + open(1, 2, 4, 5, 60),
        "a fever answered again two days later" to listOf(ill(0, IllnessKind.SYSTEMIC), ill(2, IllnessKind.SYSTEMIC)) + open(3, 4, 8),
        "a milder answer does not shorten a fever" to listOf(
            ill(0, IllnessKind.SYSTEMIC),
            ill(1, IllnessKind.NONE),
            ill(1, IllnessKind.ABOVE_NECK)
        ),
        "a head cold, then fine again" to listOf(ill(0, IllnessKind.ABOVE_NECK), ill(1, IllnessKind.NONE)),
        "a cardiac sign stops until a clinician clears it" to listOf(
            ill(0, IllnessKind.CARDIAC),
            ill(1, IllnessKind.NONE),
            act(1, CheckInStep.Act.DELETE_ILLNESS),
            act(30, CheckInStep.Act.OPEN),
            act(31, CheckInStep.Act.CLEARED)
        ),
        "an answer taken back after nine minutes" to listOf(
            ill(0, IllnessKind.ABOVE_NECK),
            ill(0, IllnessKind.CARDIAC),
            takeBack(0, 9)
        ),
        "an answer cannot be taken back after ten minutes" to listOf(ill(0, IllnessKind.CARDIAC), takeBack(0, 10)),
        "a deleted fever" to listOf(ill(0, IllnessKind.SYSTEMIC), act(1, CheckInStep.Act.DELETE_ILLNESS)),
        "mild pain: easy days, then over" to listOf(sore(0, PainSeverity.MILD)) + open(1, 3, 4),
        "moderate pain, answered later as mild" to listOf(sore(0, PainSeverity.MODERATE)) + open(2) + sore(3, PainSeverity.MILD),
        "severe pain: rest and the way back" to listOf(sore(0, PainSeverity.SEVERE)) + open(6, 7, 14, 15),
        "no pain any more: the days stay as dates" to listOf(sore(0, PainSeverity.MODERATE, since = -4), sore(2, PainSeverity.NONE)),
        "deleted pain" to listOf(sore(0, PainSeverity.MODERATE), act(1, CheckInStep.Act.DELETE_PAIN)),
        "a warning sign in the pain note stops until the next answer" to listOf(sore(0, PainSeverity.MILD, "severe pain at night")) +
            open(1, 40) + sore(41, PainSeverity.MILD),
        "a warning sign in the pain note, deleted" to listOf(
            sore(0, PainSeverity.MILD, "severe pain at night"),
            act(1, CheckInStep.Act.DELETE_PAIN)
        ),
        "a cardiac sign in the pain note stops until a clinician clears it" to listOf(
            sore(0, PainSeverity.MILD, "sharp chest pain on the stairs"),
            sore(1, PainSeverity.NONE),
            act(1, CheckInStep.Act.DELETE_ILLNESS),
            act(2, CheckInStep.Act.DELETE_PAIN),
            act(3, CheckInStep.Act.CLEARED)
        ),
        "no pain beside a cardiac sign lifts nothing" to listOf(
            sore(0, PainSeverity.MODERATE),
            sore(1, PainSeverity.NONE, "sharp chest pain on the stairs")
        ),
        "a fever and pain at once" to listOf(ill(0, IllnessKind.SYSTEMIC), sore(0, PainSeverity.MILD)) + open(1, 2, 4),
        "a head cold and worse pain, then the pain deleted" to listOf(
            sore(0, PainSeverity.MODERATE),
            ill(0, IllnessKind.ABOVE_NECK),
            act(1, CheckInStep.Act.DELETE_PAIN)
        ),
        "an illness answer that cannot be read stops until the next one" to listOf(
            damaged(0, KeptTexts(checkIn = CheckInTexts.UNREADABLE, sickDays = """[{"from":"2027-01-01","to":"2027-01-03"}]""")),
            act(30, CheckInStep.Act.DELETE_ILLNESS),
            ill(31, IllnessKind.NONE)
        ),
        "a pain answer that cannot be read stops until the next one" to listOf(
            damaged(0, KeptTexts(pain = """{"date":"yesterday"}""")),
            act(1, CheckInStep.Act.DELETE_PAIN),
            act(30, CheckInStep.Act.OPEN),
            sore(31, PainSeverity.NONE)
        ),
        "days that cannot be read are left out" to
            listOf(damaged(0, KeptTexts(sickDays = "[{]", painDays = """[{"from":"x","to":null}]""")))
    )

    private class Seen(val step: CheckInStep, val answers: CheckInAnswers, val state: CheckInHoldState, val shown: TrainingPlan)

    /** What is kept and shown after each of [steps]; every one starts from the texts, as an app that was closed does. */
    private fun play(steps: List<CheckInStep>): List<Seen> {
        var kept = KeptTexts()
        var before: KeptTexts? = null
        return steps.map { s ->
            val was = CheckInAnswers.of(kept)
            val answers = when (s.act) {
                CheckInStep.Act.ILLNESS -> was.ill(assertNotNull(s.symptom), s.today).also { if (it != was) before = kept }

                CheckInStep.Act.PAIN -> was.sore(assertNotNull(s.report), s.today)

                CheckInStep.Act.TAKE_BACK -> {
                    val last = before?.takeIf { takeBackLeftMs(0, assertNotNull(s.minutesLater) * 60_000L) != null }
                    last?.let { was.copy(illness = CheckInAnswers.of(it).illness) } ?: was
                }

                CheckInStep.Act.CLEARED -> was.cleared(s.today)

                CheckInStep.Act.DELETE_ILLNESS -> was.withoutIllness(s.today)

                CheckInStep.Act.DELETE_PAIN -> was.withoutPain()

                CheckInStep.Act.OPEN -> was.inReach(s.today)

                CheckInStep.Act.DAMAGED -> CheckInAnswers.of(assertNotNull(s.kept))
            }
            kept = answers.texts
            val inputs = inputs(s.today)
            val state = answers.state(s.today, stored, inputs)
            Seen(s, answers, state, state.shown(plan, inputs.progress, s.today))
        }
    }

    private fun sessions(p: TrainingPlan): Map<String, List<WorkoutSuggestion>> =
        p.weeks.flatMap { w -> w.days.map { planDayDate(p, w, it) to it.sessions } }.toMap()

    /** The days [shown] draws otherwise than the saved plan. */
    private fun changed(shown: TrainingPlan) = buildJsonArray {
        val saved = sessions(plan)
        sessions(shown).filter { (date, now) -> now != saved[date] }.forEach { (date, now) ->
            now.forEach { s ->
                add(
                    buildJsonObject {
                        put("date", date)
                        put("type", json.encodeToJsonElement(WorkoutType.serializer(), s.type))
                        put("title", s.title)
                        put("targetDurationSec", s.targetDurationSec)
                        put("rationale", s.rationale)
                    }
                )
            }
        }
    }

    private fun output(seen: Seen): JsonObject = buildJsonObject {
        put("kept", json.encodeToJsonElement(KeptTexts.serializer(), seen.answers.texts))
        put("summary", json.encodeToJsonElement(CheckInSummary.serializer(), CheckInSummary.of(seen.state)))
        put("withoutPlan", json.encodeToJsonElement(CheckInSummary.serializer(), CheckInSummary.of(seen.answers.state(seen.step.today))))
        put("changed", changed(seen.shown))
    }

    @Test
    fun checkInAnswersGolden() {
        checkKotlinGolden(
            "check-in-answers.json",
            buildJsonObject {
                put(
                    "meta",
                    buildJsonObject {
                        put("generator", "android/core/shared CheckInAnswersGoldenTest (Kotlin; no TypeScript twin)")
                        put("update", "./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true")
                        put(
                            "description",
                            "What is kept of the pain and illness check-ins after each step, what it means that day with the " +
                                "fixture's plan saved and without a plan, and the days that plan is drawn otherwise (IOS-114). Every " +
                                "date and answer is made up. The fixture is the plan and the stored rows of plan-models.json."
                        )
                    }
                )
                put(
                    "fixture",
                    buildJsonObject {
                        put("plan", json.encodeToJsonElement(TrainingPlan.serializer(), plan))
                        put("stateJson", json.encodeToString(AdaptState.serializer(), AdaptState(context = built.context)))
                        put("rows", json.encodeToJsonElement(AdaptRows.serializer(), rows))
                    }
                )
                put(
                    "cases",
                    JsonArray(
                        scenarios.map { (name, steps) ->
                            buildJsonObject {
                                put("name", name)
                                put("fn", "checkIns")
                                put(
                                    "input",
                                    buildJsonObject {
                                        put("steps", JsonArray(steps.map { json.encodeToJsonElement(CheckInStep.serializer(), it) }))
                                    }
                                )
                                put("output", JsonArray(play(steps).map(::output)))
                            }
                        }
                    )
                )
            }
        )
    }

    /** No answer, and none ended, taken back or deleted, gives a day more running than the saved plan, or anything hard. */
    @Test
    fun aCheckInNeverMakesADayHarderOrLonger() {
        val saved = sessions(plan)
        for ((name, steps) in scenarios) {
            for (seen in play(steps)) {
                for ((date, now) in sessions(seen.shown)) {
                    val planned = saved.getValue(date)
                    val case = "$name, ${seen.step.today}: $date"
                    assertEquals(planned.size, now.size, case)
                    planned.zip(now).filter { (was, s) -> was != s }.forEach { (was, s) ->
                        assertTrue(date >= seen.step.today, "$case: a past day changed")
                        assertFalse(hasHardWork(s) && s.type != WorkoutType.RACE, "$case: hard")
                        assertTrue((s.targetDurationSec ?: 0.0) <= (was.targetDurationSec ?: 0.0), "$case: longer")
                        assertTrue((s.targetDistanceM ?: 0.0) <= (was.targetDistanceM ?: 0.0), "$case: further")
                    }
                }
            }
        }
    }

    @Test
    fun aStopHoldsUntilWhatEndsIt() {
        for ((name, steps) in scenarios.filter { "stops until" in it.first }) {
            val seen = play(steps)
            for (s in seen.dropLast(1)) {
                val summary = CheckInSummary.of(s.state)
                assertTrue(s.state.stopped, "$name, ${s.step.today}")
                assertTrue(s.answers.state(s.step.today).stopped, "$name without a plan, ${s.step.today}")
                assertTrue(summary.advice?.runToday != true, "$name: ${summary.advice}")
                // Today's run can be done already, and what was run stays.
                val ahead = sessions(s.shown).filterKeys { it > s.step.today }.values.flatten()
                assertTrue(ahead.all { it.type == WorkoutType.REST || (it.type == WorkoutType.RACE && it.targetDurationSec == null) }, name)
            }
            assertFalse(seen.last().state.stopped, "$name: the end")
        }
        val byName = scenarios.toMap()
        assertTrue(play(byName.getValue("an answer cannot be taken back after ten minutes")).last().state.stopped)
        assertEquals(CheckInPhase.EASY, play(byName.getValue("an answer taken back after nine minutes")).last().state.hold?.phase)
    }

    /** What is said about pain never allows a run on a day an illness allows none. */
    @Test
    fun noAdviceToRunOnADayWithoutRunning() {
        val held = scenarios.flatMap { (_, steps) -> play(steps) }.map { CheckInSummary.of(it.state) }
            .filter { it.stopped || it.phase == CheckInPhase.REST || it.painPhase == CheckInPhase.REST }
        assertTrue(held.any { it.painPhase == CheckInPhase.EASY }, "a day with both")
        for (summary in held) assertTrue(summary.advice?.runToday != true, "$summary")
    }

    @Test
    fun theNoteIsNeverKept() {
        val noted = scenarios.flatMap { (_, steps) -> steps.zip(play(steps)) }.filter { it.first.report?.note != null }
        assertTrue(noted.size > 3)
        for ((step, seen) in noted) {
            val kept = json.encodeToString(KeptTexts.serializer(), seen.answers.texts)
            for (word in listOf("note", "night", "stairs", "chest", "sharp")) {
                assertFalse(word in kept, "${step.report}: $kept")
            }
        }
    }

    /** Days that hurt or were ill are dates alone, and go once they are 56 days old. */
    @Test
    fun oldDaysAreKeptForEightWeeksAtMost() {
        val then = CheckInAnswers()
            .ill(IllnessKind.SYSTEMIC, day(0))
            .ill(IllnessKind.NONE, day(10))
            .sore(PainReport(PainArea.KNEE, PainSeverity.MODERATE, changesStride = false, since = day(-100)), day(10))
        assertEquals(listOf(day(0)), then.illness.sick.map { it.from })
        val fine = then.sore(PainReport(PainArea.KNEE, PainSeverity.NONE, changesStride = false), day(11))
        assertNull(fine.pain.answer)
        assertEquals(day(11 - KEPT_DAYS), fine.pain.days.single().from)
        assertEquals("""[{"from":"${day(11 - KEPT_DAYS)}","to":"${day(10)}"}]""", fine.texts.painDays, "dates alone")
        for (n in 0..KEPT_DAYS + 20) {
            val kept = fine.inReach(day(11 + n))
            val dates = kept.pain.days.map { it.from } + kept.illness.sick.map { it.from }
            assertTrue(dates.all { it >= day(11 + n - KEPT_DAYS) }, "$n days on: $dates")
        }
        assertEquals(KeptTexts(), fine.inReach(day(11 + KEPT_DAYS + 1)).texts)
    }

    /** The words a deleted answer left in the plan are what the summary says there is to delete. */
    @Test
    fun aSavedPainPlanStillNamesItAfterTheAnswerIsGone() {
        val report = PainReport(PainArea.KNEE, PainSeverity.MODERATE, changesStride = false)
        val inputs = inputs(DAY)
        val eased = assertNotNull(PlanEditor.pain(stored, inputs, report, DAY, imperial = false).next)
        val answers = CheckInAnswers().sore(report, DAY)
        assertNotNull(answers.state(DAY, stored, inputs).pain?.eased)
        val saved = answers.state(DAY, eased, inputs)
        assertTrue(assertNotNull(saved.pain).inPlan)
        assertTrue(saved.painInTexts)
        val gone = answers.withoutPain().state(DAY, eased, inputs)
        assertNull(gone.pain)
        assertEquals(CheckInPhase.REST, gone.painPhase)
        assertNotNull(gone.deletable)
    }

    private companion object {
        /** plan-models.json's day. */
        const val DAY = "2027-01-13"
        const val KEPT_DAYS = 56
    }
}
