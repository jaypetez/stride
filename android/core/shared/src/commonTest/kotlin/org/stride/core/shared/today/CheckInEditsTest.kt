package org.stride.core.shared.today

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.PlanEditRequest
import org.stride.core.science.plan.PlanEditStatus
import org.stride.core.science.plan.validatePlan
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.golden.goldenDiff
import org.stride.core.shared.golden.readGoldenText
import org.stride.core.shared.plan.AdaptPlan
import org.stride.core.shared.plan.AdaptRows
import org.stride.core.shared.plan.AdaptState
import org.stride.core.shared.plan.CHECK_IN_DAYS
import org.stride.core.shared.plan.EditSave
import org.stride.core.shared.plan.PlanAdapt
import org.stride.core.shared.plan.PlanDayLog
import org.stride.core.shared.plan.PlanEditPreview
import org.stride.core.shared.plan.sources
import org.stride.core.shared.plan.stateOver

/**
 * An edit beside the kept check-ins (IOS-115), as the iOS facade asks for it: with the plan and the rows of
 * check-in-answers.json, which its bridge tests use too. Android's own path to the same rules is in `PlanEditingTest`.
 */
class CheckInEditsTest {
    private val json = Json {
        explicitNulls = false
        encodeDefaults = true
    }
    private val fixture = json.parseToJsonElement(readGoldenText("check-in-answers.json")).jsonObject.getValue("fixture").jsonObject
    private val plan = json.decodeFromJsonElement(TrainingPlan.serializer(), fixture.getValue("plan"))
    private val rows = json.decodeFromJsonElement(AdaptRows.serializer(), fixture.getValue("rows"))
    private val state = json.decodeFromString(AdaptState.serializer(), fixture.getValue("stateJson").jsonPrimitive.content)
    private val savedPlan = AdaptPlan(plan, assertNotNull(state.context), state.adaptation)

    private val none = CheckInAnswers()
    private val fever = none.ill(IllnessKind.SYSTEMIC, DAY, at = 0)
    private val cold = none.ill(IllnessKind.ABOVE_NECK, DAY, at = 0)
    private val cardiac = none.ill(IllnessKind.CARDIAC, DAY, at = 0)
    private val sore = none.sore(PainReport(PainArea.KNEE, PainSeverity.MODERATE, changesStride = false), DAY)
    private val warning = none.sore(PainReport(PainArea.HIP, PainSeverity.MILD, changesStride = false, note = "severe pain at night"), DAY)
    private val move = PlanEditRequest.Move("2027-01-17", "2027-01-16")

    private fun now(day: String) = "${day}T12:00:00Z"

    private fun inputs(day: String, of: AdaptPlan) =
        PlanAdapt.inputs(of.plan, rows.sources(of.plan, day, TimeZone.UTC), day, now(day))

    private fun CheckInAnswers.preview(edit: PlanEditRequest, day: String = DAY, of: AdaptPlan = savedPlan): EditDraft? =
        edited(edit, day, of, inputs(day, of), imperial = false, nowIso = now(day))

    private fun CheckInAnswers.save(draft: EditDraft, saved: AdaptPlan?, day: String, rows: AdaptRows = this@CheckInEditsTest.rows) =
        toSave(draft, saved, saved?.let { PlanAdapt.inputs(it.plan, rows.sources(it.plan, day, TimeZone.UTC), day, now(day)) }, day)

    /** The app was closed in between. */
    private fun CheckInAnswers.restarted() = CheckInAnswers.read(this.stored)

    @Test
    fun withoutACheckInItIsThePlansOwnPreview() {
        val cases = json.parseToJsonElement(readGoldenText("plan-models.json")).jsonObject.getValue("cases").jsonArray
            .map { it.jsonObject }.filter { it.getValue("fn").jsonPrimitive.content == "edit" }
        assertEquals(6, cases.size)
        for (c in cases) {
            val request = json.decodeFromJsonElement(PlanEditRequest.serializer(), c.getValue("input").jsonObject.getValue("request"))
            val preview = assertNotNull(none.preview(request)).preview
            assertEquals(
                emptyList(),
                goldenDiff(c.getValue("output"), json.encodeToJsonElement(PlanEditPreview.serializer(), preview)),
                "$request"
            )
        }
    }

    @Test
    fun noEditWhileTrainingIsStopped() {
        val draft = assertNotNull(none.preview(move))
        val other = assertNotNull(assertNotNull(none.preview(PlanEditRequest.Skip("2027-01-14"))).next)
        val damaged = CheckInAnswers.read("{")
        for (kept in listOf(cardiac, warning, damaged)) {
            for (day in listOf(DAY, "2027-01-14", "2027-02-10")) {
                val later = kept.restarted()
                assertNull(later.preview(move, day), "$day $kept")
                assertNull(later.preview(move, day, other), "another plan ends no stop")
                assertEquals(EditSave.NOTHING_TO_SAVE, later.save(draft, savedPlan, day), "an old preview let a stop pass on $day")
            }
        }
        assertEquals(cardiac.stored, cardiac.withoutIllness("2027-01-14").stored)
        assertNull(damaged.withoutIllness(DAY).withoutPain().preview(move))
        assertNotNull(cardiac.cleared(DAY).preview(move))
        assertNotNull(warning.withoutPain().preview(move))
    }

    @Test
    fun noRunGoesOntoAHeldDay() {
        val until = assertNotNull(fever.state(DAY).hold?.until)
        for ((kept, held) in listOf(fever to until, sore to DAY)) {
            val edits = listOf(
                PlanEditRequest.Move("2027-02-07", held),
                PlanEditRequest.Swap(held, "2027-02-07"),
                PlanEditRequest.AddTuneUp(held, 5_000.0),
                PlanEditRequest.Goal(date = held)
            )
            for (edit in edits) {
                val draft = assertNotNull(kept.preview(edit), "$edit")
                assertEquals(PlanEditStatus.REFUSED, draft.preview.status, "$edit")
                assertTrue(!draft.preview.canApply && draft.preview.message.isNotEmpty() && draft.preview.changes.isEmpty())
                assertNull(draft.preview.alternative)
                assertEquals(EditSave.NOTHING_TO_SAVE, kept.save(draft, savedPlan, DAY), "$edit")
            }
        }
    }

    @Test
    fun aStalePreviewIsNotSaved() {
        val draft = assertNotNull(none.preview(move))
        val next = assertNotNull(draft.next)
        assertEquals(EditSave.SAVE, none.save(draft, savedPlan, DAY))
        assertNotEquals(plan, next.plan)
        assertEquals(EditSave.PLAN_CHANGED, none.save(draft, next, DAY), "another plan")
        assertEquals(EditSave.PLAN_CHANGED, none.save(draft, null, DAY), "no plan")
        assertEquals(EditSave.PLAN_CHANGED, none.save(draft, savedPlan.copy(log = next.log), DAY), "another log")
        for (kept in listOf(cold, fever, sore)) assertEquals(EditSave.PLAN_CHANGED, kept.save(draft, savedPlan, DAY), "$kept")
        // And one made under a check-in that was taken back since.
        val held = assertNotNull(cold.preview(PlanEditRequest.Skip("2027-02-02")))
        assertNotNull(held.next)
        assertEquals(EditSave.PLAN_CHANGED, cold.takenBack(now = 1).save(held, savedPlan, DAY))
    }

    /** By the next day a day it moves is over, and by the next sync a run of today can make two hard days in a row of it. */
    @Test
    fun aPreviewOfAnotherDayOrBeforeARunIsNotSaved() {
        val draft = assertNotNull(none.preview(move))
        assertNotNull(draft.next)
        assertEquals(EditSave.PLAN_CHANGED, none.save(draft, savedPlan, "2027-01-14"))
        assertEquals(EditSave.PLAN_CHANGED, none.save(draft, savedPlan, "2027-01-12"), "a clock that is behind")

        val run = rows.activities.last { it.sport.isRun }
        val synced = rows.copy(activities = rows.activities + run.copy(id = run.id + 1))
        assertEquals(EditSave.PLAN_CHANGED, none.save(draft, savedPlan, DAY, synced), "a run")
        val entry = rows.entries.last { it.planId == plan.id }
        val matched = rows.copy(entries = rows.entries + entry.copy(sessionKey = "$DAY.0", date = DAY, status = "completed"))
        assertEquals(EditSave.PLAN_CHANGED, none.save(draft, savedPlan, DAY, matched), "a run matched")
        val again = rows.copy(entries = rows.entries.map { it.copy(matchedAt = now(DAY)) })
        assertEquals(EditSave.SAVE, none.save(draft, savedPlan, DAY, again), "the same runs matched again")
    }

    /** iOS's own test of a hold saves this change too. */
    @Test
    fun aChangeBesideAFeverIsSaved() {
        val draft = assertNotNull(fever.preview(PlanEditRequest.Days(runDaysPerWeek = 4)))
        assertEquals(EditSave.SAVE, fever.save(draft, savedPlan, DAY), draft.preview.message)
    }

    /** Longer long runs (#1219) wait after a hold, also after a change the runner makes. */
    @Test
    fun anEditKnowsTheLastHeldDay() {
        val goal = plan.goal.copy(preferences = PlanPreferences(extraLongRuns = true))
        val longer = savedPlan.copy(plan = plan.copy(goal = goal))
        val skip = PlanEditRequest.Skip("2027-02-02")
        val until = assertNotNull(cold.lastHeldDay(DAY))
        assertEquals(until, assertNotNull(assertNotNull(cold.preview(skip, of = longer)).next).log?.easedUntil)
        assertNull(assertNotNull(assertNotNull(none.preview(skip, of = longer)).next).log?.easedUntil)
        assertNull(assertNotNull(assertNotNull(cold.preview(skip)).next).log?.easedUntil, "a plan without them")
        // Pain that is over the next day holds nothing any more, and the wait still counts from the day it hurt.
        val next = "2027-01-14"
        val noPain = PainReport(PainArea.KNEE, PainSeverity.NONE, changesStride = false)
        val better = sore.sore(noPain, next)
        assertEquals(emptyList(), better.heldDays(next, plan))
        val draft = assertNotNull(better.preview(skip, next, longer))
        assertEquals(DAY, assertNotNull(draft.next).log?.easedUntil)
        // The saved plan has no such day in its log, and is still the plan the change is for.
        assertEquals(EditSave.SAVE, better.save(draft, longer, next))
        // The same day it corrects the answer: it did not hurt, so there is nothing to wait for.
        val corrected = assertNotNull(sore.sore(noPain, DAY).preview(skip, of = longer))
        assertNull(assertNotNull(corrected.next).log?.easedUntil)
    }

    /** The plan the athlete sees after two changes still tells the first (plan history, week review, export). */
    @Test
    fun aSecondEditOrPainRestKeepsTheFirstInTheHistory() {
        val first = assertNotNull(assertNotNull(none.preview(move)).next)
        val saved = first.stateOver(savedPlan).let { AdaptPlan(first.plan, assertNotNull(it.context), it.adaptation) }
        val change = assertNotNull(saved.log?.lastChange)
        val draft = assertNotNull(none.preview(PlanEditRequest.Skip("2027-01-19"), of = saved))
        assertEquals(EditSave.SAVE, none.save(draft, saved, DAY))
        assertEquals(listOf(change), assertNotNull(draft.next).stateOver(saved).adaptation?.history)

        val report = PainReport(PainArea.KNEE, PainSeverity.MODERATE, changesStride = false)
        val eased = sore.easedToSave(report, DAY, DAY, saved, inputs(DAY, saved), imperial = false, nowIso = now(DAY)).next
        assertEquals(listOf(change), assertNotNull(eased).stateOver(saved).adaptation?.history)
    }

    /** Also what is saved beside a check-in goes into exports, the calendar, the watch and the coach: it names none (ADR 0011). */
    @Test
    fun whatIsSavedPassesTheLimitsAndNamesNoCheckIn() {
        val words = listOf("fever", "illness", "sick", "cold", "knee", "pain", "check-in", "getting well")
        var saved = 0
        for (kept in listOf(none, cold, cold.sore(PainReport(PainArea.KNEE, PainSeverity.MODERATE, changesStride = false), DAY))) {
            for (date in DateKeys.eachDay("2027-01-14", "2027-01-31")) {
                val edits = listOf(
                    PlanEditRequest.Move(date, "2027-02-02"),
                    PlanEditRequest.Swap(date, "2027-02-03"),
                    PlanEditRequest.Shorten(date, 25.0),
                    PlanEditRequest.Skip(date),
                    PlanEditRequest.TimeOff(date, "2027-02-02"),
                    PlanEditRequest.AddTuneUp(date, 5_000.0),
                    PlanEditRequest.Days(runDaysPerWeek = 4)
                )
                for (edit in edits) {
                    val draft = assertNotNull(kept.preview(edit), "$edit")
                    assertTrue(draft.preview.message.isNotEmpty(), "$edit")
                    assertEquals(draft.preview.canApply, draft.next != null, "$edit")
                    val next = draft.next ?: continue
                    assertTrue(validatePlan(next.plan, next.context).valid, "$edit")
                    assertEquals(EditSave.SAVE, kept.save(draft, savedPlan, DAY), "$edit")
                    val text = json.encodeToString(TrainingPlan.serializer(), next.plan) +
                        json.encodeToString(AdaptState.serializer(), AdaptState(next.context, next.log))
                    assertEquals(emptyList(), words.filter { it in text.lowercase() }, "$edit")
                    saved++
                }
            }
        }
        assertTrue(saved > 20, "$saved")
    }

    private fun CheckInAnswers.noted(day: String, log: PlanDayLog = PlanDayLog()) =
        noted(log, this@CheckInEditsTest.savedPlan, inputs(day, this@CheckInEditsTest.savedPlan), day, now(day))

    @Test
    fun theLogTakesTheHeldDaysAndForgetsThem() {
        assertEquals(emptySet(), none.noted(DAY).excused)
        val log = fever.noted(DAY)
        assertEquals(setOf(DAY), log.excused)
        assertEquals(emptySet(), log.takenBack(DAY).excused)
        // The app stayed closed for a day.
        val next = fever.noted("2027-01-15", log).begunOn(DAY)
        assertEquals(setOf(DAY, "2027-01-14", "2027-01-15"), next.excused)
        fun PlanDayLog.on(day: String, all: Boolean) =
            forgetting(this@CheckInEditsTest.savedPlan, inputs(day, this@CheckInEditsTest.savedPlan).progress, day, emptySet(), all)
        assertEquals(next.excused, next.on("2027-01-18", all = false).excused)
        assertEquals(emptySet(), next.on("2027-01-18", all = true).excused)
        assertEquals(emptySet(), next.on(DateKeys.addDays("2027-01-16", CHECK_IN_DAYS), all = false).excused)
        assertEquals(next, next.on("2027-01-01", all = false), "a clock that is behind")
        val text = json.encodeToString(PlanDayLog.serializer(), next)
        assertFalse(IllnessKind.entries.any { it.name.lowercase() in text.lowercase() }, text)
    }

    private companion object {
        const val DAY = "2027-01-13"
    }
}
