package org.stride.core.shared.review

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.model.Activity
import org.stride.core.model.ActivityStreams
import org.stride.core.model.Lap
import org.stride.core.model.PersonalRecordEntry
import org.stride.core.model.PersonalRecordsTable
import org.stride.core.model.RecordDistance
import org.stride.core.model.RecordEffort
import org.stride.core.model.UnitSystem
import org.stride.core.science.calendar.weekStartOf
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.ExecutionReport
import org.stride.core.science.pmc.RUNNING_LOAD_SPORTS
import org.stride.core.science.race.resolveRaceResults
import org.stride.core.science.run.DurabilityRun
import org.stride.core.science.run.RunDurability
import org.stride.core.science.run.durabilityTrend
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.load.RunningLoadPage
import org.stride.core.shared.load.RunningLoadTile
import org.stride.core.shared.load.RunningLoads
import org.stride.core.shared.metrics.MetricRange
import org.stride.core.shared.metrics.localDate
import org.stride.core.shared.metrics.toScience
import org.stride.core.shared.metrics.zoneOrNull
import org.stride.core.shared.plan.AdaptState
import org.stride.core.shared.plan.NotJudged
import org.stride.core.shared.plan.sportLoads
import org.stride.core.shared.plan.without
import org.stride.core.shared.race.RaceConditions
import org.stride.core.shared.races.RacesEffort
import org.stride.core.shared.races.RacesRecordTable
import org.stride.core.shared.races.RacesView
import org.stride.core.shared.races.StoredBestEffort
import org.stride.core.shared.runs.DurabilityPage
import org.stride.core.shared.runs.RunDetailRows
import org.stride.core.shared.runs.RunDetails
import org.stride.core.shared.runs.durabilityFrom
import org.stride.core.shared.runs.isLongRun
import org.stride.core.shared.today.CheckInAnswers
import org.stride.core.shared.today.DayRequest
import org.stride.core.shared.today.DaySession
import org.stride.core.shared.today.heldBefore

private const val DAYS_PER_WEEK = 7

/** The last day of the week starting on [monday]. */
fun weekEndOf(monday: String): String = DateKeys.addDays(monday, DAYS_PER_WEEK - 1)

/** The first day whose rows the review of the week starting on [monday] reads: before the week lies what is normal for the runner. */
fun reviewFrom(monday: String): String = DateKeys.addDays(monday, -REVIEW_NORMAL_DAYS)

/** What of [load] counts as running load: all of a run's, none of any other sport's. */
fun Activity.runningLoad(load: Double): Double = if (sport.toScience() in RUNNING_LOAD_SPORTS) load else 0.0

/** The activities among [activities] the week from [monday] was matched to, by session key. */
fun PlanProgress.runsOfWeek(monday: String, activities: List<Activity>): Map<String, Activity> {
    val byId = activities.associateBy { it.id.toString() }
    return entries.filter { it.date in monday..weekEndOf(monday) }.mapNotNull { e -> byId[e.activityId]?.let { e.key to it } }.toMap()
}

/** The stored rows the week review, running load and durability are worked out from, handed over at once (iOS). */
@Serializable
data class ReviewRequest(
    /** What today is worked out from: the review shows next week as the Plan page does. */
    val day: DayRequest,
    /** Every run's fastest stretches, for the week's records. */
    val efforts: List<StoredBestEffort> = emptyList(),
    /** What the runner wrote down of a run's weather, by activity id. */
    val conditions: Map<String, RaceConditions> = emptyMap(),
    /**
     * Past days a check-in or tired readings held, stopped or eased, from the app's own log of the plan's days. Those the kept
     * check-ins still know are added ([heldBefore]).
     */
    val excused: Set<String> = emptySet()
)

/** Where a week stands from today, for the words above it. */
@Serializable
enum class ReviewWeek {
    @SerialName("this")
    THIS,

    @SerialName("last")
    LAST,

    @SerialName("earlier")
    EARLIER
}

/** One week's page. */
@Serializable
data class WeekReviewPage(
    val review: WeekReviewModel,
    /** [WeekReviewModel.weekLines]. */
    val lines: List<String>,
    val share: WeekShare,
    val week: ReviewWeek,
    /** There is a week with training before this one. */
    val hasPrevious: Boolean,
    val hasNext: Boolean
)

/**
 * The pages opened from Progress (IOS-133) over [request], the saved [plan] and what is [kept] of the check-ins, put together as
 * Android's `RunReviewRepository` and `ProgressRepository` do. Add the runs of [weekRunIds] before [week], and those of
 * [longRunIds] before [durability]: one at a time, for only what is said of a run is kept. Rows that cannot be read throw, and
 * then no page shows anything.
 */
class ReviewSession(
    private val request: ReviewRequest,
    state: AdaptState,
    plan: TrainingPlan?,
    kept: CheckInAnswers,
    imperial: Boolean
) {
    private val rows = request.day.rows
    private val today: String = request.day.today
    private val zone: TimeZone = requireNotNull(zoneOrNull(request.day.zone)) { "unknown zone" }
    private val units = if (imperial) UnitSystem.IMPERIAL else UnitSystem.METRIC
    private val activities = rows.activities.sortedWith(compareBy({ it.startEpochSec }, { it.id }))
    private val byId = activities.associateBy { it.id }

    private val day = DaySession(request.day, state, plan, kept, imperial)
    private val picture = day.picture
    private val saved: TrainingPlan? = picture.plan
    private val resting: Boolean = picture.hold.rests
    private val notJudged = NotJudged.of(request.excused + kept.heldBefore(today), today, activities, zone)
    private val progress: PlanProgress? = day.done.all?.without(notJudged)

    private val loads by lazy { rows.loads.orEmpty().associate { it.activityId to it.load } }
    private val sportLoads by lazy { rows.sportLoads(zone) }
    private val records by lazy {
        val races = resolveRaceResults(rows.races.map { it.toScience() }, rows.raceOverrides.mapNotNull { it.toScience() })
        RacesView.personalRecords(request.efforts, races, today).toModel()
    }

    private val thisWeek: String = weekStartOf(today)
    private val firstWeek: String? = activities.firstOrNull()?.let { weekStartOf(it.localDate(zone)) }

    private val executions = mutableMapOf<String, ExecutionReport>()
    private val durability = mutableMapOf<Long, RunDurability>()

    /** The runs of the last 16 weeks that are long enough to compare, oldest first. */
    val longRunIds: List<Long> = activities.filter { it.isLongRun && it.localDate(zone) in durabilityFrom(today)..today }.map { it.id }

    /** The Monday of [date]'s week, never after this week's; this week's for null and for what is not a date. */
    fun weekOf(date: String?): String {
        val day = date?.takeIf { runCatching { LocalDate.parse(it) }.isSuccess } ?: today
        return minOf(weekStartOf(day), thisWeek)
    }

    /** The week [weeks] after that of [date], as [weekOf]. */
    fun weekBeside(date: String?, weeks: Int): String = weekOf(DateKeys.addDays(weekOf(date), weeks * DAYS_PER_WEEK))

    /** The runs that were matched to a session of [date]'s week. */
    fun weekRunIds(date: String?): List<Long> = progress?.runsOfWeek(weekOf(date), activities)?.values.orEmpty().map { it.id }.distinct()

    /** Reads what the run [id] says of its session and of how it held up. Its [streams] and [laps] are not kept. */
    fun addRun(id: Long, streams: ActivityStreams?, laps: List<Lap>) {
        val run = RunDetailRows(
            activity = byId[id] ?: return,
            zone = zone,
            streams = streams,
            laps = laps,
            plan = saved,
            progress = progress,
            conditions = request.conditions[id.toString()]?.weather(),
            resting = resting
        )
        val keys = progress?.entries.orEmpty().filter { it.activityId == id.toString() }.map { it.key }
        if (keys.isNotEmpty()) RunDetails.report(run)?.let { report -> keys.forEach { executions[it] = report } }
        if (id in longRunIds) durability[id] = RunDetails.durability(run)
    }

    /** The review of [date]'s week ([weekOf]). */
    fun week(date: String?): WeekReviewPage {
        val monday = weekOf(date)
        val days = reviewFrom(monday)..weekEndOf(monday)
        val read = activities.filter { it.localDate(zone) in days }
        val review = WeekReviews.build(
            WeekReviewRows(
                weekStart = monday,
                today = today,
                zone = zone,
                activities = read,
                loads = loads,
                runningLoads = read.mapNotNull { a -> loads[a.id]?.let { a.id to a.runningLoad(it) } }.toMap(),
                wellness = rows.recovery.orEmpty().filter { it.date in days },
                records = records,
                plan = saved,
                held = picture.held,
                progress = progress,
                adaptation = day.adaptation,
                executions = executions,
                resting = resting,
                notJudged = notJudged.daysIn(day.done.all)
            ),
            units
        )
        return WeekReviewPage(
            review = review,
            lines = review.weekLines,
            share = WeekShare.of(review),
            week = when (monday) {
                thisWeek -> ReviewWeek.THIS
                DateKeys.addDays(thisWeek, -DAYS_PER_WEEK) -> ReviewWeek.LAST
                else -> ReviewWeek.EARLIER
            },
            hasPrevious = firstWeek != null && firstWeek < monday,
            hasNext = monday < thisWeek
        )
    }

    /** Running load beside total load over [range]. */
    fun runningLoad(range: MetricRange): RunningLoadPage = RunningLoads.page(sportLoads, range, today, units, resting)

    fun runningLoadTile(): RunningLoadTile = RunningLoads.tile(sportLoads, today)

    /** How the long runs that were added held up. */
    fun durability(): DurabilityPage {
        val runs = longRunIds.mapNotNull { id ->
            durability[id]?.let { DurabilityRun(id.toString(), byId.getValue(id).localDate(zone), it) }
        }
        return DurabilityPage.of(durabilityTrend(runs, durabilityFrom(today), today))
    }
}

/** The record table in the type the review reads. */
private fun RacesRecordTable.toModel() = PersonalRecordsTable(
    records = records.mapNotNull { r ->
        val distance = RecordDistance.fromKey(r.distanceKey) ?: return@mapNotNull null
        fun effort(e: RacesEffort) = RecordEffort(e.timeSec, e.activityId, e.activityName, e.date, e.isRace)
        PersonalRecordEntry(distance, effort(r.best), r.history.map(::effort), r.isNew, r.improvementSec)
    },
    missing = missing.mapNotNull { RecordDistance.fromKey(it) }
)
