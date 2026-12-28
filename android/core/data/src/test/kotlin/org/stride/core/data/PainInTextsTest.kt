package org.stride.core.data

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.export.DataExporter
import org.stride.core.data.plan.KeptPain
import org.stride.core.data.plan.ManualReplanResult
import org.stride.core.data.plan.PlanSaveResult
import org.stride.core.data.plan.UndoResult
import org.stride.core.data.plan.painStages
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.shared.export.DataExport
import org.stride.core.shared.export.ExportedPlan
import org.stride.core.shared.plan.AdaptationKind
import org.stride.core.shared.plan.AppliedAdaptation
import org.stride.core.shared.plan.PlanModels
import org.stride.core.shared.today.AfterDeleting
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.DeletedAnswers

/** What the stored plan and the export say of a pain answer, and that deleting it takes every word of it out. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PainInTextsTest : PainAppCase() {
    /** What the export says of the plan. */
    private suspend fun PainApp.exportedPlan(): JsonObject {
        val exporter = DataExporter(env.holder, env.prefs, env.clock, env.plans, env.progress, UnconfinedTestDispatcher())
        return Json.parseToJsonElement(exporter.exportJson()).jsonObject.getValue("plan").jsonObject
    }

    /** The plan's days, all but the words. */
    private fun TrainingPlan.days() = weeks.flatMap { w -> w.days.flatMap { d -> d.sessions.map { it.copy(rationale = "") } } }

    @Test
    fun theExportOfAnEasedPlanDoesNotSayWhy() = test(timeout = 3.minutes) { app ->
        for (severity in listOf(PainSeverity.MILD, PainSeverity.MODERATE, PainSeverity.SEVERE)) {
            app.env.plans.delete()
            app.plan()
            app.adaptation.checkInPain(pain(severity))
            assertIs<PlanSaveResult.Saved>(app.editing.applyKeptPain(), "$severity")
            val saved = app.saved()
            assertEquals("Knee pain check-in", saved.replanReason, "the runner's own plan says why")

            val exported = app.exportedPlan()
            assertNoPain(exported.toString(), "$severity")
            val plan = exported.getValue("plan").jsonObject
            assertEquals("Check-in", plan.getValue("replanReason").jsonPrimitive.content)
            val holds = plan.getValue("holds").jsonArray.map { it.jsonObject }
            assertEquals(
                saved.holds?.map { it.from to it.to },
                holds.map { it.getValue("from").jsonPrimitive.content to it.getValue("to").jsonPrimitive.content }
            )
            assertTrue(holds.none { "cause" in it }, "$severity")
            val read = DataExport.JSON.decodeFromJsonElement(ExportedPlan.serializer(), exported)
            assertEquals(saved.days(), read.plan.days(), "$severity: the eased days are exported as they are")
            assertEquals(saved, app.saved(), "an export changes nothing")
        }
    }

    @Test
    fun deletingTheAnswerTakesItOutOfThePlanAndLeavesTheEasedDays() = test { app ->
        app.plan()
        app.adaptation.checkInPain(pain(PainSeverity.SEVERE))
        assertIs<PlanSaveResult.Saved>(app.editing.applyKeptPain())
        val eased = app.saved()
        // Another change on top: the kept revision and the log's history name the pain too.
        val stored = assertNotNull(app.env.plans.current())
        val change = AppliedAdaptation("edit:later", AdaptationKind.MANUAL, DAY.toString(), 3, listOf("Moved a run."))
        val next = stored.copy(
            plan = eased.copy(revision = 3, replanReason = "Moved a run."),
            adaptation = assertNotNull(stored.adaptation).copy(lastChange = change)
        )
        assertTrue(app.env.plans.update(stored, next, revision = true))
        val before = assertNotNull(app.env.plans.current())
        assertTrue("Knee pain" in before.toString())

        assertTrue(app.adaptation.deletePain())

        val after = assertNotNull(app.env.plans.current())
        // The holds keep their cause: the engine needs it.
        assertNoPain(after.toString().replace("cause=PAIN", ""), "nothing stored says it")
        assertEquals(before.plan.days(), after.plan.days(), "the eased days stay")
        assertEquals(before.plan.painStages(), after.plan.painStages(), "the engine still finds its holds")
        assertEquals(true, after.plan.holds?.all { it.unnamed == true })
        assertEquals(before.previous?.plan?.days(), after.previous?.plan?.days())
        assertEquals("Moved a run.", after.plan.replanReason)
        assertEquals(listOf(listOf("Check-in")), after.adaptation?.history?.map { it.reasons })
        assertNoPain(app.exportedPlan().toString(), "nor the export")

        assertIs<UndoResult.Restored>(app.editing.undo())
        assertEquals("Check-in", app.saved().replanReason, "an undo does not bring it back")
    }

    /** Deleting the answer only takes words out of the plan: the change is still the same, and its Undo works. */
    @Test
    fun theUndoOfferedBeforeTheAnswerWasDeletedStillWorks() = test { app ->
        app.plan()
        app.adaptation.checkInPain(pain(PainSeverity.SEVERE))
        val eased = assertIs<PlanSaveResult.Saved>(app.editing.applyKeptPain()).plan
        assertTrue(app.adaptation.deletePain())
        assertNotEquals(eased, app.saved())
        assertIs<UndoResult.Restored>(app.editing.undo(eased))
    }

    /** What the plan screen says beside each day the plan holds. */
    private fun TrainingPlan.notes(): List<String> = weeks.mapNotNull {
        PlanModels.week(this, null, DAY.toString(), imperial = false, weekNumber = it.weekNumber)
    }.flatMap { it.days }.mapNotNull { it.note }

    @Test
    fun noRePlanWritesThePainBackOnceTheAnswerIsDeleted() = test(timeout = 3.minutes) { app ->
        for (severity in listOf(PainSeverity.MILD, PainSeverity.MODERATE, PainSeverity.SEVERE)) {
            app.env.plans.delete()
            app.at(DAY)
            app.plan()
            app.adaptation.checkInPain(pain(severity))
            assertIs<PlanSaveResult.Saved>(app.editing.applyKeptPain(), "$severity")
            assertTrue(app.saved().notes().all { "pain" in it }, "$severity: until then the plan says why")
            val stages = app.saved().painStages()

            assertTrue(app.adaptation.deletePain())
            val words = app.saved().notes()
            assertTrue(words.isNotEmpty() && words.all { it in setOf("Resting", "Easy return") }, "$severity: $words")

            app.at(DAY.plusDays(1))
            assertIs<ManualReplanResult.Replanned>(app.adaptation.replanNow(), "$severity")
            val again = app.saved()
            assertNoPain(app.env.plans.current().toString().replace("cause=PAIN", ""), "$severity: re-planned")
            assertTrue(again.notes().isNotEmpty(), "$severity: the days are still held")
            again.notes().forEach { assertNoPain(it, "$severity: the plan screen") }
            assertEquals(stages, again.painStages(), "$severity: the same holds")
            generateSequence(app.env.clock.today()) { it.plusDays(1) }
                .takeWhile { it.toString() <= stages.maxOf { s -> s.to } }
                .forEach { d -> assertFalse(again.on(d).any(::isPlannedQuality), "$severity: $d is still eased") }
        }
    }

    @Test
    fun aPlanWithoutPainHasOnlyItsOwnWords() = test { app ->
        app.plan()
        assertNoPain(app.storedText(), "stored")
        assertNoPain(app.exportedPlan().toString(), "exported")
    }

    @Test
    fun noPainTakesTheAnswerOutOfThePlanAndLeavesTheEasedDays() = test { app ->
        app.plan()
        app.adaptation.checkInPain(pain(PainSeverity.SEVERE))
        assertIs<PlanSaveResult.Saved>(app.editing.applyKeptPain())
        // A second eased plan, so the kept revision names the pain too.
        app.adaptation.checkInPain(pain(PainSeverity.SEVERE).copy(area = PainArea.SHIN))
        val stored = assertNotNull(app.env.plans.current())
        assertTrue(app.env.plans.update(stored, stored.copy(plan = stored.plan.copy(revision = 3)), revision = true))
        val before = assertNotNull(app.env.plans.current())
        assertTrue("Knee pain" in before.toString())

        app.adaptation.checkInPain(pain(PainSeverity.NONE))

        val after = assertNotNull(app.env.plans.current())
        assertNoPain(app.storedText(), "nothing stored says it")
        assertNoPain(app.exportedPlan().toString(), "nor the export")
        assertEquals(before.plan.days(), after.plan.days(), "the eased days stay")
        assertEquals(before.plan.painStages(), after.plan.painStages(), "and so do the holds")
        assertEquals(true, after.plan.holds?.all { it.unnamed == true })
        assertEquals(CheckInPhase.REST, app.hold().painPhase, "today is still held")
        assertNull(app.hold().pain)
        assertNull(app.hold().deletable, "nothing is left to delete")
    }

    /** "No pain" from before it took the words out: the answer is gone, and what the plan says of it can still be deleted. */
    @Test
    fun whatAPlanSaysOfAnAnswerThatIsGoneCanBeDeleted() = test { app ->
        app.plan()
        app.adaptation.checkInPain(pain(PainSeverity.MODERATE))
        assertIs<PlanSaveResult.Saved>(app.editing.applyKeptPain())
        val days = app.saved().days()
        app.store.writePain(KeptPain.None, demo = app.env.holder.isDemo)
        assertNull(app.hold().pain)
        assertEquals(DeletedAnswers(AfterDeleting.SAME_RUNS, strengthReturns = false), app.hold().deletable)
        assertEquals(app.hold().deletable, app.adaptation.holdToday().deletable)
        assertTrue(app.adaptation.deleteAnswers())
        assertNoPain(app.storedText(), "the plan")
        assertEquals(days, app.saved().days())
        assertNull(app.hold().deletable)

        app.env.plans.delete()
        app.plan()
        app.adaptation.checkInPain(pain(PainSeverity.MODERATE))
        assertIs<PlanSaveResult.Saved>(app.editing.applyKeptPain())
        assertTrue(app.editing.delete())
        app.store.writePain(KeptPain.None, demo = app.env.holder.isDemo)
        assertNotNull(app.hold().deletable, "a deleted plan can come back")
        assertTrue(app.adaptation.deletePain())
        assertNotNull(app.editing.restoreDeleted())
        assertNoPain(app.storedText(), "the plan that came back")
        assertFalse(app.adaptation.deletePain(), "once")
    }

    @Test
    fun aDeletedPlanForgetsThePainWithTheAnswer() = test { app ->
        app.plan()
        app.adaptation.checkInPain(pain(PainSeverity.MODERATE))
        assertIs<PlanSaveResult.Saved>(app.editing.applyKeptPain())
        val eased = app.saved()
        assertTrue(app.editing.delete())
        assertTrue(app.adaptation.deletePain())
        val restored = assertNotNull(app.editing.restoreDeleted())
        assertEquals("Check-in", restored.replanReason)
        assertEquals(eased.days(), restored.days())
        assertNoPain(app.env.plans.current().toString().replace("cause=PAIN", ""), "restored")
    }
}
