package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.TuneUpRace
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PlanEditRequest
import org.stride.core.shared.golden.checkKotlinGolden

/**
 * `plan-edit-form.json` (IOS-126): the "Change your plan" form over a plan, what each part of it asks for, and what a
 * preview says about moved runs, Kotlin-generated (no TypeScript twin). Android's `PlanEditViewModel` calls the same
 * functions and the iOS facade replays the file. The changes themselves are pinned by `plan-edit.json`.
 */
class PlanEditFormGoldenTest {
    private val json = Json {
        explicitNulls = false
        encodeDefaults = true
    }

    private fun plan(request: String): TrainingPlan = assertIs<PlanBuildOutcome.Built>(
        PlanBuilder.build(PlanFixtures.requests.toMap().getValue(request), PlanFixtures.context())
    ).plan.let { it.copy(weeks = it.weeks.take(WEEKS)) }

    /** The first weeks are enough for the form, and keep the file small. */
    private val plans = mapOf(
        "race" to plan("10K race with a goal time").copy(
            tuneUps = listOf(TuneUpRace("2027-01-24", 10_000.0, "City 10K"), TuneUpRace("2027-01-10", 5_000.0))
        ),
        "custom" to plan("custom 15 km race"),
        "build" to plan("8-week fitness build")
    )
    private val opened = PlanEditForms.empty(TODAY)

    private fun <T> case(
        name: String,
        fn: String,
        serializer: KSerializer<T>,
        output: T?,
        input: JsonObjectBuilder.() -> Unit
    ): JsonObject = buildJsonObject {
        put("name", name)
        put("fn", fn)
        put("input", buildJsonObject(input))
        put("output", output?.let { json.encodeToJsonElement(serializer, it) } ?: JsonNull)
    }

    private fun form(form: PlanEditForm): JsonElement = json.encodeToJsonElement(PlanEditForm.serializer(), form)

    private fun pageCase(name: String, plan: String, form: PlanEditForm = opened, today: String = TODAY, imperial: Boolean = false) =
        case(name, "page", PlanEditPage.serializer(), PlanEditForms.page(plans.getValue(plan), form, today, imperial)) {
            put("plan", plan)
            put("form", form(form))
            put("today", today)
            put("imperial", imperial)
        }

    private fun askCase(name: String, part: PlanEditPart, form: PlanEditForm, plan: String = "race", imperial: Boolean = false) =
        case(name, "ask", PlanEditAsk.serializer(), PlanEditForms.ask(part, form, plans.getValue(plan), imperial)) {
            put("part", json.encodeToJsonElement(PlanEditPart.serializer(), part))
            put("plan", plan)
            put("form", form(form))
            put("imperial", imperial)
        }

    private fun formCase(name: String, fn: String, output: PlanEditForm, input: JsonObjectBuilder.() -> Unit) =
        case(name, fn, PlanEditForm.serializer(), output, input)

    private fun noteCase(name: String, request: PlanEditRequest, canApply: Boolean = true, hasMoved: Boolean = true) =
        case(name, "movedNote", MovedNote.serializer(), PlanEditForms.movedNote(request, canApply, hasMoved)) {
            put("request", json.encodeToJsonElement(PlanEditRequest.serializer(), request))
            put("canApply", canApply)
            put("hasMoved", hasMoved)
        }

    private fun moveCase(name: String, from: String, to: String) =
        case(name, "moveRequest", PlanEditRequest.serializer(), moveRequest(plans.getValue("race"), from, to)) {
            put("plan", "race")
            put("from", from)
            put("to", to)
        }

    private fun formCases(): List<JsonObject> {
        val backwards = opened.copy(timeOffTo = "2027-01-01")
        val tooLong = opened.copy(timeOffTo = "2027-06-01")
        return listOf(
            formCase("the form opens on a week off from tomorrow", "empty", opened) { put("today", TODAY) },
            formCase("a break never ends before it starts", "tidy", PlanEditForms.tidy(backwards)) { put("form", form(backwards)) },
            formCase("a break is four weeks at most", "tidy", PlanEditForms.tidy(tooLong)) { put("form", form(tooLong)) },
            formCase("a break keeps its length", "startingOn", PlanEditForms.startingOn(opened, "2027-02-26")) {
                put("form", form(opened))
                put("date", "2027-02-26")
            }
        )
    }

    private fun pageCases(): List<JsonObject> {
        val filled = opened.copy(
            runDays = 4,
            longRunDay = 6,
            noRunDays = listOf(5, 1),
            raceDate = "2027-03-14",
            distance = RaceDistance.CUSTOM,
            customDistance = "12",
            goalTime = ""
        )
        return listOf(
            pageCase("a race plan as it is", "race"),
            pageCase("a race plan in miles", "race", imperial = true),
            pageCase("a filled form over the plan", "race", filled),
            pageCase("a custom distance", "custom"),
            pageCase("a custom distance in miles", "custom", imperial = true),
            pageCase("a plan without a race", "build"),
            pageCase("no day left before the race", "race", today = "2027-03-06")
        )
    }

    private fun askCases() = listOf(
        askCase("days off", PlanEditPart.TIME_OFF, opened),
        askCase("only the days that changed", PlanEditPart.DAYS, opened.copy(longRunDay = 6, noRunDays = listOf(5, 1))),
        askCase("a new race day keeps the rest", PlanEditPart.RACE, opened.copy(raceDate = "2027-03-14")),
        askCase("a goal time", PlanEditPart.RACE, opened.copy(goalTime = " 48:00 ")),
        askCase("no goal time any more", PlanEditPart.RACE, opened.copy(goalTime = "")),
        askCase("a goal time that cannot be read", PlanEditPart.RACE, opened.copy(goalTime = "soon")),
        askCase("another distance without its length", PlanEditPart.RACE, opened.copy(distance = RaceDistance.CUSTOM)),
        askCase(
            "another distance",
            PlanEditPart.RACE,
            opened.copy(distance = RaceDistance.CUSTOM, customDistance = "9,3"),
            imperial = true
        ),
        askCase(
            "a length left behind by a standard distance",
            PlanEditPart.RACE,
            opened.copy(distance = RaceDistance.HALF, customDistance = "far")
        ),
        askCase("a goal time for the custom race", PlanEditPart.RACE, opened.copy(goalTime = "1:10:00"), plan = "custom"),
        askCase("a race on the way", PlanEditPart.TUNE_UP, opened.copy(tuneUpDate = "2027-02-07", tuneUpName = " Park 5K ")),
        askCase("a race on the way without a day", PlanEditPart.TUNE_UP, opened)
    )

    private fun noteCases(): List<JsonObject> {
        val move = PlanEditRequest.Move("2027-01-17", "2027-01-16")
        val days = PlanEditRequest.Days(runDaysPerWeek = 4)
        return listOf(
            noteCase("a move is lost at a rebuild", move, hasMoved = false),
            noteCase("a refused move says nothing", move, canApply = false),
            noteCase("a rebuild puts moved runs back", days),
            noteCase("a rebuild without moved runs", days, hasMoved = false),
            noteCase("days off keep moved runs", PlanEditRequest.TimeOff("2027-01-16", "2027-01-17"))
        )
    }

    private fun moveCases(): List<JsonObject> {
        val (runs, rests) = plans.getValue("race").weeks.first().days.partition { d -> d.sessions.any { it.type != WorkoutType.REST } }
        return listOf(
            moveCase("a run moves to a rest day", runs.first().date.orEmpty(), rests.first().date.orEmpty()),
            moveCase("a run changes places with another", runs.first().date.orEmpty(), runs.last().date.orEmpty())
        )
    }

    @Test
    fun planEditFormGolden() {
        checkKotlinGolden(
            "plan-edit-form.json",
            buildJsonObject {
                put(
                    "meta",
                    buildJsonObject {
                        put("generator", "android/core/shared PlanEditFormGoldenTest (Kotlin; no TypeScript twin)")
                        put("update", "./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true")
                        put(
                            "description",
                            "The \"Change your plan\" form (IOS-126) over three plans from the demo season, cut to their first " +
                                "weeks (fixture): what its fields show and allow, the change each part asks for or why it " +
                                "cannot be read, and what a preview says about moved runs. Dates are pinned."
                        )
                    }
                )
                put(
                    "fixture",
                    JsonObject(plans.mapValues { (_, p) -> json.encodeToJsonElement(TrainingPlan.serializer(), p) })
                )
                put("cases", JsonArray(formCases() + pageCases() + askCases() + noteCases() + moveCases()))
            }
        )
    }

    @Test
    fun theFormAsksForNothingItWasNotTold() {
        val plan = plans.getValue("race")
        assertEquals(PlanEditProblem.GOAL_TIME, PlanEditForms.ask(PlanEditPart.RACE, opened.copy(goalTime = "x"), plan, false).problem)
        assertNull(PlanEditForms.ask(PlanEditPart.TUNE_UP, opened, plan, false).request)
        val asked = assertIs<PlanEditRequest.Goal>(
            PlanEditForms.ask(PlanEditPart.RACE, opened.copy(raceDate = "2027-03-14"), plan, false).request
        )
        assertEquals(PlanEditRequest.Goal(date = "2027-03-14", clearGoalTime = false), asked)
        assertNull(PlanEditForms.page(plan, opened, "2027-03-06", false).tuneUpDates, "the race is tomorrow")
        assertEquals(PlanEditForms.MAX_TIME_OFF_DAYS, PlanEditForms.timeOffDays(PlanEditForms.tidy(opened.copy(timeOffTo = "2028-01-01"))))
    }

    private companion object {
        const val TODAY = "2027-01-13"
        const val WEEKS = 6
    }
}
