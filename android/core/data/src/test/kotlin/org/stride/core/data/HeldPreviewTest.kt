package org.stride.core.data

import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.plan.PlanEditing
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.PlanSaveResult
import org.stride.core.data.plan.over
import org.stride.core.database.toEntity
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.weekDistanceM
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.PlanEditRequest
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.science.plan.planDayDate
import org.stride.core.shared.plan.HeldPlan
import org.stride.core.shared.plan.PlanModels
import org.stride.core.shared.plan.PlanViews

/** While a check-in holds days, the preview of a change says what the screens say of the plan once it is saved. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HeldPreviewTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private suspend fun TestEnv.shown(): HeldPlan {
        val today = clock.today().toString()
        val saved = assertNotNull(plans.current()).plan
        return adaptation.hold.first().over(saved, progress.progress.first(), today, adaptation.todayView()?.plan)
    }

    private fun TrainingPlan.words(): Map<String, String> = weeks.flatMap { w ->
        w.days.map { d ->
            planDayDate(this, w, d) to d.sessions.filter { it.type != WorkoutType.REST }
                .joinToString(" and ") { s -> listOfNotNull(PlanModels.titleOf(s), PlanModels.totalsText(s, false)).joinToString(", ") }
                .ifEmpty { "Rest day" }
        }
    }.toMap()

    private fun TrainingPlan.kmTexts(): Map<Int, String> =
        weeks.associate { it.weekNumber to PlanViews.distanceWithUnit(weekDistanceM(it.days), false, 1) }

    /** A hard session is on one of [dates]. */
    private fun TrainingPlan.hardOn(dates: Set<String>) =
        weeks.any { w -> w.days.any { d -> planDayDate(this, w, d) in dates && d.sessions.any(::isPlannedQuality) } }

    /**
     * Moves the race of an eight-week plan from [race] to [to] on [today], under the check-in [answer] gives, for runners
     * on three to six days a week. At least one of them has a hard session saved on a held day.
     */
    private fun moved(race: String, to: String, today: String, answer: suspend TestEnv.() -> Unit) = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        val editing = PlanEditing(env.plans, env.adaptation, env.progress, env.prefs, env.clock, dispatcher)
        var hard = 0
        for (runDays in 3..6) {
            val why = "$runDays days a week"
            env.at(LocalDate.parse(race).minusWeeks(8).toString())
            val request = PlanRequest(RaceDistance.TEN_K, LocalDate.parse(race), preferences = PlanPreferences(runDaysPerWeek = runDays))
            val plan = assertIs<PlanResult.Created>(env.plans.create(request)).plan
            env.db.activityDao().upsert(planRuns(plan, LocalDate.parse(today)).map { it.toEntity(env.clock.zone()) })
            env.at(today)
            env.progress.refresh()
            env.answer()
            env.at(today)

            val before = env.shown().plan
            val draft = assertNotNull(editing.preview(PlanEditRequest.Goal(date = to)), why)
            assertTrue(draft.preview.canApply, "$why: ${draft.preview.message}")
            val saved = assertIs<PlanSaveResult.Saved>(editing.apply(draft), why).plan
            assertEquals(saved, env.plans.current()?.plan, why)
            assertEquals(to, saved.goal.date, why)
            val shown = env.shown()
            val after = shown.plan

            val old = before.words()
            val now = after.words().filterKeys { it >= today }
            val changed = now.keys.sorted().map { Triple(it, old[it] ?: "Nothing", now.getValue(it)) }.filter { it.second != it.third }
            assertEquals(changed, draft.preview.changes.map { Triple(it.date, it.before, it.after) }, "$why: the days that change")
            val km = after.kmTexts()
            for (w in draft.preview.weeks) {
                assertEquals(km[w.weekNumber], w.afterText, "$why: week ${w.weekNumber}")
                assertTrue(w.beforeText != w.afterText, "$why: week ${w.weekNumber} does not change")
            }
            assertTrue(today in shown.days, "$why: today is held")
            assertTrue(!after.hardOn(shown.days.keys), "$why: nothing hard on a held day")
            if (saved.hardOn(shown.days.keys)) hard++
            env.adaptation.deleteAnswers()
        }
        assertTrue(hard > 0, "no plan had a hard session on a held day")
    }

    private fun TestEnv.at(day: String) {
        clock.instant = Instant.parse("${day}T09:00:00Z")
    }

    @Test
    fun aFeverKeepsHardRunsOutOfThePreview() = moved(race = "2026-06-21", to = "2026-06-19", today = "2026-06-11") {
        at("2026-06-09")
        adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        at("2026-06-11")
        adaptation.checkIn(CheckInSymptom.SYSTEMIC)
    }

    /** The answer is kept beside the plan: the plan itself does not know of it. */
    @Test
    fun mildPainThatIsNotSavedInThePlanDoesToo() = moved(race = "2026-05-01", to = "2026-04-28", today = "2026-04-20") {
        adaptation.checkInPain(PainReport(PainArea.KNEE, PainSeverity.MILD, changesStride = false))
    }
}
