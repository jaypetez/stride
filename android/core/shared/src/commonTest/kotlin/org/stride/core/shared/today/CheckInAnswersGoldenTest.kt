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
import kotlinx.serialization.json.JsonNull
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
import org.stride.core.shared.plan.withPainForgotten
import org.stride.core.shared.plan.withoutPainWords

/** One thing the runner or the clock does. */
@Serializable
internal data class CheckInStep(
    val today: String,
    @SerialName("do") val act: Act,
    val symptom: IllnessKind? = null,
    val report: PainReport? = null,
    /** How long after the last illness answer it is taken back; negative: the clock was moved back. */
    val minutesLater: Int? = null,
    /** What the phone's file says instead, for one that is damaged. */
    val stored: String? = null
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

    private fun damaged(n: Int, stored: String) = CheckInStep(day(n), CheckInStep.Act.DAMAGED, stored = stored)

    private fun damaged(n: Int, kept: KeptTexts) = damaged(n, Json { encodeDefaults = true }.encodeToString(KeptTexts.serializer(), kept))

    private fun bothAgain(stored: String) =
        listOf(damaged(0, stored)) + open(1) + ill(2, IllnessKind.NONE) + sore(2, PainSeverity.NONE)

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
        "an answer cannot be taken back once the clock was moved back" to listOf(ill(0, IllnessKind.CARDIAC), takeBack(0, -1)),
        "an answer taken back just after midnight" to listOf(
            ill(0, IllnessKind.ABOVE_NECK),
            ill(0, IllnessKind.CARDIAC),
            takeBack(1, 9)
        ),
        "a cardiac sign in a pain note after a fever is not taken back" to listOf(
            ill(0, IllnessKind.SYSTEMIC),
            sore(0, PainSeverity.MILD, CHEST),
            takeBack(0, 2)
        ),
        "a cardiac answer is not taken back once a pain note says it too" to listOf(
            ill(0, IllnessKind.CARDIAC),
            sore(0, PainSeverity.MILD, CHEST),
            takeBack(0, 2)
        ),
        "a fever taken back beside pain" to listOf(
            ill(0, IllnessKind.SYSTEMIC),
            sore(0, PainSeverity.MILD),
            takeBack(0, 2)
        ),
        "a fever answered before the clock was moved back" to listOf(ill(1, IllnessKind.SYSTEMIC)) + open(0, 1, 5),
        "severe pain answered before the clock was moved back" to listOf(sore(1, PainSeverity.SEVERE)) + open(0, 1, 16),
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
        "no pain with a warning sign in the note is a stop, not an end" to listOf(
            sore(0, PainSeverity.MODERATE),
            sore(1, PainSeverity.NONE, "severe pain at night"),
            act(2, CheckInStep.Act.OPEN),
            sore(3, PainSeverity.NONE)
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
            listOf(damaged(0, KeptTexts(sickDays = "[{]", painDays = """[{"from":"x","to":null}]"""))),
        "a file that is not ours stops until both are answered" to bothAgain("not a check-in"),
        "a file with a missing field stops until both are answered" to
            bothAgain("""{"checkIn":null,"sickDays":null,"painDays":null,"version":1}"""),
        "a file with a renamed field stops until both are answered" to
            bothAgain("""{"illness":null,"sickDays":null,"pain":null,"painDays":null,"version":1}"""),
        "a file of another version stops until both are answered" to
            bothAgain("""{"checkIn":null,"sickDays":null,"pain":null,"painDays":null,"version":2}""")
    )

    private class Seen(val step: CheckInStep, val answers: CheckInAnswers, val state: CheckInHoldState, val shown: TrainingPlan)

    /** What is kept and shown after each of [steps]; every one starts from the texts, as an app that was closed does. */
    private fun play(steps: List<CheckInStep>): List<Seen> {
        var kept: String? = null
        var given: GivenAnswer? = null
        return steps.map { s ->
            val was = CheckInAnswers.read(kept).copy(given = given)
            val answers = when (s.act) {
                CheckInStep.Act.ILLNESS -> was.ill(assertNotNull(s.symptom), s.today, at = 0)
                CheckInStep.Act.PAIN -> was.sore(assertNotNull(s.report), s.today)
                CheckInStep.Act.TAKE_BACK -> was.takenBack(assertNotNull(s.minutesLater) * 60_000L)
                CheckInStep.Act.CLEARED -> was.cleared(s.today)
                CheckInStep.Act.DELETE_ILLNESS -> was.withoutIllness(s.today)
                CheckInStep.Act.DELETE_PAIN -> was.withoutPain()
                CheckInStep.Act.OPEN -> was.inReach(s.today)
                CheckInStep.Act.DAMAGED -> CheckInAnswers.read(assertNotNull(s.stored))
            }
            kept = answers.stored
            given = answers.given
            val inputs = inputs(s.today)
            val state = answers.state(s.today, stored, inputs, imperial = false)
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
        put("kept", seen.answers.stored?.let { json.parseToJsonElement(it) } ?: JsonNull)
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
        val noted = play(byName.getValue("no pain with a warning sign in the note is a stop, not an end"))
        assertEquals(listOf(false, true, true, false), noted.map { it.state.stopped })
        // The head cold of the day before is back, and over.
        assertNull(play(byName.getValue("an answer taken back just after midnight")).last().state.hold)
        for (name in byName.keys.filter { "not taken back" in it || "cannot be taken back" in it }) {
            assertEquals(IllnessKind.CARDIAC, play(byName.getValue(name)).last().state.hold?.symptom, name)
        }
    }

    /** An answer kept somewhere else, or an old one, is not what the last answer wrote: taking that back changes nothing. */
    @Test
    fun onlyWhatTheLastAnswerWroteIsTakenBack() {
        val fever = CheckInAnswers().ill(IllnessKind.SYSTEMIC, DAY, at = 0)
        assertEquals(CheckInAnswers(), fever.takenBack(1))
        assertNotNull(fever.takeBackLeft(1))
        val stop = CheckInAnswers().ill(IllnessKind.CARDIAC, DAY, at = 0).copy(given = fever.given)
        assertNull(stop.takeBackLeft(1))
        assertEquals(stop, stop.takenBack(1))
        assertNull(CheckInAnswers.read(fever.stored).takeBackLeft(1), "closing the app ends it")
        assertNull(fever.ill(IllnessKind.NONE, day(9), at = 0).takeBackLeft(1), "no answer is left to take back")
    }

    /** Beside an illness the list of a pain answer names the days as they are drawn, and no run on a day of rest. */
    @Test
    fun thePainListIsWhatTheScreensShow() {
        val inputs = inputs(DAY)
        for (imperial in listOf(false, true)) {
            for (severity in PainSeverity.entries) {
                val report = knee(severity)
                val raw = PlanEditor.pain(stored, inputs, report, DAY, imperial).checkIn
                val fine = CheckInAnswers()
                assertEquals(raw, fine.eased(report, DAY, DAY, stored, inputs, imperial).checkIn, "$severity alone")
                if (severity == PainSeverity.NONE) continue
                val kept = fine.sore(report, DAY).state(DAY, stored, inputs, imperial)
                assertEquals(raw, kept.pain?.advice, "$severity alone, kept")

                val fever = fine.ill(IllnessKind.SYSTEMIC, DAY, at = 0)
                val list = fever.eased(report, DAY, DAY, stored, inputs, imperial)
                val words = PlanEditor.dayWords(fever.state(DAY, stored, inputs, imperial).shown(plan, inputs.progress, DAY), imperial)
                val next = assertNotNull(list.next)
                val after = fever.sore(report, DAY).state(DAY, next, inputs, imperial).shown(next.plan, inputs.progress, DAY)
                val eased = PlanEditor.dayWords(after, imperial)
                val changed = words.keys.filter { it >= DAY && words[it] != eased[it] }.sorted()
                assertEquals(changed, list.checkIn.changes.map { it.date }, "$severity with a fever")
                for (day in list.checkIn.changes) {
                    assertEquals(words[day.date], day.before, day.date)
                    assertEquals(eased[day.date], day.after, day.date)
                }
                assertEquals(list.checkIn, fever.sore(report, DAY).state(DAY, stored, inputs, imperial).pain?.advice)

                val stop = fine.ill(IllnessKind.CARDIAC, DAY, at = 0).eased(report, DAY, DAY, stored, inputs, imperial).checkIn
                assertTrue(stop.changes.isEmpty() && stop.weeks.isEmpty(), "$severity while stopped")
            }
        }
    }

    /** "No pain" and deleting leave no copy of a plan that names pain; an answer that ends nothing leaves them as they are. */
    @Test
    fun whatEndsAPainAnswerRewordsEveryPlan() {
        val inputs = inputs(DAY)
        val report = knee(PainSeverity.MODERATE)
        val next = assertNotNull(PlanEditor.pain(stored, inputs, report, DAY, imperial = false).next)
        val state = json.encodeToString(AdaptState.serializer(), AdaptState(next.context, next.log))
        val copies = listOf(PlanCopy(next.plan, state), PlanCopy(next.plan, "damaged: knee pain check-in"), PlanCopy(plan, null))
        val sore = CheckInAnswers().sore(report, DAY)
        fun names(p: PlanCopy) = "knee" in (json.encodeToString(TrainingPlan.serializer(), p.plan) + p.stateJson).lowercase()
        assertEquals(listOf(true, true, false), copies.map(::names))

        val ends = listOf(
            sore.sore(knee(PainSeverity.NONE), day(1), copies),
            sore.withoutPain(copies),
            CheckInAnswers().withoutPain(copies)
        )
        for (change in ends) {
            assertNull(change.answers.pain.answer)
            assertEquals(listOf(false, false, false), change.plans.map(::names))
            assertEquals(next.plan.withPainForgotten(), change.plans.first().plan)
            val log = json.decodeFromString(AdaptState.serializer(), assertNotNull(change.plans.first().stateJson))
            assertEquals(AdaptState(next.context, next.log?.withoutPainWords()), log)
        }
        val goesOn = listOf(
            sore.sore(knee(PainSeverity.MILD), day(1), copies),
            sore.sore(knee(PainSeverity.NONE).copy(note = CHEST), day(1), copies),
            sore.sore(knee(PainSeverity.NONE).copy(note = "severe pain at night"), day(1), copies)
        )
        for (change in goesOn) {
            assertNotNull(change.answers.pain.answer)
            assertEquals(copies, change.plans)
        }
    }

    /** What is said about pain never allows a run on a day an illness allows none. */
    @Test
    fun noAdviceToRunOnADayWithoutRunning() {
        val held = scenarios.flatMap { (_, steps) -> play(steps) }.map { CheckInSummary.of(it.state) }
            .filter { it.stopped || it.phase == CheckInPhase.REST || it.painPhase == CheckInPhase.REST }
        assertTrue(held.any { it.painPhase == CheckInPhase.EASY }, "a day with both")
        for (summary in held) assertTrue(summary.advice?.runToday != true, "$summary")
    }

    /** A plan that cannot be read stops, but is no reason to ask for another answer, and hides none. */
    @Test
    fun aPlanThatCannotBeReadStopsAndKeepsWhatWasAnswered() {
        for ((name, steps) in scenarios) {
            for (seen in play(steps)) {
                val alone = CheckInSummary.of(seen.answers.state(seen.step.today))
                val summary = alone.withPlanUnreadable()
                assertTrue(summary.stopped && summary.planUnreadable && summary.phase == CheckInPhase.STOPPED, name)
                assertTrue(summary.until == null && summary.pain == null && summary.advice == null, name)
                assertFalse(alone.planUnreadable, name)
                fun answers(s: CheckInSummary) = listOf(s.unreadable, s.painUnreadable, s.needsClearance, s.deleting, s.symptom)
                assertEquals(answers(alone), answers(summary), name)
            }
        }
        assertFalse(CheckInSummary.of(CheckInAnswers().state(DAY)).withPlanUnreadable().unreadable)
    }

    @Test
    fun theNoteIsNeverKept() {
        val noted = scenarios.flatMap { (_, steps) -> steps.zip(play(steps)) }.filter { it.first.report?.note != null }
        assertTrue(noted.size > 5)
        for ((step, seen) in noted) {
            val kept = seen.answers.stored.orEmpty()
            for (word in listOf("note", "night", "stairs", "chest", "sharp")) {
                assertFalse(word in kept, "${step.report}: $kept")
            }
        }
    }

    /** Days that hurt or were ill are dates alone, and go once they are 56 days old. */
    @Test
    fun oldDaysAreKeptForEightWeeksAtMost() {
        val then = CheckInAnswers()
            .ill(IllnessKind.SYSTEMIC, day(0), at = 0)
            .ill(IllnessKind.NONE, day(10), at = 0)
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
        val report = knee(PainSeverity.MODERATE)
        val inputs = inputs(DAY)
        val eased = assertNotNull(PlanEditor.pain(stored, inputs, report, DAY, imperial = false).next)
        val answers = CheckInAnswers().sore(report, DAY)
        assertNotNull(answers.state(DAY, stored, inputs, imperial = false).pain?.eased)
        val saved = answers.state(DAY, eased, inputs, imperial = false)
        assertTrue(assertNotNull(saved.pain).inPlan)
        assertTrue(saved.painInTexts)
        val gone = answers.withoutPain().state(DAY, eased, inputs, imperial = false)
        assertNull(gone.pain)
        assertEquals(CheckInPhase.REST, gone.painPhase)
        assertNotNull(gone.deletable)
    }

    private fun knee(severity: PainSeverity) = PainReport(PainArea.KNEE, severity, changesStride = false)

    private companion object {
        const val CHEST = "sharp chest pain on the stairs"

        /** plan-models.json's day. */
        const val DAY = "2027-01-13"
        const val KEPT_DAYS = 56
    }
}
