package org.stride.core.shared.review

import kotlinx.datetime.TimeZone
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import org.stride.core.model.Activity
import org.stride.core.model.DailyWellness
import org.stride.core.model.PersonalRecordsTable
import org.stride.core.model.RecordDistance
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.ExecutionReport
import org.stride.core.science.plan.StepStatus
import org.stride.core.science.plan.planSessions
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.formatFixed
import org.stride.core.shared.metrics.localDate
import org.stride.core.shared.plan.AdaptationKind
import org.stride.core.shared.plan.AdaptationLog
import org.stride.core.shared.plan.HeldPlan
import org.stride.core.shared.plan.NotJudged
import org.stride.core.shared.plan.withoutIllnessWords
import org.stride.core.shared.plan.withoutLongRunCause
import org.stride.core.shared.plan.withoutPainWords
import org.stride.core.shared.plan.withoutVerdictOnToday
import org.stride.core.shared.runs.RunsFormat
import org.stride.core.shared.today.NO_RUNNING_FOR_NOW
import org.stride.core.shared.today.PAUSED_FOR_NOW

/** One number of the week; [plannedText] and [fraction] (0..1, done of planned) only when the plan asked for it. */
@Serializable
data class ReviewTile(val label: String, val valueText: String, val plannedText: String? = null, val fraction: Double? = null)

/** A key session of the week: [stateText] always, [resultText] and [resultStatus] when its run could be read. */
@Serializable
data class ReviewSessionRow(
    val key: String,
    val date: String,
    val title: String,
    val stateText: String,
    /** The run it was done as, to link to. */
    val activityId: Long? = null,
    val resultStatus: StepStatus? = null,
    val resultStatusText: String? = null,
    val resultText: String? = null
)

/** Sleep or resting heart rate against the runner's own normal. */
@Serializable
data class ReviewVitalRow(val label: String, val valueText: String, val normalText: String, val word: ReviewVitalWord, val text: String)

@Serializable
data class ReviewRecordRow(val date: String, val label: String, val timeText: String, val detailText: String)

/** One of next week's most important sessions. */
@Serializable
data class ReviewNextRow(val key: String, val date: String, val title: String, val whyText: String, val detailText: String?)

/** The week review as text: a screen draws it and computes nothing. Dates stay YYYY-MM-DD for the phone's locale. */
@Serializable
data class WeekReviewModel(
    val weekStart: String,
    val weekEnd: String,
    val inProgress: Boolean,
    val hasPlan: Boolean,
    val headline: String,
    val lines: List<String>,
    /** "4 of 5 runs"; null when the plan asked for no run yet. */
    val keptText: String?,
    val keptFraction: Double?,
    val tiles: List<ReviewTile>,
    val keySessions: List<ReviewSessionRow>,
    val vitals: List<ReviewVitalRow>,
    val records: List<ReviewRecordRow>,
    /** Plain sentences, oldest first. */
    val planChanges: List<ReviewPlanChange>,
    val nextWeekDistanceText: String?,
    /** At most three, in date order. */
    val nextSessions: List<ReviewNextRow>,
    /** Said in place of [nextSessions] when a check-in leaves none of them; null otherwise. It names no reason. */
    val nextWeekNote: String? = null,
    /** The number of runs, for the headline of the shared picture ([WeekShare]). */
    @Transient val runs: Int = 0
)

/** What the app has stored for the week; [WeekReviews.input] turns it into the engine's input. */
data class WeekReviewRows(
    val weekStart: String,
    val today: String,
    val zone: TimeZone,
    val activities: List<Activity>,
    /** Total load by activity id. */
    val loads: Map<Long, Double>,
    /** Load from running only, by activity id; empty when the app does not have it. */
    val runningLoads: Map<Long, Double> = emptyMap(),
    val wellness: List<DailyWellness> = emptyList(),
    val records: PersonalRecordsTable = PersonalRecordsTable(),
    /** The saved plan. */
    val plan: TrainingPlan? = null,
    /** [plan] as the check-ins leave it from [today] on, as the Plan tab shows it; null without a plan. */
    val held: HeldPlan? = null,
    val progress: PlanProgress? = null,
    val adaptation: AdaptationLog? = null,
    /** Execution reports of the week's matched runs, by session key. */
    val executions: Map<String, ExecutionReport> = emptyMap(),
    /** A check-in rests today or stops training: no advice for the next runs, in the week that is over neither. */
    val resting: Boolean = false,
    /** The days a check-in held or eased (Android's plan day log): the past ones are not compared with the plan. */
    val notJudged: Set<String> = emptySet(),
    /** Today and its runs, when today was eased (`NotJudged.open`): its session stays, without a word against the runner. */
    val open: NotJudged? = null
)

object WeekReviews {
    private const val SECONDS_PER_HOUR = 3600.0
    private const val SECONDS_PER_MINUTE = 60
    private const val DAYS_PER_WEEK = 7
    private const val PLAN_CHANGED = "Your plan changed."

    fun build(rows: WeekReviewRows, units: UnitSystem): WeekReviewModel =
        model(weekReview(input(rows)), units).underCheckIns(rows)

    /**
     * The engine's input from the app's rows. A check-in only changes days from today on, so a week that is over is reviewed
     * against the saved plan whatever holds now.
     */
    fun input(rows: WeekReviewRows): WeekReviewInput = WeekReviewInput(
        weekStart = rows.weekStart,
        asOf = rows.today,
        plan = rows.held?.plan ?: rows.plan,
        progress = rows.progress?.withoutVerdictOnToday(rows.open, rows.plan),
        activities = rows.activities.map { a ->
            ReviewActivity(
                id = a.id.toString(),
                date = a.localDate(rows.zone),
                isRun = a.sport.isRun,
                distanceM = a.distanceM,
                durationSec = a.movingTimeSec ?: a.durationSec,
                load = rows.loads[a.id] ?: 0.0,
                runningLoad = rows.runningLoads[a.id]
            )
        },
        wellness = rows.wellness.map { w ->
            ReviewWellness(w.date, w.restingHr?.toDouble(), w.sleepSec?.takeIf { it > 0 }?.let { it / SECONDS_PER_HOUR })
        },
        records = records(rows.records),
        planChanges = planChanges(rows.plan, rows.adaptation).let { all ->
            // Why it changed is about the runs to come.
            if (rows.resting) all.map { it.copy(text = PLAN_CHANGED) }.distinct() else all
        },
        execution = (rows.executions - rows.unjudgedToday()).mapValues { (_, r) -> ReviewExecution(r.status, r.summary) },
        resting = rows.resting,
        notJudged = rows.notJudged
    )

    /** The sessions the runs of an eased today were given to: how those went was asked by the harder saved plan. */
    private fun WeekReviewRows.unjudgedToday(): Set<String> =
        open?.let { o -> progress?.entries.orEmpty().filter { it in o }.mapTo(mutableSetOf()) { it.key } }.orEmpty()

    /** Every record ever set, each with the time it replaced; the review keeps the week's. */
    private fun records(table: PersonalRecordsTable): List<ReviewRecord> = table.records.flatMap { entry ->
        entry.history.mapIndexed { i, effort ->
            ReviewRecord(effort.date, recordLabel(entry.distance), effort.timeSec, entry.history.getOrNull(i - 1)?.timeSec)
        }
    }

    private fun recordLabel(distance: RecordDistance): String = when (distance) {
        RecordDistance.M400 -> "400 m"
        RecordDistance.K1 -> "1 km"
        RecordDistance.MILE -> "1 mile"
        RecordDistance.K5 -> "5 km"
        RecordDistance.K10 -> "10 km"
        RecordDistance.HALF -> "Half marathon"
        RecordDistance.MARATHON -> "Marathon"
    }

    /** The plan's fitness checkpoints and every change its log still has, in the words the plan already uses. */
    private fun planChanges(plan: TrainingPlan?, log: AdaptationLog?): List<ReviewPlanChange> {
        val checkpoints = plan?.checkpoints.orEmpty().map { ReviewPlanChange(it.date, it.reason) }
        // Newest first in the log; two of one day are listed as they were made.
        val changes = (listOfNotNull(log?.lastChange) + log?.history.orEmpty()).asReversed()
            // A raise is already listed as its checkpoint.
            .filter { it.kind != AdaptationKind.CHECKPOINT_RAISE || checkpoints.none { c -> c.date == it.date } }
        return checkpoints + changes.mapNotNull { change -> change.reasons.firstOrNull()?.let { ReviewPlanChange(change.date, it) } }
            .map { it.copy(text = it.text.withoutPainWords().withoutIllnessWords().withoutLongRunCause()) }
    }

    /**
     * This without what a check-in rules out. While training is stopped nothing still to come is shown, nor what was planned
     * for a week that is not over; a race on a held day says not to run it.
     */
    private fun WeekReviewModel.underCheckIns(rows: WeekReviewRows): WeekReviewModel {
        val held = rows.held ?: return this
        val monday = DateKeys.addDays(rows.weekStart, DAYS_PER_WEEK)
        val nextWeek = monday..DateKeys.addDays(monday, DAYS_PER_WEEK - 1)
        // A next week that is over too is past, whatever holds now.
        val asksForNextWeek = nextWeek.endInclusive >= rows.today && planSessions(rows.plan ?: held.plan).any { it.date in nextWeek }
        if (!held.stopped) {
            val none = asksForNextWeek && nextSessions.isEmpty() && held.days.keys.any { it in nextWeek }
            return copy(
                keySessions = keySessions.map { it.under(held) },
                nextSessions = nextSessions.map { it.under(held) },
                nextWeekNote = NO_RUNNING_FOR_NOW.takeIf { none }
            )
        }
        val week = if (!inProgress) {
            this
        } else {
            copy(
                tiles = tiles.map { it.copy(plannedText = null, fraction = null) },
                keySessions = keySessions.filter { it.stateText != ReviewSessionState.TO_COME.text }
            )
        }
        return if (asksForNextWeek) {
            week.copy(nextWeekDistanceText = null, nextSessions = emptyList(), nextWeekNote = PAUSED_FOR_NOW)
        } else {
            week
        }
    }

    private fun ReviewNextRow.under(held: HeldPlan): ReviewNextRow = held.raceText(date, title)?.let { copy(whyText = it) } ?: this

    /** A race still to come this week says so too. One already run is what it was. */
    private fun ReviewSessionRow.under(held: HeldPlan): ReviewSessionRow =
        if (stateText != ReviewSessionState.TO_COME.text) this else held.raceText(date, title)?.let { copy(stateText = it) } ?: this

    /** What a race called [title] on [date] says while that day is held; null when it is not, or for any other session. */
    private fun HeldPlan.raceText(date: String, title: String): String? = days[date]?.takeIf { it.now != it.planned }
        ?.now?.firstOrNull { it.type == WorkoutType.RACE && it.title == title }?.rationale

    /** [review] as text in [units]. */
    fun model(review: WeekReview, units: UnitSystem): WeekReviewModel {
        fun distance(metres: Double) = RunsFormat.distanceWithUnit(metres, units, decimals = 1)
        val kept = review.kept.takeIf { it.of > 0 }
        return WeekReviewModel(
            weekStart = review.weekStart,
            weekEnd = review.weekEnd,
            inProgress = review.inProgress,
            hasPlan = review.hasPlan,
            headline = review.headline,
            lines = review.lines,
            keptText = kept?.let { "${it.done} of ${it.of} ${if (it.of == 1) "run" else "runs"}" },
            keptFraction = kept?.let { it.done.toDouble() / it.of },
            tiles = tiles(review, ::distance),
            keySessions = review.keySessions.map(::sessionRow),
            vitals = listOfNotNull(
                review.sleep?.let { vital("Sleep", it, ::sleepText) },
                review.restingHr?.let { vital("Resting heart rate", it) { bpm -> "${formatFixed(bpm, 0)} bpm" } }
            ),
            records = review.records.map(::recordRow),
            planChanges = review.planChanges,
            nextWeekDistanceText = review.nextWeek?.distanceM?.takeIf { it > 0 }?.let(::distance),
            nextSessions = review.nextWeek?.sessions.orEmpty().map { s ->
                val detail = listOfNotNull(s.distanceM?.let(::distance), s.durationSec?.let(RunsFormat::durationShort))
                ReviewNextRow(s.key, s.date, s.title, s.why.text, detail.joinToString(" · ").ifEmpty { null })
            },
            runs = review.running.count
        )
    }

    private fun tiles(review: WeekReview, distance: (Double) -> String): List<ReviewTile> {
        val running = review.running
        fun share(done: Double, planned: Double?) = planned?.takeIf { it > 0 }?.let { (done / it).coerceIn(0.0, 1.0) }
        return listOfNotNull(
            ReviewTile(
                "Distance",
                distance(running.distanceM),
                running.plannedDistanceM?.let(distance),
                share(running.distanceM, running.plannedDistanceM)
            ),
            ReviewTile(
                "Time",
                RunsFormat.durationShort(running.durationSec),
                running.plannedDurationSec?.let(RunsFormat::durationShort),
                share(running.durationSec, running.plannedDurationSec)
            ),
            ReviewTile("Runs", running.count.toString()),
            ReviewTile("Training load", formatFixed(review.load.total, 0)),
            review.load.running?.let { ReviewTile("Running load", formatFixed(it, 0)) }
        )
    }

    private fun sessionRow(s: ReviewKeySession) = ReviewSessionRow(
        key = s.key,
        date = s.date,
        title = s.title,
        stateText = s.state.text,
        activityId = s.activityId?.toLongOrNull(),
        resultStatus = s.executionStatus,
        resultStatusText = s.executionStatus?.text,
        resultText = s.executionSummary
    )

    private fun vital(label: String, v: ReviewVital, text: (Double) -> String) =
        ReviewVitalRow(label, text(v.average), text(v.normal), v.word, v.text)

    private fun sleepText(hours: Double): String = RunsFormat.durationShort(hours * SECONDS_PER_HOUR)

    private fun recordRow(r: ReviewRecord): ReviewRecordRow {
        val gained = r.previousTimeSec?.let { it - r.timeSec }
        val detail = when {
            gained == null -> "Your first time over this distance"
            gained < SECONDS_PER_MINUTE -> "${formatFixed(gained, if (gained < 1) 1 else 0)} s faster than before"
            else -> "${RunsFormat.duration(gained)} faster than before"
        }
        return ReviewRecordRow(r.date, r.label, RunsFormat.duration(r.timeSec), detail)
    }
}
