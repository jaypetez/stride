package org.stride.core.shared.review

import kotlin.test.assertNotNull
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.stride.core.model.Lap
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.shared.demo.DemoDataGenerator
import org.stride.core.shared.metrics.SyncRecomputeGolden
import org.stride.core.shared.plan.AdaptActivityLoad
import org.stride.core.shared.plan.AdaptLoadRow
import org.stride.core.shared.plan.AdaptRows
import org.stride.core.shared.plan.AdaptState
import org.stride.core.shared.plan.AdaptWellnessRow
import org.stride.core.shared.plan.PlanDayLog
import org.stride.core.shared.races.StoredBestEffort
import org.stride.core.shared.today.CheckInAnswers
import org.stride.core.shared.today.CheckInStep
import org.stride.core.shared.today.DayRequest
import org.stride.core.shared.today.TodayGolden
import org.stride.core.shared.today.heldInto

/** One case of the pages' goldens, as their `input`: who opens the page, on the last day of the demo season. */
@Serializable
internal data class PageCase(
    /** A day of the week shown; null for the week of today. */
    val week: String? = null,
    val range: String? = null,
    /** What the runner answered, oldest first. */
    val steps: List<CheckInStep> = emptyList(),
    /** The app's own log of the plan's days, as stored; null: none yet. */
    val log: String? = null,
    /** Another day than [ReviewPages.TODAY] to open the page on. */
    val today: String? = null,
    val plan: Boolean = true,
    /** Nothing is stored at all. */
    val empty: Boolean = false,
    /** Only this many activities are stored, the newest. */
    val newest: Int? = null,
    val imperial: Boolean = false
)

/** The review session over the demo season as a sync stores it, with every answer made up. */
internal object ReviewPages {
    const val TODAY = SyncRecomputeGolden.TODAY
    private val season = DemoDataGenerator.generate(LocalDate.parse(TODAY))
    private val tables = SyncRecomputeGolden.compute()
    private val streams = season.activities.mapNotNull { it.streams?.let(SyncRecomputeGolden::float32) }.associateBy { it.activityId }
    private val laps: Map<Long, List<Lap>> = season.activities.associate { it.activity.id to it.laps }

    private val rows = AdaptRows(
        activities = season.activities.map { it.activity },
        profile = TodayGolden.request().profile,
        entries = tables.progress,
        races = tables.races,
        wellness = season.wellness.mapNotNull { w -> w.restingHr?.let { AdaptWellnessRow(w.date, it) } },
        dailyLoads = tables.dailyLoads.map { AdaptLoadRow(it.date, it.load, it.ctl, it.atl, it.tsb) },
        recovery = season.wellness,
        loads = tables.metrics.map { AdaptActivityLoad(it.activityId, it.load, it.loadMethod) }
    )

    fun request(c: PageCase) = ReviewRequest(
        day = DayRequest(
            stateJson = null,
            rows = when {
                c.empty -> AdaptRows(recovery = emptyList(), loads = emptyList())
                c.newest != null -> rows.copy(activities = rows.activities.sortedBy { it.startEpochSec }.takeLast(c.newest))
                else -> rows
            },
            today = c.today ?: TODAY,
            now = SyncRecomputeGolden.NOW.replace(TODAY, c.today ?: TODAY),
            zone = SyncRecomputeGolden.ZONE
        ),
        efforts = if (c.empty) {
            emptyList()
        } else {
            tables.bestEfforts.map {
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
            }
        }
    )

    fun kept(steps: List<CheckInStep>): CheckInAnswers = steps.fold(CheckInAnswers()) { was, s ->
        when (s.act) {
            CheckInStep.Act.ILLNESS -> was.ill(assertNotNull(s.symptom), s.today, at = 0)
            CheckInStep.Act.PAIN -> was.sore(assertNotNull(s.report), s.today)
            CheckInStep.Act.CLEARED -> was.cleared(s.today)
            CheckInStep.Act.DELETE_ILLNESS -> was.withoutIllness(s.today)
            CheckInStep.Act.DELETE_PAIN -> was.withoutPain()
            else -> CheckInAnswers.read(assertNotNull(s.stored))
        }
    }

    /** The log after [steps] in an app that kept it before each answer, and in which nothing else was opened. */
    fun heldLog(steps: List<CheckInStep>): String = stored(
        steps.indices.fold(PlanDayLog()) { log, i -> kept(steps.take(i)).heldInto(log, steps[i].today) }
    )

    /** From the texts, as an app that was closed in between has them, with every run it asks for. */
    fun session(c: PageCase): ReviewSession {
        val answers = CheckInAnswers.read(kept(c.steps).stored)
        val plan = SyncRecomputeGolden.plan.takeIf { c.plan }
        val session = ReviewSession(request(c), AdaptState(), plan, answers, c.imperial, c.log?.let(::log) ?: PlanDayLog())
        for (id in (session.weekRunIds(c.week) + session.longRunIds).distinct()) session.addRun(id, streams[id], laps[id].orEmpty())
        return session
    }

    fun log(stored: String): PlanDayLog = Json.decodeFromString(PlanDayLog.serializer(), stored)

    fun stored(log: PlanDayLog): String = Json.encodeToString(PlanDayLog.serializer(), log)

    fun week(c: PageCase): WeekReviewPage = session(c).week(c.week)

    fun ill(symptom: IllnessKind, on: String = TODAY) = CheckInStep(on, CheckInStep.Act.ILLNESS, symptom = symptom)

    fun step(act: CheckInStep.Act, on: String = TODAY) = CheckInStep(on, act)

    fun sore(severity: PainSeverity, on: String = TODAY, note: String? = null) =
        CheckInStep(on, CheckInStep.Act.PAIN, report = PainReport(PainArea.KNEE, severity, changesStride = false, note = note))

    val damaged = CheckInStep(TODAY, CheckInStep.Act.DAMAGED, stored = "not a check-in")
}
