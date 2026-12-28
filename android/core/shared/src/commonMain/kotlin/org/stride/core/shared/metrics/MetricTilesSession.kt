package org.stride.core.shared.metrics

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.Serializable
import org.stride.core.model.Activity
import org.stride.core.model.ActivityStreams
import org.stride.core.model.AthleteProfile as AppProfile
import org.stride.core.model.DailyLoadPoint
import org.stride.core.model.DailyWellness
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.model.LoadMethod
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WellnessDay
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.VDOT_HISTORY_MAX_WEEKS
import org.stride.core.science.vdot.resolveCurrentVdot
import org.stride.core.science.zones.PolarizedSeconds
import org.stride.core.science.zones.activityZoneSeconds
import org.stride.core.shared.fitness.vdotSources
import org.stride.core.shared.race.VdotUserInputs
import org.stride.core.shared.races.RacesView
import org.stride.core.shared.races.StoredRaceResult
import org.stride.core.shared.runs.RaceVerdictRow

/** Seconds in an hour: stored sleep is in seconds, the engine reads hours. */
private const val SECONDS_PER_HOUR = 3600.0

/** What the Progress hub reads from the database (NAV-002): the rows a sync stores, as the Fitness screen reads them. */
@Serializable
data class MetricTilesRequest(
    /** Every stored activity. */
    val activities: List<Activity> = emptyList(),
    val profile: AppProfile = AppProfile(),
    /** The stored `daily_load` series (its `load` is each day's TSS). */
    val dailyLoads: List<DailyLoadPoint> = emptyList(),
    /** The stored `daily_wellness` rows: resting HR, HRV (last night) and sleep. */
    val wellness: List<DailyWellness> = emptyList(),
    /** YYYY-MM-DD in the phone's zone: the hub's `asOf`. */
    val today: String,
    /** The phone's zone (IANA or offset): dates an activity without one. */
    val zone: String,
    /** The stored `race_result` rows (the VDOT history and predictions). */
    val raceResults: List<StoredRaceResult> = emptyList(),
    /** The user's race verdicts, `[{"activityId", "verdict"}]`. */
    val raceOverrides: List<RaceVerdictRow> = emptyList(),
    /**
     * Each run's stored easy / moderate / hard seconds (`activity_metrics`, NAV-005): the intensity split reads these,
     * so building the hub loads no streams. An activity without a row falls back to its streams ([MetricTilesSession.streamIds]).
     */
    val intensity: List<ActivityIntensity> = emptyList(),
    /** The athlete's typed-in time trials and race conditions (the VDOT resolver and history). */
    val vdotInputs: VdotUserInputs = VdotUserInputs(),
    /** The weekly-volume tile counts runs only, as the week review and the plan do; false keeps every sport's distance. */
    val runsOnlyVolume: Boolean = false
)

/** One run's stored intensity split: the `activity_metrics` easy / moderate / hard seconds (NAV-005). */
@Serializable
data class ActivityIntensity(val activityId: Long, val easySec: Double, val moderateSec: Double, val hardSec: Double)

/**
 * The engine's daily loads from the stored rows: each local day with an activity, its TSS the stored `daily_load`
 * row's load (what the recompute summed from the stored per-activity loads), its time and distance summed from the
 * day's activities, as MetricsPass buckets them (mirrors `toDailyLoads`).
 */
fun metricDailyLoads(activities: List<Activity>, series: List<DailyLoadPoint>, zone: TimeZone): List<DailyLoad> {
    val loadByDate = series.associate { it.date to it.load }
    return activities.groupBy { it.localDate(zone) }
        .entries
        .sortedBy { it.key }
        .map { (date, day) ->
            DailyLoad(
                date = date,
                tss = loadByDate[date] ?: 0.0,
                durationSec = day.sumOf { it.movingTimeSec ?: it.durationSec },
                distanceM = day.sumOf { it.distanceM },
                method = LoadMethod.RTSS,
                activityIds = day.map { it.id.toString() }
            )
        }
}

/** The distance run on each local day with a run, oldest first. */
fun metricRunDays(activities: List<Activity>, zone: TimeZone): List<MetricRunDay> = activities.filter { it.sport.isRun }
    .groupBy { it.localDate(zone) }
    .map { (date, runs) -> MetricRunDay(date, runs.sumOf { it.distanceM }) }
    .sortedBy { it.date }

/**
 * The engine's wellness days from the stored rows: HRV is last night's RMSSD, sleep is in hours. A row without a
 * resting HR is left out, as the engine's `WellnessDay` (packages/schemas) requires one.
 */
fun metricWellness(rows: List<DailyWellness>): List<WellnessDay> = rows.mapNotNull { w ->
    w.restingHr?.let { hr ->
        WellnessDay(
            date = w.date,
            restingHr = hr.toDouble(),
            hrv = w.hrvLastNightMs,
            sleepHours = w.sleepSec?.let {
                it / SECONDS_PER_HOUR
            }
        )
    }
}

/**
 * The Progress hub's numbers for one set of stored rows (NAV-002) and the saved [plan] (its goal sets the prediction
 * tile's distance, its checkpoints feed the VDOT history). The intensity split reads each run's stored split
 * ([MetricTilesRequest.intensity], NAV-005); only a run with streams but no stored split (a sync that stopped before
 * computing it) is listed in [streamIds], whose streams the caller adds one at a time ([addStreams]). Then it reads
 * [tiles] and any [detail]: the input is gathered once.
 */
class MetricTilesSession(private val request: MetricTilesRequest, private val plan: TrainingPlan? = null) {
    /** The day the hub is for, YYYY-MM-DD. */
    val asOf: String = request.today
    private val today: LocalDate = LocalDate.parse(request.today)
    private val zone: TimeZone = zoneOrNull(request.zone) ?: TimeZone.UTC
    private val activities = request.activities.sortedWith(compareBy<Activity> { it.startEpochSec }.thenBy { it.id })
    private val streams = mutableMapOf<Long, ActivityStreams>()

    /** The resolved profile (overrides, then estimates), as the recompute uses it. */
    val profile: AthleteProfile = resolveAthleteProfile(request.profile, activities, today, zone)

    private val stored: Map<Long, ActivityIntensity> = request.intensity.associateBy { it.activityId }

    /** Activities with streams but no stored split, whose streams the intensity split still reads (empty after a sync). */
    val streamIds: List<Long> = activities.filter { it.hasStreams && it.id !in stored }.map { it.id }

    /** Adds one activity's streams for the intensity split (only [streamIds] need them). */
    fun addStreams(activityStreams: ActivityStreams) {
        streams[activityStreams.activityId] = activityStreams
    }

    /** The plain input the tiles read (computed on first use, after the streams are in). */
    val input: MetricInput by lazy {
        val splits = activities.map { a ->
            val sci = a.toScience(if (a.hasStreams && a.id !in stored) streams[a.id] else null, zone)
            val split = stored[a.id]?.let { PolarizedSeconds(it.easySec, it.moderateSec, it.hardSec) }
                ?: activityZoneSeconds(sci, profile)
            DateKeys.toDateKey(sci.startDateLocal ?: sci.startDate) to split
        }
        val sources = vdotSources(
            activities = activities.map { it.toScience(null, zone) },
            profile = profile,
            races = RacesView.resolve(request.raceResults, request.raceOverrides),
            plan = plan,
            profileGoal = request.profile.raceGoal,
            asOf = request.today,
            weeks = VDOT_HISTORY_MAX_WEEKS.toDouble(),
            user = request.vdotInputs
        )
        buildMetricInput(
            profile = profile,
            activities = emptyList(),
            dailyLoads = metricDailyLoads(activities, request.dailyLoads, zone),
            wellness = metricWellness(request.wellness),
            vdotHistory = sources.history,
            vdotResolution = resolveCurrentVdot(sources.inputs),
            predictions = sources.predictions,
            goalDistanceM = sources.goal?.distanceM ?: 0.0,
            intensity = metricIntensityDays(splits)
        ).copy(runDays = if (request.runsOnlyVolume) metricRunDays(activities, zone) else null)
    }

    /** Every tile as of today. */
    fun tiles(): MetricTiles = metricTiles(input, request.today)

    /** One metric's detail page as of today. */
    fun detail(id: MetricId, range: MetricRange): MetricDetail = metricDetail(id, range, input, request.today)
}
