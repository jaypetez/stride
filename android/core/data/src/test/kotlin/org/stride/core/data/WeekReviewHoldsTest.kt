package org.stride.core.data

import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.plan.PlanSaveResult
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.data.repository.RaceRepository
import org.stride.core.data.repository.RunFeelRepository
import org.stride.core.data.repository.RunReviewRepository
import org.stride.core.database.toEntity
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.planSessions
import org.stride.core.shared.review.WeekReviewModel
import org.stride.core.shared.today.PAUSED_FOR_NOW

/** #1226: next week in the week review is the plan as the check-ins leave it, as the Plan tab shows it. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WeekReviewHoldsTest : PainAppCase() {
    private fun TestScope.reviews(app: PainApp): RunReviewRepository {
        val d: CoroutineDispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = app.env
        return RunReviewRepository(
            ActivityRepository(env.holder),
            RaceRepository(env.holder, env.clock, d),
            RunFeelRepository(env.holder, env.clock, d),
            env.plans,
            env.progress,
            app.adaptation,
            env.holder,
            env.prefs,
            env.clock,
            d
        )
    }

    /** The review of the week ending on [sunday]. */
    private suspend fun RunReviewRepository.week(sunday: LocalDate): WeekReviewModel = observeWeekReview(sunday.minusDays(6)).first()

    private fun TrainingPlan.titles(): Map<String, String> = planSessions(this).associate { it.key to it.session.title }

    /** Every session named for next week is one the Plan tab shows, with its title there. */
    private suspend fun PainApp.assertAsShown(review: WeekReviewModel) {
        val shown = shown().plan.titles()
        review.nextSessions.forEach { assertEquals(shown[it.key], it.title, it.date) }
    }

    /** A saved plan, on the Sunday before a week the review names sessions of. */
    private suspend fun TestScope.sunday(app: PainApp): LocalDate {
        app.plan()
        val sunday = DAY.plusWeeks(1)
        app.at(sunday)
        assertTrue(reviews(app).week(sunday).nextSessions.isNotEmpty(), "a week with sessions")
        return sunday
    }

    @Test
    fun aFeverReachesIntoNextWeek() = test { app ->
        val sunday = sunday(app)
        val before = reviews(app).week(sunday)
        app.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        assertNotEquals(app.saved().titles(), app.shown().plan.titles(), "the fever changes days of the plan")
        val review = reviews(app).week(sunday)
        app.assertAsShown(review)
        assertNotEquals(before.nextSessions, review.nextSessions)
        assertNoWords(review)
    }

    @Test
    fun painNotSavedInThePlanReachesIntoNextWeek() = test { app ->
        val sunday = sunday(app)
        app.adaptation.checkInPain(pain(PainSeverity.SEVERE).copy(since = sunday.toString()))
        val review = reviews(app).week(sunday)
        app.assertAsShown(review)
        assertNoWords(review)
    }

    @Test
    fun noSessionsWhileTrainingIsStopped() = test { app ->
        val sunday = sunday(app)
        app.adaptation.checkIn(CheckInSymptom.CARDIAC)
        assertTrue(app.shown().stopped)
        val review = reviews(app).week(sunday)
        assertEquals(emptyList(), review.nextSessions)
        assertNull(review.nextWeekDistanceText)
        assertEquals(PAUSED_FOR_NOW, review.nextWeekNote)
        assertNoWords(review)
    }

    /** Once the eased plan is saved, "What changed in your plan" does not say why either. */
    @Test
    fun painSavedInThePlanIsNotNamed() = test { app ->
        val sunday = sunday(app)
        app.adaptation.checkInPain(pain(PainSeverity.SEVERE).copy(since = sunday.toString()))
        assertIs<PlanSaveResult.Saved>(app.editing.applyKeptPain())
        val review = reviews(app).week(sunday)
        assertTrue(review.planChanges.isNotEmpty(), "the change is listed")
        app.assertAsShown(review)
        assertNoWords(review)
    }

    /** An open page follows the answers: held, stopped, and as saved again. */
    @Test
    fun anOpenPageFollowsTheAnswers() = test { app ->
        val sunday = sunday(app)
        val open = MutableStateFlow<WeekReviewModel?>(null)
        val page = backgroundScope.launch { reviews(app).observeWeekReview(sunday.minusDays(6)).collect { open.value = it } }
        val saved = open.filterNotNull().first()
        app.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        open.filterNotNull().first { it.nextSessions != saved.nextSessions && it.nextWeekNote == null }
        app.adaptation.checkIn(CheckInSymptom.CARDIAC)
        open.filterNotNull().first { it.nextWeekNote == PAUSED_FOR_NOW }
        assertTrue(app.adaptation.confirmClearedByClinician())
        open.filterNotNull().first { it.nextWeekNote == null && it.nextSessions == saved.nextSessions }
        page.cancel()
    }

    /** The week that is over is the same whatever holds now. */
    @Test
    fun theWeekThatIsOverKeepsItsNumbers() = test { app ->
        val plan = app.plan()
        val sunday = DAY.plusWeeks(1)
        val monday = sunday.plusDays(1)
        app.env.db.activityDao().upsert(planRuns(plan, before = monday).map { it.toEntity(app.env.clock.zone()) })
        app.at(monday)
        app.env.progress.refresh()
        fun WeekReviewModel.past() = copy(nextSessions = emptyList(), nextWeekDistanceText = null, nextWeekNote = null)
        val before = reviews(app).week(sunday)
        assertTrue(before.keySessions.isNotEmpty() && before.tiles.any { it.plannedText != null })
        for (symptom in listOf(CheckInSymptom.SYSTEMIC, CheckInSymptom.CARDIAC)) {
            app.adaptation.checkIn(symptom)
            assertEquals(before.past(), reviews(app).week(sunday).past(), symptom.name)
        }
    }

    /** The page's own words; a plan always says some of them, but not here. */
    private fun assertNoWords(review: WeekReviewModel) {
        assertNull(HEALTH_WORDS.find(review.toString())?.value)
    }

    private companion object {
        val HEALTH_WORDS = Regex("(?i)\\b(pain|knee|hurts?|injur\\w*|ill|illness|sick|fever|chest|cardiac|symptoms?)\\b")
    }
}
