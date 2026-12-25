package org.stride.core.shared.today

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.RepeatStep
import org.stride.core.science.model.SimpleStep
import org.stride.core.science.model.StepIntensity
import org.stride.core.science.model.StepKind
import org.stride.core.science.model.StepPaceRange
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.shared.golden.checkKotlinGolden
import org.stride.core.shared.metrics.SyncRecomputeGolden
import org.stride.core.shared.readiness.SessionChange
import org.stride.core.shared.readiness.SessionChangeKind

/**
 * Writes and checks contracts/science-golden/today-answer.json (RVP-020): Today's one answer and its week, in both
 * units, for every kind of day. today-screen.json keeps the fields that were there before.
 */
class TodayAnswerGoldenTest {
    private val day = "2026-12-24"
    private val easyPace = StepPaceRange(320.0, 360.0)
    private val easy = workout(WorkoutType.EASY, "Easy 8 km", 8_000.0, 2_700.0)
    private val threshold = workout(WorkoutType.TEMPO, "Threshold 3 × 2 km", 11_200.0, 3_480.0).copy(
        steps = listOf(
            SimpleStep(StepKind.WARMUP, StepIntensity.E, distanceM = 2_000.0, paceRange = easyPace),
            RepeatStep(
                3,
                listOf(
                    SimpleStep(StepKind.WORK, StepIntensity.T, distanceM = 2_000.0, paceRange = StepPaceRange(252.0, 260.0)),
                    SimpleStep(StepKind.RECOVERY, StepIntensity.JOG, durationSec = 120.0)
                )
            ),
            SimpleStep(StepKind.COOLDOWN, StepIntensity.E, distanceM = 2_000.0, paceRange = easyPace)
        )
    )
    private val rest = workout(WorkoutType.REST, "Rest", null, null)
    private val race = workout(WorkoutType.RACE, "Half marathon", 21_097.5, null)
    private val eased =
        SessionChange(SessionChangeKind.EASED, "Made easier", "Threshold run became Easy run.", "Threshold run", "Easy run", null, true)

    private fun workout(type: WorkoutType, title: String, metres: Double?, seconds: Double?) = WorkoutSuggestion(
        type = type,
        title = title,
        description = "$title.",
        targetDistanceM = metres,
        targetDurationSec = seconds,
        rationale = "Why $title."
    )

    private fun data(plan: TodayPlan?, next: WorkoutSuggestion? = easy, hasPlan: Boolean = plan != null) = TodayData(
        today = day, isEmpty = false, form = null, band = null, acwr = null, acwrFlag = null, lastRun = null,
        thisWeek = TodayVolume(31_000.0, 10_000.0, 200.0, 3), lastWeek = TodayVolume(42_100.0, 13_000.0, 280.0, 4),
        wellness = null, nextWorkout = next, readiness = null, hasPlan = hasPlan, plan = plan
    )

    private fun planned(vararg sessions: WorkoutSuggestion, halted: Boolean = false, scheduled: Boolean = true) = TodayPlan(
        date = day, sessions = sessions.map { it.title }, planned = emptyList(), deferredTitle = null, deferredTo = null,
        reasons = if (halted) listOf("Stop and see a clinician.") else emptyList(), halted = halted,
        todaySessions = sessions.toList(), scheduled = scheduled
    )

    /** Tuesday was done, and [today]'s sessions as given. */
    private fun progress(vararg today: Pair<Int, PlanSessionStatus>) = PlanProgress(
        planId = "p",
        updatedAt = "",
        entries = listOf(entry("2026-12-22", 0, PlanSessionStatus.COMPLETED)) + today.map { (i, status) -> entry(day, i, status) }
    )

    private fun entry(date: String, index: Int, status: PlanSessionStatus): PlanProgressEntry {
        val ran = status == PlanSessionStatus.COMPLETED
        return PlanProgressEntry(
            "$date.$index", date, index, status, activityId = "7$index".takeIf { ran }, actualDistanceM = 8_130.0.takeIf { ran },
            actualDurationSec = 2_720.0.takeIf { ran }, actualPaceSecPerKm = 334.6.takeIf { ran }, source = PlanProgressSource.MATCHER
        )
    }

    /** One week, Monday to Sunday, with [today]'s sessions on the Thursday. */
    private fun plan(today: List<WorkoutSuggestion>): TrainingPlan {
        val off = listOf(rest)
        val run = listOf(easy)
        val sessions = listOf(off, run, off, today.ifEmpty { off }, off, run, off)
        return TrainingPlan(
            id = "p",
            createdAt = "2026-12-20T00:00:00Z",
            goal = RaceGoal(distance = RaceDistance.HALF, date = "2027-02-28"),
            startDate = "2026-12-21",
            weeks = listOf(
                PlanWeek(
                    weekNumber = 1,
                    phase = PlanPhase.BASE,
                    focus = "Build the base",
                    days = sessions.mapIndexed { i, s -> PlanDay(i + 1, "2026-12-${21 + i}", s) }
                )
            )
        )
    }

    private class Day(
        val name: String,
        val kind: TodayAnswerKind,
        val data: TodayData,
        val progress: PlanProgress? = null,
        val change: SessionChange? = null,
        val plan: TrainingPlan? = null
    )

    private fun planDay(
        name: String,
        kind: TodayAnswerKind,
        vararg sessions: WorkoutSuggestion,
        progress: PlanProgress = progress(),
        change: SessionChange? = null
    ) = Day(name, kind, data(planned(*sessions)), progress, change, plan(sessions.toList()))

    private fun days(): List<Day> {
        val done = PlanSessionStatus.COMPLETED
        val skipped = PlanSessionStatus.SKIPPED
        val session = TodayGolden.session()
        return listOf(
            Day(
                "the demo season with its plan",
                todayAnswer(session.data, session.planProgress(), null, imperial = false).kind,
                session.data,
                session.planProgress(),
                plan = SyncRecomputeGolden.plan
            ),
            planDay("a threshold run is planned", TodayAnswerKind.SESSION, threshold),
            planDay("readiness made it easier", TodayAnswerKind.SESSION, easy, change = eased),
            planDay("two sessions, the first done", TodayAnswerKind.SESSION, easy, threshold, progress = progress(0 to done)),
            planDay("the session is done", TodayAnswerKind.DONE, easy, progress = progress(0 to done)),
            planDay("the session is skipped", TodayAnswerKind.SKIPPED, threshold, progress = progress(0 to skipped)),
            planDay("a recovery run", TodayAnswerKind.RECOVERY, workout(WorkoutType.RECOVERY, "Recovery", null, 1_800.0)),
            planDay("race day", TodayAnswerKind.RACE, race),
            planDay("a planned rest day", TodayAnswerKind.REST),
            Day("a safety stop", TodayAnswerKind.HALTED, data(planned(halted = true)), progress(), plan = plan(listOf(threshold))),
            Day("the plan is not worked out yet", TodayAnswerKind.WAITING, data(null, hasPlan = true), plan = plan(listOf(threshold))),
            Day("no plan", TodayAnswerKind.SUGGESTED, data(null)),
            Day("the plan does not cover today", TodayAnswerKind.SUGGESTED, data(planned(scheduled = false))),
            Day("nothing to go on", TodayAnswerKind.NONE, data(null, next = null))
        )
    }

    @Test
    fun todayAnswerGolden() {
        val days = days()
        assertEquals(TodayAnswerKind.entries.toSet(), days.map { it.kind }.toSet(), "every kind of day has a case")
        val cases = days.map { d ->
            buildJsonObject {
                put("name", d.name)
                put("fn", "todayAnswer")
                put(
                    "input",
                    buildJsonObject {
                        put("today", d.data.today)
                        put("sessions", texts(d.data.plan?.todaySessions.orEmpty().map { it.title }))
                        put("suggestion", d.data.nextWorkout?.title)
                        put("hasPlan", d.data.hasPlan)
                        val done = d.progress?.entries.orEmpty().filter { it.date == d.data.today }
                        put("progress", texts(done.map { "${it.index} ${it.status.name}" }))
                    }
                )
                put(
                    "output",
                    buildJsonObject {
                        put("metric", output(d, imperial = false))
                        put("imperial", output(d, imperial = true))
                    }
                )
            }
        }
        checkKotlinGolden(
            FILE,
            buildJsonObject {
                put(
                    "meta",
                    buildJsonObject {
                        put("generator", "android/core/shared TodayAnswerGoldenTest (Kotlin; no TypeScript twin)")
                        put("update", "./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true")
                        put(
                            "description",
                            "Today's one answer (RVP-020), its session, the change a rule made, and the week beside it, as " +
                                "text in both units, for every kind of day."
                        )
                    }
                )
                put("cases", JsonArray(cases))
            }
        )
    }

    private fun output(d: Day, imperial: Boolean): JsonObject {
        val answer = todayAnswer(d.data, d.progress, d.change, imperial)
        assertEquals(d.kind, answer.kind, d.name)
        return buildJsonObject {
            put("kind", answer.kind.name)
            put("date", answer.date)
            put("session", answer.session?.let(::session) ?: JsonNull)
            put("others", JsonArray(answer.others.map(::session)))
            put("change", answer.change?.let(::change) ?: JsonNull)
            put("messages", texts(answer.messages))
            put("why", answer.why)
            put("week", week(todayWeek(d.data, answer, d.plan, d.progress, imperial)))
        }
    }

    private fun session(s: TodaySessionView): JsonElement = buildJsonObject {
        put("index", s.index)
        put("title", s.title)
        put("number", s.number)
        put("unit", s.unit)
        put("durationText", s.durationText)
        put("paceText", s.paceText)
        put("workText", s.workText)
        put("description", s.description)
        put(
            "steps",
            buildJsonArray {
                for (step in s.steps) {
                    add(
                        buildJsonObject {
                            put("zone", step.zone)
                            put("weight", step.weight)
                            put("intensity", step.intensity)
                            put("isWork", step.isWork)
                        }
                    )
                }
            }
        )
        put("isHard", s.isHard)
        put("done", s.done)
        put("skipped", s.skipped)
        put("runId", s.runId)
    }

    private fun change(c: SessionChange): JsonElement = buildJsonObject {
        put("kind", c.kind.name)
        put("word", c.word)
        put("sentence", c.sentence)
        put("planned", c.planned)
        put("today", c.today)
        put("movedTo", c.movedTo)
        put("byReadiness", c.byReadiness)
    }

    private fun week(w: TodayWeekProgress): JsonElement = buildJsonObject {
        put("weekNumber", w.weekNumber)
        put("weekCount", w.weekCount)
        put("doneText", w.doneText)
        put("plannedText", w.plannedText)
        put("fraction", w.fraction)
        put("lastWeekText", w.lastWeekText)
        put("days", texts(w.days.map { "${it.date} ${it.mark}${if (it.isToday) " today" else ""}${if (it.isHard) " hard" else ""}" }))
    }

    private fun texts(values: List<String>) = JsonArray(values.map(::JsonPrimitive))

    private companion object {
        const val FILE = "today-answer.json"
    }
}
