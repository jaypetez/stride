package org.stride.core.data

import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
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
import org.stride.core.model.DailyWellness
import org.stride.core.science.coach.weekDistanceM
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.PlanEditRequest
import org.stride.core.science.plan.asShown
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.science.plan.planDayDate
import org.stride.core.science.plan.planSessions
import org.stride.core.science.util.DateKeys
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
        return adaptation.hold.first().over(saved, progress.done.first().ran, today, adaptation.todayView()?.plan)
    }

    /** Each day by the names the plan's screens show. */
    private fun TrainingPlan.words(): Map<String, String> = asShown(null).weeks.flatMap { w ->
        w.days.map { d ->
            planDayDate(this, w, d) to d.sessions.filter { it.type != WorkoutType.REST }
                .joinToString(" and ") { s -> listOfNotNull(PlanModels.titleOf(s), PlanModels.totalsText(s, false)).joinToString(", ") }
                .ifEmpty { "Rest day" }
        }
    }.toMap()

    /** The distance of the week that ends on [last], [race] taken to be on that day when given; "" without that week. */
    private fun TrainingPlan.km(last: String, race: Double? = null): String {
        val days = weeks.flatMap { w -> w.days.map { planDayDate(this, w, it) to it } }
            .filter { (date, _) -> DateKeys.daysBetween(date, last) in 0..6 }
        val m = days.sumOf { (date, d) -> if (race != null && date == last) race else weekDistanceM(listOf(d)) }
        return if (days.isEmpty()) "" else PlanViews.distanceWithUnit(m, false, 1)
    }

    /**
     * The weeks of [this] and [after] whose distance differs, by number. A race that comes earlier is counted on its new day
     * on both sides, and the weeks end there; else each week is compared with the one of the same number.
     */
    private fun TrainingPlan.weeksUntil(after: TrainingPlan): List<Triple<Int, String, String>> {
        val now = assertNotNull(after.goal.date)
        val earlier = now < assertNotNull(goal.date)
        val race = after.weeks.flatMap { it.days }.first { it.date == now }.let { weekDistanceM(listOf(it)) }
        return (1..maxOf(weeks.size, after.weeks.size)).map { n ->
            val end = after.weeks.find { it.weekNumber == n }?.let { planDayDate(after, it, it.days.last()) }
            val old = weeks.find { it.weekNumber == n }?.let { planDayDate(this, it, it.days.last()) }
            val was = if (earlier) end?.let { km(it, race.takeIf { _ -> end == now }) } else old?.let { km(it) }
            Triple(n, was.orEmpty(), end?.let { after.km(it) }.orEmpty())
        }.filter { it.second != it.third }
    }

    /** A hard session is on one of [dates]. */
    private fun TrainingPlan.hardOn(dates: Set<String>) =
        weeks.any { w -> w.days.any { d -> planDayDate(this, w, d) in dates && d.sessions.any(::isPlannedQuality) } }

    /**
     * Moves the race of an eight-week plan from [race] to [to] on [today], under the check-in [answer] gives, for runners
     * on three to six days a week. Today is held in [heldPlans] of these plans, by default in all. With [hardOnHeld] one of
     * them has a hard session saved on a held day.
     */
    private fun moved(
        race: String,
        to: List<String>,
        today: String,
        heldPlans: IntRange = 4 * to.size..4 * to.size,
        hardOnHeld: Boolean = false,
        answer: suspend TestEnv.() -> Unit
    ) = runTest(UnconfinedTestDispatcher(), timeout = 5.minutes) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        val editing = PlanEditing(env.plans, env.adaptation, env.progress, env.prefs, env.clock, dispatcher)
        var hard = 0
        var held = 0
        for ((runDays, date) in (3..6).flatMap { n -> to.map { n to it } }) {
            val why = "$runDays days a week, to $date"
            env.at(LocalDate.parse(race).minusWeeks(8).toString())
            val request = PlanRequest(RaceDistance.TEN_K, LocalDate.parse(race), preferences = PlanPreferences(runDaysPerWeek = runDays))
            val plan = assertIs<PlanResult.Created>(env.plans.create(request)).plan
            env.db.activityDao().upsert(planRuns(plan, LocalDate.parse(today)).map { it.toEntity(env.clock.zone()) })
            env.at(today)
            env.progress.refresh()
            env.answer()
            env.at(today)

            val drawn = env.shown()
            val before = drawn.plan
            val draft = assertNotNull(editing.preview(PlanEditRequest.Goal(date = date)), why)
            assertTrue(draft.preview.canApply, "$why: ${draft.preview.message}")
            val saved = assertIs<PlanSaveResult.Saved>(editing.apply(draft), why).plan
            assertEquals(saved, env.plans.current()?.plan, why)
            assertEquals(date, saved.goal.date, why)
            val shown = env.shown()
            val after = shown.plan

            val old = before.words()
            val now = after.words().filterKeys { it >= today }
            val changed = now.keys.sorted().map { Triple(it, old[it] ?: "Nothing", now.getValue(it)) }.filter { it.second != it.third }
            // With nothing held the engine also lists a rest day whose reason alone changes.
            val listed = draft.preview.changes.map { Triple(it.date, it.before, it.after) }
                .filter { drawn.days.isNotEmpty() || shown.days.isNotEmpty() || it.second != it.third }
            assertEquals(changed, listed, "$why: the days that change")
            val weeks = draft.preview.weeks.map { Triple(it.weekNumber, it.beforeText.orEmpty(), it.afterText.orEmpty()) }
            assertEquals(before.weeksUntil(after), weeks, "$why: the weeks that change")
            if (today in shown.days) held++
            assertTrue(!after.hardOn(shown.days.keys), "$why: nothing hard on a held day")
            if (saved.hardOn(shown.days.keys)) hard++
            env.adaptation.deleteAnswers()
        }
        assertTrue(held in heldPlans, "today is held in $held plans")
        assertTrue(!hardOnHeld || hard > 0, "no plan had a hard session on a held day")
    }

    private fun TestEnv.at(day: String) {
        clock.instant = Instant.parse("${day}T09:00:00Z")
    }

    @Test
    fun aFeverKeepsHardRunsOutOfThePreview() = moved("2026-06-21", listOf("2026-06-19"), "2026-06-11", hardOnHeld = true) {
        at("2026-06-09")
        adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        at("2026-06-11")
        adaptation.checkIn(CheckInSymptom.SYSTEMIC)
    }

    /** The answer is kept beside the plan: the plan itself does not know of it. */
    @Test
    fun mildPainThatIsNotSavedInThePlanDoesToo() = moved("2026-05-01", listOf("2026-04-28"), "2026-04-20", hardOnHeld = true) {
        adaptation.checkInPain(PainReport(PainArea.KNEE, PainSeverity.MILD, changesStride = false))
    }

    /** The race some days away, one, two and six days later and one and two days earlier. */
    private fun aroundTheRace(today: String = "2026-05-21", heldPlans: IntRange = 20..20, answer: suspend TestEnv.() -> Unit) = moved(
        race = RACE,
        to = listOf("2026-05-29", "2026-05-30", "2026-06-03", "2026-05-27", "2026-05-26"),
        today = today,
        heldPlans = heldPlans,
        answer = answer
    )

    @Test
    fun theRaceCountsOnceInEachWeekDuringACheckIn() = aroundTheRace {
        adaptation.checkInPain(PainReport(PainArea.KNEE, PainSeverity.MILD, changesStride = false))
    }

    /** On a day with a hard session for some of the runners, which low readiness swaps for an easy run. */
    @Test
    fun theRaceCountsOnceInEachWeekOnLowReadiness() = aroundTheRace(today = "2026-05-19", heldPlans = 1..20) {
        badMornings()
    }

    /** Six usual weeks, then a bad morning today and on the two days before it: readiness is low. */
    private suspend fun TestEnv.badMornings() {
        val days = (0L..42L).map {
            val usual = if (it % 2 == 0L) 47 else 49
            DailyWellness(clock.today().minusDays(it).toString(), restingHr = if (it < 3) 64 else usual)
        }
        db.wellnessDao().upsert(days.map { it.toEntity() })
    }

    /** Nothing is held: these are the engine's own numbers, by the same rule. */
    @Test
    fun theRaceCountsOnceInEachWeekForAHealthyRunner() = aroundTheRace(heldPlans = 0..0) {}

    /** A run left out on a day the fever rests anyway: the sheet says so instead of showing nothing. */
    @Test
    fun aChangeThatIsNotSeenYetSaysSo() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        val editing = PlanEditing(env.plans, env.adaptation, env.progress, env.prefs, env.clock, dispatcher)
        env.at("2026-04-02")
        val plan = assertIs<PlanResult.Created>(env.plans.create(PlanRequest(RaceDistance.TEN_K, LocalDate.parse(RACE)))).plan
        val run = planSessions(plan).first { it.date >= "2026-05-04" }.date
        env.at(run)
        env.adaptation.checkIn(CheckInSymptom.SYSTEMIC)

        val draft = assertNotNull(editing.preview(PlanEditRequest.Skip(run)))
        assertTrue(draft.preview.canApply, draft.preview.message)
        assertEquals(emptyList(), draft.preview.changes)
        assertEquals("The days you see stay the same for now.", draft.preview.notes.first())
    }

    /**
     * The changes a pain check-in lists on a day something else already holds or eases, under [first], for runners on three
     * to six days a week: what the screens said before the answer and what they say once the eased plan is saved. [unsaved]
     * is answered after the first side is noted, so nothing of it may be in the list.
     */
    private fun painList(
        today: String,
        unsaved: suspend TestEnv.() -> Unit = {},
        first: suspend TestEnv.() -> Unit
    ) = runTest(UnconfinedTestDispatcher(), timeout = 5.minutes) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        val editing = PlanEditing(env.plans, env.adaptation, env.progress, env.prefs, env.clock, dispatcher)
        var listed = 0
        for ((runDays, severity) in (3..6).flatMap { n -> PainSeverity.entries.filter { it != PainSeverity.NONE }.map { n to it } }) {
            val why = "$runDays days a week, $severity pain"
            env.at(LocalDate.parse(RACE).minusWeeks(8).toString())
            val request = PlanRequest(RaceDistance.TEN_K, LocalDate.parse(RACE), preferences = PlanPreferences(runDaysPerWeek = runDays))
            val plan = assertIs<PlanResult.Created>(env.plans.create(request)).plan
            env.db.activityDao().upsert(planRuns(plan, LocalDate.parse(today)).map { it.toEntity(env.clock.zone()) })
            env.at(today)
            env.progress.refresh()
            env.first()
            env.at(today)

            val before = env.shown().plan.words()
            env.unsaved()
            env.at(today)
            val draft = env.today(editing = editing).checkInPain(PainReport(PainArea.KNEE, severity, changesStride = false))
            if (!draft.checkIn.canApply) continue
            val saved = assertIs<PlanSaveResult.Saved>(editing.apply(draft), why).plan
            assertEquals(saved, env.plans.current()?.plan, why)
            val after = env.shown().plan.words().filterKeys { it >= today }

            val changed = after.keys.sorted().map { Triple(it, before[it] ?: "Nothing", after.getValue(it)) }
                .filter { it.second != it.third }
            assertEquals(changed, draft.checkIn.changes.map { Triple(it.date, it.before, it.after) }, "$why: the days that change")
            listed += changed.size
            env.adaptation.deleteAnswers()
        }
        assertTrue(listed > 0, "no answer changed a day")
    }

    @Test
    fun aPainCheckInListsNoRunOnADayAFeverRests() = painList("2026-05-10") { adaptation.checkIn(CheckInSymptom.SYSTEMIC) }

    /** The pain came first and was not saved into the plan, then the fever, then the pain is answered again. */
    @Test
    fun aPainCheckInListsNoRunOnADayALaterFeverRests() = painList(
        today = "2026-05-10",
        unsaved = {
            adaptation.deleteCheckIn()
            adaptation.checkInPain(PainReport(PainArea.KNEE, PainSeverity.MILD, changesStride = false))
            adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        }
    ) { adaptation.checkIn(CheckInSymptom.SYSTEMIC) }

    /** Severe pain yesterday that was never saved into the plan: today's answer replaces it, and the list starts from the plan. */
    @Test
    fun aPainCheckInLeavesAnOlderUnsavedAnswerOutOfItsList() = painList(
        today = "2026-05-10",
        unsaved = {
            at("2026-05-09")
            adaptation.checkInPain(PainReport(PainArea.KNEE, PainSeverity.SEVERE, changesStride = false))
        }
    ) {}

    /** Training is stopped, so there is no run to list. */
    @Test
    fun aPainCheckInListsNothingWhileTrainingIsStopped() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.at("2026-04-02")
        assertIs<PlanResult.Created>(env.plans.create(PlanRequest(RaceDistance.TEN_K, LocalDate.parse(RACE))))
        env.adaptation.checkIn(CheckInSymptom.CARDIAC)

        val advice = env.today().checkInPain(PainReport(PainArea.KNEE, PainSeverity.MILD, changesStride = false)).checkIn
        assertEquals(emptyList(), advice.changes)
        assertEquals(emptyList(), advice.weeks)
    }

    @Test
    fun aPainCheckInListsWhatLowReadinessLeavesOfToday() = painList("2026-05-19") { badMornings() }

    @Test
    fun aPainCheckInWithNothingElseHeldListsTheSavedPlan() = painList("2026-05-10") {}

    private companion object {
        const val RACE = "2026-05-28"
    }
}
