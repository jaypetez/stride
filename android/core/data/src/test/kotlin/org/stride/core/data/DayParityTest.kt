package org.stride.core.data

import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.plan.StoredPlan
import org.stride.core.data.plan.toAdapt
import org.stride.core.data.readiness.toAdaptRow
import org.stride.core.data.readiness.toScience
import org.stride.core.database.entity.SelfReportEntity
import org.stride.core.database.toEntity
import org.stride.core.database.toModel
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.DailyWellness
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.shared.metrics.PlanOverrideRow
import org.stride.core.shared.metrics.PlanProgressRow
import org.stride.core.shared.metrics.RaceResultValues
import org.stride.core.shared.plan.AdaptActivityLoad
import org.stride.core.shared.plan.AdaptRows
import org.stride.core.shared.plan.AdaptState
import org.stride.core.shared.plan.AdaptWellnessRow
import org.stride.core.shared.plan.PlanAdapt
import org.stride.core.shared.plan.sources
import org.stride.core.shared.today.CheckInAnswers
import org.stride.core.shared.today.DayPicture
import org.stride.core.shared.today.DayRequest
import org.stride.core.shared.today.DaySession
import org.stride.core.shared.today.TodayAnswerKind

/**
 * Today on Android ([org.stride.core.data.today.TodayRepository], over Room) and the day an app builds from the same rows
 * ([DaySession], which the iOS facade reads) are one: over the demo season, for every answer, on the days after it. The
 * adaptive plan decides the same from both too (IOS-116).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DayParityTest : PainAppCase() {
    private class Told(val app: suspend PainApp.() -> Unit, val answers: (String) -> CheckInAnswers)

    private val nothing = Told({}, { CheckInAnswers() })

    private val answers: Map<String, Told> = mapOf(
        "nothing" to nothing,
        "a head cold" to ill(CheckInSymptom.ABOVE_NECK, IllnessKind.ABOVE_NECK),
        "a fever" to ill(CheckInSymptom.SYSTEMIC, IllnessKind.SYSTEMIC),
        "a cardiac sign" to ill(CheckInSymptom.CARDIAC, IllnessKind.CARDIAC),
        "mild pain" to sore(PainSeverity.MILD),
        "severe pain" to sore(PainSeverity.SEVERE),
        "tired" to Told({ tired() }, { CheckInAnswers() }),
        "a head cold, and the runner feels great" to Told(
            {
                adaptation.checkIn(CheckInSymptom.ABOVE_NECK)
                env.db.selfReportDao().upsert(SelfReportEntity(env.clock.today().toString(), 5, 1, 1, ""))
            },
            { CheckInAnswers().ill(IllnessKind.ABOVE_NECK, it, at = 0) }
        )
    )

    private fun ill(symptom: CheckInSymptom, kind: IllnessKind) =
        Told({ adaptation.checkIn(symptom) }, { CheckInAnswers().ill(kind, it, at = 0) })

    private fun sore(severity: PainSeverity) =
        Told({ adaptation.checkInPain(pain(severity)) }, { CheckInAnswers().sore(pain(severity), it, emptyList()).answers })

    private suspend fun PainApp.tired() {
        val day = env.clock.today().toString()
        env.db.wellnessDao().upsert(listOf(DailyWellness(day, restingHr = 70, hrvLastNightMs = 22.0, sleepSec = 14_400).toEntity()))
    }

    /** The next case is a new install. */
    private fun startOver() = tmp.root.listFiles().orEmpty().forEach { it.deleteRecursively() }

    /** Every row the loop and Today read, as an app hands them over. */
    private suspend fun PainApp.rows(): AdaptRows {
        val db = env.db
        val planId = env.plans.current()?.plan?.id.orEmpty()
        val wellness = db.wellnessDao().between("0000-01-01", "9999-12-31").map { it.toModel() }
        return AdaptRows(
            activities = db.activityDao().allChronological().map { it.toModel() },
            profile = env.prefs.current().profile,
            entries = db.planProgressDao().entries(planId).map {
                PlanProgressRow(
                    it.planId, it.sessionKey, it.date, it.sessionIndex, it.status, it.activityId, it.actualDistanceM,
                    it.actualDurationSec, it.actualPaceSecPerKm, it.matchedAt, it.overridden
                )
            },
            overrides = db.planProgressDao().overrides(planId).map { PlanOverrideRow(it.planId, it.sessionKey, it.action, it.setAt) },
            races = db.raceDao().allResults().map {
                RaceResultValues(
                    it.activityId, it.date, it.startDate, it.startEpochSec, it.name, it.sport, it.distanceM, it.movingTimeSec,
                    it.elapsedTimeSec, it.vdot, it.score, it.isRace, it.reasons, it.detectedAt
                )
            },
            wellness = wellness.mapNotNull { w -> w.restingHr?.let { AdaptWellnessRow(w.date, it) } },
            dailyLoads = db.metricsDao().allDailyLoads().map { it.toAdaptRow() },
            recovery = wellness,
            loads = db.metricsDao().allActivityMetrics().map { AdaptActivityLoad(it.activityId, it.load, it.loadMethod) },
            selfReports = db.selfReportDao().between("0000-01-01", "9999-12-31").map { it.toScience() }
        )
    }

    private fun state(stored: StoredPlan?) = AdaptState(stored?.context, stored?.adaptation)

    private suspend fun PainApp.shared(kept: CheckInAnswers): DayPicture {
        val stored = env.plans.current()
        val request = DayRequest(
            stateJson = null,
            rows = rows(),
            today = env.clock.today().toString(),
            now = env.clock.nowLocalIso(),
            zone = "UTC"
        )
        // From the texts, as an app that was closed in between has them.
        val session = DaySession(request, state(stored), stored?.plan, CheckInAnswers.read(kept.stored), imperial = false)
        session.streamIds.forEach { id -> env.db.streamDao().get(id)?.toModel()?.let(session::addStreams) }
        return session.picture
    }

    private suspend fun PainApp.assertSame(kept: CheckInAnswers, at: String): DayPicture {
        val android = today().day
        val shared = shared(kept)
        assertEquals(android.answer, shared.answer, at)
        assertEquals(android.week, shared.week, at)
        assertEquals(android.readiness, shared.readiness, at)
        assertEquals(android.weekPlan, shared.weekPlan, at)
        assertEquals(android.shownPlan, shared.shownPlan, at)
        assertEquals(android.shownData.nextWorkout, shared.shownData.nextWorkout, at)
        assertEquals(android.shownData.plan, shared.shownData.plan, at)
        assertEquals(android.shownView, shared.shownView, at)
        assertEquals(android.watchWeek, shared.watchWeek, at)
        assertEquals(android.planWeek(), shared.planWeek(), at)
        assertEquals(android.painHold to android.painUntil, shared.painHold to shared.painUntil, at)
        assertEquals(android.raceRun to android.askIfDone, shared.raceRun to shared.askIfDone, at)
        return shared
    }

    @Test
    fun everyAnswerGivesTheSameDayWithAPlan() {
        val kinds = mutableSetOf<TodayAnswerKind>()
        var eased = false
        for ((name, told) in answers) {
            test { app ->
                val plan = app.plan()
                val runs = plan.weeks.flatMap { it.days }.filter { d -> d.sessions.any { it.type != WorkoutType.REST } }
                val run = LocalDate.parse(runs.first().date)
                val rest = LocalDate.parse(plan.weeks.first().days.first { d -> d.sessions.all { it.type == WorkoutType.REST } }.date)
                for (day in listOf(DAY.plusDays(1), run, rest).distinct().sorted()) {
                    app.at(day)
                    kinds += app.assertSame(CheckInAnswers(), "$name, before it on $day").answer.kind
                }
                val from = listOf(run, rest).max()
                told.app(app)
                val kept = told.answers(from.toString())
                for (n in 0L..5L) {
                    app.at(from.plusDays(n))
                    val shown = app.assertSame(kept, "$name, $n days on")
                    kinds += shown.answer.kind
                    if (shown.answer.change != null) eased = true
                }
            }
            startOver()
        }
        assertTrue(kinds.containsAll(setOf(TodayAnswerKind.SESSION, TodayAnswerKind.REST, TodayAnswerKind.HALTED)), "$kinds")
        assertTrue(eased)
    }

    @Test
    fun everyAnswerGivesTheSameDayWithoutAPlan() {
        for ((name, told) in answers) {
            test { app ->
                told.app(app)
                for (n in 0L..4L) {
                    app.at(DAY.plusDays(n))
                    app.assertSame(told.answers(DAY.toString()), "$name, no plan, $n days on")
                }
            }
            startOver()
        }
    }

    /** The adaptive plan reads the same readiness and running load from the rows as from Room. */
    @Test
    fun theAdaptivePlanDecidesTheSame() {
        for ((name, told) in listOf("nothing" to nothing, "tired" to answers.getValue("tired"))) {
            test { app ->
                val plan = app.plan()
                val hard = LocalDate.parse(plan.weeks.flatMap { it.days }.first { d -> d.sessions.any(::isPlannedQuality) }.date)
                for (day in listOf(DAY.plusDays(2), hard)) {
                    app.at(day)
                    told.app(app)
                    val stored = requireNotNull(app.env.plans.current()).toAdapt()
                    val room = app.adaptation.inputs(stored.plan)
                    val today = day.toString()
                    val now = "${today}T09:00:00Z"
                    val sources = app.rows().sources(stored.plan, today, kotlinx.datetime.TimeZone.UTC)
                    val rows = PlanAdapt.inputs(stored.plan, sources, today, now)
                    val at = "$name on $day"
                    assertEquals(PlanAdapt.view(stored, room, null, today, now), PlanAdapt.view(stored, rows, null, today, now), at)
                    val (a, b) = listOf(room, rows).map { inputs ->
                        val d = PlanAdapt.decide(stored, inputs, null, today, null)
                        listOf(d.next, d.log, d.logChanged, d.applied, d.pending, d.checkpoint, d.gap, d.halted)
                    }
                    assertEquals(a, b, at)
                }
            }
            startOver()
        }
    }
}
