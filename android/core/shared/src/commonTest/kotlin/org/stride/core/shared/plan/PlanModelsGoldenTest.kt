package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.model.AthleteProfile as AppProfile
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.AcceptedFinding
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainLevel
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.PlanEditRequest
import org.stride.core.science.plan.PlanEditStatus
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.science.plan.neverAddsLoad
import org.stride.core.science.plan.planSessions
import org.stride.core.science.plan.validatePlan
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.demo.DemoDataGenerator
import org.stride.core.shared.golden.checkKotlinGolden
import org.stride.core.shared.metrics.PlanMatcher
import org.stride.core.shared.today.CheckInAnswers
import org.stride.core.shared.today.DayReader
import org.stride.core.shared.today.DayRequest
import org.stride.core.shared.today.DaySession

/**
 * `plan-models.json`: the week, session, edit-preview and pain check-in models every screen draws, Kotlin-generated
 * (no TypeScript twin; the edits themselves are pinned by `plan-edit.json`). A 10K plan built from the demo season on
 * 2026-12-10, seen on 2027-01-13 with the season's runs matched.
 */
class PlanModelsGoldenTest {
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
        val activities = DemoDataGenerator.generate(LocalDate.parse(TODAY)).activities.map { it.activity }
        val matched = PlanMatcher(plan, activities, AppProfile(), LocalDate.parse(TODAY), TimeZone.UTC)
            .match(emptyList(), emptyList(), NOW)
        AdaptRows(activities = activities, profile = AppProfile(), entries = matched.entries, overrides = matched.overrides)
    }
    private val inputs = PlanAdapt.inputs(plan, rows.sources(plan, TODAY, TimeZone.UTC), TODAY, NOW)
    private val sessions = planSessions(plan)

    private fun next(what: String, match: (WorkoutType, Boolean) -> Boolean): String =
        assertNotNull(sessions.firstOrNull { it.date > TODAY && match(it.session.type, isPlannedQuality(it.session)) }, what).date

    private val hardDay = next("a hard day") { _, hard -> hard }
    private val longDay = next("a long run") { type, _ -> type == WorkoutType.LONG }
    private val raceDay = assertNotNull(plan.goal.date)

    private fun edit(request: PlanEditRequest, imperial: Boolean = false) = PlanEditor.edit(stored, inputs, request, TODAY, imperial)

    private fun pain(severity: PainSeverity, stride: Boolean = false) =
        PlanEditor.pain(stored, inputs, PainReport(PainArea.KNEE, severity, stride), TODAY, imperial = false)

    private fun <T> case(name: String, fn: String, input: JsonObject, serializer: KSerializer<T>, output: T): JsonElement =
        buildJsonObject {
            put("name", name)
            put("fn", fn)
            put("input", input)
            put("output", json.encodeToJsonElement(serializer, output))
        }

    private fun weekCase(name: String, imperial: Boolean, week: Int?) = case(
        name,
        "week",
        buildJsonObject {
            put("today", TODAY)
            put("imperial", imperial)
            put("weekNumber", week)
        },
        PlanWeekModel.serializer(),
        assertNotNull(PlanModels.week(plan, inputs.progress, TODAY, imperial, week))
    )

    private fun sessionCase(name: String, key: String, imperial: Boolean = false) = case(
        name,
        "session",
        buildJsonObject {
            put("today", TODAY)
            put("imperial", imperial)
            put("key", key)
        },
        SessionModel.serializer(),
        assertNotNull(PlanModels.session(plan, inputs.progress, key, TODAY, imperial), key)
    )

    private fun editCase(name: String, request: PlanEditRequest) = case(
        name,
        "edit",
        buildJsonObject {
            put("today", TODAY)
            put("request", json.encodeToJsonElement(PlanEditRequest.serializer(), request))
        },
        PlanEditPreview.serializer(),
        edit(request).preview
    )

    /** An edit of a plan and rows of its own, which the case holds: days cut to stay close to what was run say so (#1323). */
    private fun heldBackCase(): JsonElement {
        val preview = FirstDaysScene.preview()
        assertTrue(preview.changes.any { it.saysWhy }, "${preview.changes}")
        return case(
            "a moved race whose first days are held back",
            "editOfItsOwnPlan",
            buildJsonObject {
                put("today", FirstDaysScene.TODAY)
                put("request", json.encodeToJsonElement(PlanEditRequest.serializer(), FirstDaysScene.request))
                put("plan", json.encodeToJsonElement(TrainingPlan.serializer(), FirstDaysScene.plan))
                put("stateJson", json.encodeToString(AdaptState.serializer(), FirstDaysScene.state))
                put("rows", json.encodeToJsonElement(AdaptRows.serializer(), FirstDaysScene.rows))
            },
            PlanEditPreview.serializer(),
            preview
        )
    }

    private fun painCase(severity: PainSeverity, stride: Boolean) = case(
        "knee pain, ${severity.name.lowercase()}${if (stride) ", changes the stride" else ""}",
        "pain",
        buildJsonObject {
            put("today", TODAY)
            put("severity", severity.name.lowercase())
            put("changesStride", stride)
        },
        PainCheckIn.serializer(),
        pain(severity, stride).checkIn
    )

    @Test
    fun planModelsGolden() {
        val done = assertNotNull(inputs.progress).entries.last { it.activityId != null }.key
        val rest = sessions.let { _ ->
            plan.weeks.flatMap { it.days }.first { d -> d.date.orEmpty() > TODAY && d.sessions.all { it.type == WorkoutType.REST } }.date
        }
        val cases = listOf(
            weekCase("this week", imperial = false, week = null),
            weekCase("the week before, in miles", imperial = true, week = 4),
            weekCase("race week", imperial = false, week = plan.weeks.size),
            sessionCase("a run that is done", done),
            sessionCase("a hard session", "$hardDay.0"),
            sessionCase("a hard session, in miles", "$hardDay.0", imperial = true),
            sessionCase("the long run", "$longDay.0"),
            sessionCase("a rest day", "$rest.0"),
            sessionCase("race day", "$raceDay.0"),
            editCase("move the long run a day earlier", PlanEditRequest.Move(longDay, DateKeys.addDays(longDay, -1))),
            editCase("skip the hard session", PlanEditRequest.Skip(hardDay)),
            editCase("short on time", PlanEditRequest.Shorten(hardDay, 30.0)),
            editCase("four days off", PlanEditRequest.TimeOff(hardDay, DateKeys.addDays(hardDay, 3))),
            editCase("time off over race day", PlanEditRequest.TimeOff(DateKeys.addDays(raceDay, -2), raceDay)),
            editCase("a tune-up race", PlanEditRequest.AddTuneUp(DateKeys.addDays(raceDay, -28), 5_000.0)),
            heldBackCase(),
            painCase(PainSeverity.NONE, false),
            painCase(PainSeverity.MILD, false),
            painCase(PainSeverity.MODERATE, false),
            painCase(PainSeverity.MILD, true)
        )
        checkKotlinGolden(
            "plan-models.json",
            buildJsonObject {
                put(
                    "meta",
                    buildJsonObject {
                        put("generator", "android/core/shared PlanModelsGoldenTest (Kotlin; no TypeScript twin)")
                        put("update", "./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true")
                        put(
                            "description",
                            "PlanModels.week and session, PlanEditor.edit and pain: what every screen draws for a 10K plan built " +
                                "from the demo season on ${PlanFixtures.TODAY}, as of $TODAY. editOfItsOwnPlan has its own plan and rows."
                        )
                    }
                )
                put("cases", JsonArray(cases))
            }
        )
    }

    /** Today put together from the same rows draws the golden's weeks and sessions, as the iOS facade reads them. */
    @Test
    fun theDayDrawsTheSameWeeksAndSessions() {
        val request = DayRequest(null, rows.copy(recovery = emptyList(), loads = emptyList()), TODAY, NOW, "UTC")
        for (imperial in listOf(false, true)) {
            val day = DayReader(TODAY, plan, CheckInAnswers(), imperial) {
                DaySession(request, AdaptState(context = built.context), plan, CheckInAnswers(), imperial)
            }
            for (week in listOf(null) + plan.weeks.map { it.weekNumber }) {
                assertEquals(PlanModels.week(plan, inputs.progress, TODAY, imperial, week), assertNotNull(day.planWeek(week)))
            }
            for (key in sessions.map { it.date + ".0" }) {
                assertEquals(PlanModels.session(plan, inputs.progress, key, TODAY, imperial), assertNotNull(day.planSession(key)))
            }
        }
    }

    @Test
    fun everyEditOffersOnlyWhatItCanSave() {
        val dates = (0..13).map { DateKeys.addDays(TODAY, it) }
        val requests = dates.flatMap {
            listOf(
                PlanEditRequest.Move(it, DateKeys.addDays(it, 1)),
                PlanEditRequest.Swap(it, DateKeys.addDays(it, 2)),
                PlanEditRequest.Shorten(it, 25.0),
                PlanEditRequest.Skip(it),
                PlanEditRequest.TimeOff(it, DateKeys.addDays(it, 4))
            )
        }
        var saved = 0
        val vague = PlanEditStatus.REFUSED to "It would break a training limit."
        for (request in requests) {
            val r = edit(request)
            assertEquals(r.preview.canApply, r.next != null, "$request")
            assertEquals(r.preview.canApply, r.preview.status != PlanEditStatus.REFUSED, "$request")
            assertTrue(r.preview.message.isNotEmpty(), "$request")
            if (request !is PlanEditRequest.Move) assertNotEquals(vague, r.preview.status to r.preview.message, "$request")
            val shown = listOf(r.preview.title, r.preview.message) + r.preview.limits + r.preview.notes +
                r.preview.changes.flatMap { listOf(it.dateText, it.before, it.after, it.reason) }
            assertTrue(shown.none { ISO_DATE.containsMatchIn(it) }, "$request shows an ISO date: $shown")
            val next = r.next ?: continue
            saved++
            assertTrue(neverAddsLoad(plan, next.plan, inputs.progress, TODAY), "$request adds load")
            assertTrue(validatePlan(next.plan, next.context).valid, "$request would be hidden on read")
            assertEquals(next.plan.revision, next.log?.lastChange?.revision)
        }
        assertTrue(saved > 20, "$saved edits could be saved")
    }

    @Test
    fun daysAndGoalRebuildTheRestOfThePlan() {
        val days = edit(PlanEditRequest.Days(longRunDay = 6))
        assertEquals(PlanEditStatus.READY, days.preview.status, days.preview.message)
        assertEquals(6, days.next?.plan?.goal?.preferences?.longRunDay)
        val later = DateKeys.addDays(raceDay, 7)
        val goal = edit(PlanEditRequest.Goal(date = later))
        assertEquals(PlanEditStatus.READY, goal.preview.status, goal.preview.message)
        assertEquals(later, goal.next?.plan?.goal?.date)
    }

    /** Findings kept for the saved plan are worked out again for each revision, so none covers days it never saw. */
    @Test
    fun aRevisionStartsWithoutWhatTheSavedPlanKept() {
        val everything = plan.weeks.flatMap { w ->
            listOf("ramp", "back_to_back_hard", "rest_minimum", "long_run_cap").flatMap { rule ->
                (listOf(null) + (1..7)).map { AcceptedFinding(rule, w.weekNumber, it) }
            }
        }
        val lenient = stored.copy(context = stored.context.copy(accepted = everything))
        val replanned = assertIs<ManualReplan.Replanned>(PlanAdapt.replanNow(lenient, inputs, null, TODAY))
        val moved = PlanEditRequest.Shorten(hardDay, 25.0)
        val edited = assertNotNull(PlanEditor.edit(lenient, inputs, moved, TODAY, imperial = false).next)
        for (next in listOf(replanned.next, edited)) {
            assertTrue(next.context.accepted.orEmpty().size < plan.weeks.size, "${next.context.accepted}")
            assertTrue(validatePlan(next.plan, next.context).valid)
        }
        // The same plan as without any of it.
        val plain = assertIs<ManualReplan.Replanned>(PlanAdapt.replanNow(stored, inputs, null, TODAY))
        assertEquals(plain.next, replanned.next)
        assertEquals(edit(moved).next, edited)
    }

    @Test
    fun painAdviceStandsWithoutAPlan() {
        for (severity in PainSeverity.entries) {
            for (stride in listOf(false, true)) {
                val report = PainReport(PainArea.SHIN, severity, stride)
                val with = PlanEditor.pain(stored, inputs, report, TODAY, imperial = false).checkIn
                assertEquals(with.canApply, with.level != PainLevel.CLEAR, "$severity $stride: ${with.messages}")
                val without = PlanEditor.painWithoutPlan(report, TODAY)
                assertEquals(with.level, without.level)
                assertEquals(with.referral, without.referral)
                assertEquals(with.runToday, without.runToday)
                assertFalse(without.canApply)
            }
        }
        val halt = PlanEditor.painWithoutPlan(PainReport(PainArea.OTHER, PainSeverity.MILD, false, note = "chest pain"), TODAY)
        assertEquals(PainLevel.HALT, halt.level)
        assertFalse(halt.runToday)
    }

    /** The note's words are read as in a check-in: a warning sign stops, whatever injury stands beside it, and an injury does not. */
    @Test
    fun aPainNoteStopsForAWarningSignAndNotForAnInjury() {
        fun level(note: String): PainLevel {
            val report = PainReport(PainArea.KNEE, PainSeverity.MILD, changesStride = false, note = note)
            val without = PlanEditor.painWithoutPlan(report, TODAY).level
            assertEquals(without, PlanEditor.pain(stored, inputs, report, TODAY, imperial = false).checkIn.level, note)
            return without
        }
        val plain = level("")
        listOf("heart attack last night", "injured knee, coughing up blood", "pain down my left arm", "chest discomfort too").forEach {
            assertEquals(PainLevel.HALT, level(it), it)
        }
        listOf("sharp knee pain, injured", "twisted my ankle", "stress fracture?").forEach { assertEquals(plain, level(it), it) }
    }

    @Test
    fun aKeyThatIsNotInThePlanHasNoSession() {
        assertNull(PlanModels.session(plan, inputs.progress, "2020-01-01.0", TODAY, imperial = false))
        assertNull(PlanModels.week(plan, inputs.progress, TODAY, imperial = false, weekNumber = 99))
    }

    private companion object {
        const val TODAY = "2027-01-13"
        const val NOW = "2027-01-13T12:00:00Z"
        val ISO_DATE = Regex("""\d{4}-\d{2}-\d{2}""")
    }
}
