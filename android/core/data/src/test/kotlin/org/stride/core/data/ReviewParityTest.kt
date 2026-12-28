package org.stride.core.data

import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.insights.ProgressRepository
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.data.repository.RaceRepository
import org.stride.core.data.repository.RunFeelRepository
import org.stride.core.data.repository.RunReviewRepository
import org.stride.core.data.repository.toConditions
import org.stride.core.database.toEntity
import org.stride.core.database.toModel
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.plan.PainSeverity
import org.stride.core.shared.metrics.MetricRange
import org.stride.core.shared.races.StoredBestEffort
import org.stride.core.shared.review.ReviewRequest
import org.stride.core.shared.review.ReviewSession
import org.stride.core.shared.runs.DurabilityPage
import org.stride.core.shared.today.CheckInAnswers
import org.stride.core.shared.today.DayRequest

/**
 * The week review, running load and durability from Room ([RunReviewRepository], [ProgressRepository]) and from the rows an app
 * hands over at once ([ReviewSession], which the iOS facade reads) are one (IOS-133).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReviewParityTest : PainAppCase() {
    private class Told(val app: suspend PainApp.() -> Unit, val answers: (String) -> CheckInAnswers)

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

    private suspend fun PainApp.session(kept: CheckInAnswers): ReviewSession {
        val db = env.db
        val stored = env.plans.current()
        val request = ReviewRequest(
            day = DayRequest(null, adaptRows(), env.clock.today().toString(), env.clock.nowLocalIso(), "UTC"),
            efforts = db.bestEffortDao().observeAll().first().map {
                StoredBestEffort(
                    it.activityId,
                    it.distance,
                    it.meters,
                    it.timeSec,
                    it.activityName,
                    it.date,
                    it.startDate,
                    it.startOffsetSec
                )
            },
            conditions = db.raceInputDao().allConditions().associate { it.activityId.toString() to it.toConditions() }
        )
        val session =
            ReviewSession(
                request,
                adaptState(stored),
                stored?.plan,
                CheckInAnswers.read(kept.stored),
                imperial = false,
                env.plans.dayLog.first()
            )
        val weeks = listOf(0, -1, -2).flatMap { session.weekRunIds(session.weekBeside(null, it)) }
        for (id in (weeks + session.longRunIds).distinct()) {
            session.addRun(id, db.streamDao().get(id)?.toModel(), db.lapDao().get(id).map { it.toModel() })
        }
        return session
    }

    private suspend fun TestScope.assertSame(app: PainApp, kept: CheckInAnswers, at: String) {
        val env = app.env
        val reviews = reviews(app)
        val progress = ProgressRepository(
            env.insights(UnconfinedTestDispatcher(testScheduler), app.adaptation),
            reviews,
            env.progress,
            env.holder,
            env.prefs,
            env.clock,
            UnconfinedTestDispatcher(testScheduler)
        )
        val session = app.session(kept)
        for (weeks in listOf(0, -1, -2)) {
            val monday = session.weekBeside(null, weeks)
            assertEquals(reviews.observeWeekReview(LocalDate.parse(monday)).first(), session.week(monday).review, "$at, $monday")
            val first = progress.observeFirstWeek().first()
            assertEquals(first != null && first < LocalDate.parse(monday), session.week(monday).hasPrevious)
        }
        for (range in MetricRange.entries) {
            val room = progress.observeRunningLoad(flowOf(range)).first()
            val page = session.runningLoad(range)
            assertEquals(
                room.weeks.map { listOf(it.from, it.to, it.running, it.other) },
                page.weeks.map { listOf(it.from, it.to, it.running, it.other) }
            )
            assertEquals(room.overview?.sentence, page.sentence)
            assertEquals(room.spike?.sentence, page.spike?.sentence, at)
        }
        assertEquals(DurabilityPage.of(progress.observeDurability().first()), session.durability(), at)
    }

    @Test
    fun everyAnswerGivesTheSamePages() {
        val answers = mapOf(
            "nothing" to Told({}, { CheckInAnswers() }),
            "a fever" to Told(
                { adaptation.checkIn(CheckInSymptom.SYSTEMIC) },
                { CheckInAnswers().ill(IllnessKind.SYSTEMIC, it, at = 0) }
            ),
            "a cardiac sign" to Told(
                { adaptation.checkIn(CheckInSymptom.CARDIAC) },
                { CheckInAnswers().ill(IllnessKind.CARDIAC, it, at = 0) }
            ),
            "severe pain" to Told(
                { adaptation.checkInPain(pain(PainSeverity.SEVERE)) },
                { CheckInAnswers().sore(pain(PainSeverity.SEVERE), it, emptyList()).answers }
            )
        )
        var judged = 0
        for ((name, told) in answers) {
            test { app ->
                app.plan()
                val sick = DAY.plusDays(SICK_AFTER)
                app.at(sick)
                val runs = planRuns(app.saved(), before = sick.plusDays(1))
                app.env.db.activityDao().upsert(runs.map { it.toEntity(ZoneOffset.UTC) })
                app.env.progress.refresh()
                told.app(app)
                app.today()
                val kept = told.answers(sick.toString())
                for (n in listOf(0L, 1L, 6L)) {
                    app.at(sick.plusDays(n))
                    app.env.progress.refresh()
                    app.today()
                    assertSame(app, kept, "$name, $n days on")
                }
                if (reviews(app).observeWeekReview(DAY.plusDays(1)).first().keptText != null) judged++
            }
            tmp.root.listFiles().orEmpty().forEach { it.deleteRecursively() }
        }
        assertTrue(judged in 1 until answers.size, "a week with held days is not counted: $judged")
    }

    private companion object {
        /** The Thursday of the plan's first week. */
        const val SICK_AFTER = 4L
    }
}
