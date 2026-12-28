package org.stride.core.shared.runs

import kotlinx.serialization.Serializable
import org.stride.core.model.Activity
import org.stride.core.model.SportType
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.shared.metrics.PlanProgressRow
import org.stride.core.shared.metrics.toModel

/*
 * The runs list of both apps (RVP-042, IOS-131): its filters, its month totals and the planned session each run was.
 * Android's `ActivitiesViewModel` calls the rules one by one over its flows; iOS asks for the whole list ([runsList]).
 */

/** What the list shows. [key] is stable: it ends the filter's test tag. */
sealed interface RunsFilter {
    val key: String

    data object All : RunsFilter {
        override val key = "all"
    }

    data object Runs : RunsFilter {
        override val key = "runs"
    }

    data object Races : RunsFilter {
        override val key = "races"
    }

    /** One sport other than running. */
    data class Sport(val sport: SportType) : RunsFilter {
        override val key = sport.name.lowercase()
    }
}

/** All, runs, races and each other sport, but only those that would change the list. */
fun runsFilters(activities: List<Activity>, raceIds: Set<Long>): List<RunsFilter> {
    val others = activities.map { it.sport }.filter { !it.isRun }.distinct().sorted()
    val hasRuns = activities.any { it.sport.isRun }
    return buildList {
        add(RunsFilter.All)
        if (hasRuns && others.isNotEmpty()) add(RunsFilter.Runs)
        if (activities.any { it.id in raceIds }) add(RunsFilter.Races)
        if (hasRuns || others.size > 1) others.forEach { add(RunsFilter.Sport(it)) }
    }
}

fun RunsFilter.matches(activity: Activity, raceIds: Set<Long>): Boolean = when (this) {
    RunsFilter.All -> true
    RunsFilter.Runs -> activity.sport.isRun
    RunsFilter.Races -> activity.id in raceIds
    is RunsFilter.Sport -> activity.sport == sport
}

/** A month's totals over its runs; over everything it holds when there is no run among it ([ofRuns] is false). */
data class MonthTotals(val count: Int, val distanceM: Double, val timeSec: Double, val ofRuns: Boolean)

fun monthTotals(activities: List<Activity>): MonthTotals {
    val runs = activities.filter { it.sport.isRun }
    val counted = runs.ifEmpty { activities }
    return MonthTotals(
        count = counted.size,
        distanceM = counted.sumOf { it.distanceM },
        timeSec = counted.sumOf { it.shownTimeSec },
        ofRuns = runs.isNotEmpty()
    )
}

/** The time a run is listed with: moving, or the whole duration when it was not measured. */
private val Activity.shownTimeSec: Double get() = movingTimeSec ?: durationSec

/** What the list is made of, as both apps store it. */
@Serializable
data class RunsListRequest(
    val activities: List<Activity> = emptyList(),
    /** The scorer's verdicts and the runner's own, which win. */
    val results: List<RaceFlag> = emptyList(),
    val overrides: List<RaceVerdictRow> = emptyList(),
    /** The stored progress of the saved plan. */
    val progress: List<PlanProgressRow> = emptyList(),
    /** The phone's zone, for an activity without one. */
    val zone: String,
    val imperial: Boolean = false
)

/** The whole list as text. The words around it and the dates are the screen's. */
@Serializable
data class RunsList(
    /** Every filter worth showing with the months it leaves; the first shows everything. Empty without activities. */
    val filters: List<RunsListFilter>,
    /** Every activity, newest first. */
    val rows: List<RunsListRow>
)

/** [key] is the [RunsFilter.key]; [sport] the sport's name when it shows one. */
@Serializable
data class RunsListFilter(val key: String, val sport: String? = null, val months: List<RunsListMonth>)

/** One month: [count] runs (activities when [ofRuns] is false), their distance if they have one, and their time. */
@Serializable
data class RunsListMonth(
    /** `yyyy-MM`. */
    val key: String,
    val year: Int,
    val month: Int,
    val count: Int,
    val ofRuns: Boolean,
    val distance: String? = null,
    val time: String,
    /** Its rows, newest first. */
    val activityIds: List<Long>
)

@Serializable
data class RunsListRow(
    val id: Long,
    val name: String,
    /** The `SportType`'s name, for the icon. */
    val sport: String,
    /** The sport's word, when it is not a plain run. */
    val sportLabel: String? = null,
    val startEpochSec: Long,
    val timeZone: String? = null,
    /** The row's big number: the distance, or the time of an activity without one. */
    val lead: String,
    val leadUnit: String? = null,
    /** The time, when [lead] is the distance. */
    val time: String? = null,
    /** The measured pace, of runs only. */
    val pace: String? = null,
    val isRace: Boolean,
    /** How the planned session it was matched to went: "Done", "Partly done". */
    val session: String? = null
)

/** The list for [request], beside the saved [plan]. [judged] leaves out of its progress what is held against nobody. */
fun runsList(request: RunsListRequest, plan: TrainingPlan?, judged: (PlanProgress) -> PlanProgress = { it }): RunsList {
    if (request.activities.isEmpty()) return RunsList(emptyList(), emptyList())
    val units = if (request.imperial) UnitSystem.IMPERIAL else UnitSystem.METRIC
    val raceIds = RunsView.raceActivityIds(request.results, request.overrides)
    val progress = plan?.let { p ->
        PlanProgress(p.id, "", request.progress.filter { it.planId == p.id }.map { it.toModel() }, emptyList()).let(judged)
    }
    val sessions = RunPlanLinks.sessions(plan, progress)
    val newest = request.activities.sortedByDescending { it.startEpochSec }
    return RunsList(
        filters = runsFilters(newest, raceIds).map { filter ->
            RunsListFilter(
                key = filter.key,
                sport = (filter as? RunsFilter.Sport)?.sport?.label,
                months = newest.filter { filter.matches(it, raceIds) }.months(request.zone, units)
            )
        },
        rows = newest.map { it.row(units, it.id in raceIds, sessions[it.id]) }
    )
}

private fun List<Activity>.months(zone: String, units: UnitSystem): List<RunsListMonth> {
    val byId = associateBy { it.id }
    return RunsView.months(map { RunStart(it.id, it.startEpochSec, it.timeZone) }, zone).map { month ->
        val totals = monthTotals(month.activityIds.mapNotNull(byId::get))
        RunsListMonth(
            key = month.key,
            year = month.year,
            month = month.month,
            count = totals.count,
            ofRuns = totals.ofRuns,
            distance = totals.distanceM.takeIf { it > 0 }?.let { RunsFormat.distanceWithUnit(it, units, decimals = 1) },
            time = RunsFormat.durationShort(totals.timeSec),
            activityIds = month.activityIds
        )
    }
}

private fun Activity.row(units: UnitSystem, isRace: Boolean, session: PlannedSessionLink?): RunsListRow {
    val time = RunsFormat.duration(shownTimeSec)
    val hasDistance = distanceM > 0
    return RunsListRow(
        id = id,
        name = name,
        sport = sport.name,
        sportLabel = sport.label.takeIf { sport != SportType.RUN },
        startEpochSec = startEpochSec,
        timeZone = timeZone,
        lead = if (hasDistance) RunsFormat.distance(distanceM, units) else time,
        leadUnit = RunsFormat.distanceUnit(units).takeIf { hasDistance },
        time = time.takeIf { hasDistance },
        pace = avgSpeedMps?.takeIf { sport.isRun }?.let { RunsFormat.paceWithUnit(it, units) },
        isRace = isRace,
        session = session?.statusText
    )
}
