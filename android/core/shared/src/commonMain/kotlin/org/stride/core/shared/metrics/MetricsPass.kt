package org.stride.core.shared.metrics

import kotlin.math.abs
import kotlin.math.floor
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.Serializable
import org.stride.core.model.Activity
import org.stride.core.model.ActivityStreams
import org.stride.core.model.AthleteProfile as AppProfile
import org.stride.core.model.SportType
import org.stride.core.science.Science
import org.stride.core.science.anchors.applyEstimatedAnchors
import org.stride.core.science.anchors.estimateAnchors
import org.stride.core.science.anchors.resolveLthr
import org.stride.core.science.anchors.resolveMaxHr
import org.stride.core.science.anchors.resolveRestingHr
import org.stride.core.science.anchors.resolveThresholdSpeed
import org.stride.core.science.efficiency.aerobicDecoupling
import org.stride.core.science.efficiency.efficiencyFactor
import org.stride.core.science.load.banisterTrimp
import org.stride.core.science.load.computeActivityLoad
import org.stride.core.science.model.ActivitySource
import org.stride.core.science.model.AthleteProfile as SciProfile
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.model.LoadMethod
import org.stride.core.science.pmc.AcwrOptions
import org.stride.core.science.pmc.PmcOptions
import org.stride.core.science.pmc.buildAcwrSeries
import org.stride.core.science.pmc.buildPmcSeries
import org.stride.core.science.race.PersonalBestEffort
import org.stride.core.science.race.RaceAnchorRef
import org.stride.core.science.race.RaceOverride
import org.stride.core.science.race.RaceResult
import org.stride.core.science.race.RaceVerdict
import org.stride.core.science.race.activitySegmentEfforts
import org.stride.core.science.race.recalibrateAnchorsFromRaces
import org.stride.core.science.race.resolveRaceResults
import org.stride.core.science.vdot.toTrainingDay
import org.stride.core.science.vdot.vdotFromEffort
import org.stride.core.science.zones.activityZoneSeconds
import org.stride.core.science.zones.computeHrZones
import org.stride.core.science.zones.timeInHrZones

/*
 * The metrics recompute pipeline (MVP-012), shared by Android's ScienceMetricsRecomputer and the iOS sync (IOS-032,
 * ADR 0012) so both apps store the same numbers for the same runs. It reads nothing and writes nothing: the caller
 * loads rows, feeds them through a [MetricsPass] and stores the [MetricsResult]. contracts/science-golden's
 * sync-recompute.json pins the result for the demo season on the JVM, on Android's Room path and on iOS.
 */

/** The stored `activity_metrics` columns a pass needs: staleness and the daily load of activities it skips. */
@Serializable
data class StoredActivityMetrics(
    val activityId: Long,
    val load: Double,
    val loadMethod: String,
    val engineVersion: Int,
    val anchorsHash: String
)

/** The user's race confirm or reject (`race_override`). [verdict] is `confirmed` or `rejected`. */
@Serializable
data class StoredRaceOverride(val activityId: Long, val verdict: String, val setAt: String)

/** One `activity_metrics` row. */
data class ActivityMetricsValues(
    val activityId: Long,
    val load: Double,
    val loadMethod: String,
    val ngpMps: Double?,
    val intensityFactor: Double?,
    val trimp: Double?,
    /** Seconds per HR zone, comma separated; null without HR streams or zones. */
    val hrZoneSeconds: String?,
    val efficiencyFactor: Double?,
    val decouplingPct: Double?,
    val vdot: Double?,
    val engineVersion: Int,
    val anchorsHash: String,
    /**
     * Easy / moderate / hard seconds (`activityZoneSeconds` at the pass's profile, unrounded): what the Progress hub's
     * intensity split reads, so it never loads streams (NAV-005).
     */
    val easySec: Double = 0.0,
    val moderateSec: Double = 0.0,
    val hardSec: Double = 0.0
)

/** One `best_effort` row (the PR ledger). */
data class BestEffortValues(
    val activityId: Long,
    val distance: String,
    val meters: Double,
    val timeSec: Double,
    val activityName: String,
    val date: String,
    val startDate: String,
    val startOffsetSec: Double?
)

/** One `daily_load` row. */
data class DailyLoadValues(
    val date: String,
    val load: Double,
    val ctl: Double,
    val atl: Double,
    val tsb: Double,
    val acuteLoad: Double?,
    val chronicLoad: Double?,
    val acwr: Double?
)

/** One `race_result` row; [reasons] are joined with `\n` as Room stores them. */
@Serializable
data class RaceResultValues(
    val activityId: Long,
    val date: String,
    val startDate: String,
    val startEpochSec: Long,
    val name: String,
    val sport: String,
    val distanceM: Double,
    val movingTimeSec: Double,
    val elapsedTimeSec: Double,
    val vdot: Double,
    val score: Double,
    val isRace: Boolean,
    val reasons: String,
    val detectedAt: String
)

/** A recalibrated VDOT anchor (PLAN-004) to store in the profile: its VDOT, threshold pace and date. */
data class ProfileAnchors(val vdot: Double, val thresholdPaceSecPerKm: Double, val anchorsUpdatedAt: String)

/** One activity's computed metrics and best efforts, from [MetricsPass.compute]. */
data class ComputedActivity(val metrics: ActivityMetricsValues, val bestEfforts: List<BestEffortValues>)

/**
 * What a pass stores:
 * - upsert [metrics];
 * - replace the best efforts of [computedActivityIds] with [bestEfforts];
 * - delete `daily_load` from [dailyLoadsFrom] on and insert [dailyLoads];
 * - replace every `race_result` with [races];
 * - when [anchors] is set (and the data is not the demo), store it in the profile and run a full pass again.
 */
data class MetricsResult(
    val metrics: List<ActivityMetricsValues>,
    val computedActivityIds: List<Long>,
    val bestEfforts: List<BestEffortValues>,
    val dailyLoadsFrom: String,
    val dailyLoads: List<DailyLoadValues>,
    val races: List<RaceResultValues>,
    val anchors: ProfileAnchors?
)

/** The profile every metric uses: overrides first, then anchors estimated from [activities]' summaries. */
fun resolveAthleteProfile(base: AppProfile, activities: List<Activity>, today: LocalDate, zone: TimeZone): SciProfile {
    val profile = base.toScience(today)
    val estimated = estimateAnchors(activities.map { it.toScience(null, zone) })
    // PLAN-004: a stored threshold pace wins over the VDOT, so never fill it from a training estimate when the
    // profile already has a VDOT (mirrors packages/core/src/sync.ts).
    val fill = if (profile.vdot != null && profile.thresholdSpeedMps == null) estimated.copy(thresholdSpeedMps = null) else estimated
    return applyEstimatedAnchors(profile, fill)
}

/** The resolved anchors as stored with each metrics row: a change triggers a full recompute. */
fun anchorsHash(profile: SciProfile): String = listOf(
    resolveLthr(profile),
    resolveMaxHr(profile),
    resolveRestingHr(profile),
    resolveThresholdSpeed(profile)
).joinToString("|") { v -> v?.let(::fixed4) ?: "-" }

/** `"%.4f".format(Locale.ROOT, v)`: four decimals, half up. */
internal fun fixed4(v: Double): String {
    val scaled = floor(abs(v) * FIXED4_SCALE + HALF).toLong()
    val sign = if (v < 0) "-" else ""
    return "$sign${scaled / FIXED4_SCALE.toLong()}.${(scaled % FIXED4_SCALE.toLong()).toString().padStart(4, '0')}"
}

private const val FIXED4_SCALE = 10_000.0
private const val HALF = 0.5
private const val DATE_KEY_LENGTH = 10
private const val RTSS_WIRE = "rtss"

/** The first date a full rebuild writes from. */
const val FULL_REBUILD_FROM = "0000-01-01"

/**
 * What is stored was computed by an earlier version, so all of it is computed again. Walks and hikes used to be scored by
 * running pace: their rows are recognised by the method rather than an engine bump, so a history without one is not rebuilt.
 */
fun scoredByAnEarlierVersion(activities: List<Activity>, stored: List<StoredActivityMetrics>): Boolean {
    val walks = activities.filter { it.sport == SportType.WALK || it.sport == SportType.HIKE }.mapTo(mutableSetOf()) { it.id }
    return stored.any { it.engineVersion != Science.ENGINE_VERSION || (it.activityId in walks && it.loadMethod == RTSS_WIRE) }
}

/** Efforts shorter than this make poor VDOT estimates. */
const val MIN_VDOT_DISTANCE_M = 3000.0

/**
 * One recompute pass over the stored activities (oldest first), as Android's ScienceMetricsRecomputer runs it:
 * 1. the pass resolves the profile and decides which activities to compute ([toCompute]): all of them when the
 *    anchors or engine changed or [changedActivityIds] is null, else the changed and the missing ones;
 * 2. the caller loads each one's streams and calls [compute];
 * 3. [finish] builds the daily load, PMC and ACWR series, scores races and checks the anchor recalibration.
 *
 * Streams are passed one activity at a time so a full rebuild never holds every stream in memory.
 */
class MetricsPass(
    activities: List<Activity>,
    baseProfile: AppProfile,
    stored: List<StoredActivityMetrics>,
    changedActivityIds: Set<Long>?,
    fromDate: String?,
    private val today: LocalDate,
    private val nowIso: String,
    private val zone: TimeZone
) {
    private val activities: List<Activity> = activities.sortedWith(compareBy<Activity> { it.startEpochSec }.thenBy { it.id })
    private val stored: Map<Long, StoredActivityMetrics> = stored.associateBy { it.activityId }

    /** The resolved profile (overrides, then estimates). */
    val profile: SciProfile = resolveAthleteProfile(baseProfile, this.activities, today, zone)

    /** Stored with every computed row. */
    val anchorsHash: String = anchorsHash(profile)

    private val stale = scoredByAnEarlierVersion(activities, stored) || stored.any { it.anchorsHash != anchorsHash }

    /** The activities to [compute], oldest first. */
    val toCompute: List<Activity> = run {
        val ids = if (stale || changedActivityIds == null) {
            this.activities.map { it.id }.toSet()
        } else {
            changedActivityIds + this.activities.filter { it.id !in this.stored }.map { it.id }
        }
        this.activities.filter { it.id in ids }
    }

    /** Ids of [toCompute], oldest first. */
    val toComputeIds: List<Long> get() = toCompute.map { it.id }

    /** Whether the daily series is rewritten from the start (otherwise from the changed date). */
    val fullRebuild: Boolean = stale || fromDate == null || changedActivityIds == null

    /**
     * From the changed date, or the oldest activity computed if earlier: one missing its metrics (a sync stopped before
     * computing its window, #917) changes that day's load and every CTL/ATL after it.
     */
    private val writeFrom: String = if (fullRebuild || fromDate == null) {
        FULL_REBUILD_FROM
    } else {
        val oldestComputed = toCompute.mapNotNull { it.toScience(null, zone).startDateLocal?.take(DATE_KEY_LENGTH) }.minOrNull()
        listOfNotNull(fromDate, today.toString(), oldestComputed).min()
    }

    private val hrZones = resolveLthr(profile)?.let { computeHrZones(it, resolveMaxHr(profile)) }

    private val byId = this.activities.associateBy { it.id }

    /** Load, HR zones, EF, decoupling, VDOT and best efforts of one activity; [streams] only when it has them. */
    fun compute(activityId: Long, streams: ActivityStreams?): ComputedActivity {
        val activity = requireNotNull(byId[activityId]) { "activity $activityId is not in this pass" }
        val sci = activity.toScience(streams?.takeIf { activity.hasStreams }, zone)
        val efforts = activitySegmentEfforts(sci).map { it.toValues() }
        val load = computeActivityLoad(sci, profile)
        val hr = sci.streams?.heartrate
        val zoneSeconds = if (hr != null && hrZones != null) {
            timeInHrZones(hr, sci.streams?.time, hrZones).values.toList()
        } else {
            null
        }
        val split = activityZoneSeconds(sci, profile)
        val metrics = ActivityMetricsValues(
            activityId = activity.id,
            load = load.tss,
            loadMethod = when (load.method) {
                LoadMethod.RTSS -> RTSS_WIRE
                LoadMethod.HRTSS, LoadMethod.TRIMP -> "trimp"
                else -> "duration"
            },
            ngpMps = load.ngpSpeedMps,
            intensityFactor = load.intensityFactor,
            trimp = banisterTrimp(sci, profile),
            hrZoneSeconds = zoneSeconds?.joinToString(","),
            efficiencyFactor = efficiencyFactor(sci),
            decouplingPct = aerobicDecoupling(sci),
            vdot = if (activity.sport.isRun && activity.distanceM >= MIN_VDOT_DISTANCE_M) {
                vdotFromEffort(activity.distanceM, activity.movingTimeSec ?: activity.durationSec)
            } else {
                null
            },
            engineVersion = Science.ENGINE_VERSION,
            anchorsHash = anchorsHash,
            easySec = split.easy,
            moderateSec = split.moderate,
            hardSec = split.hard
        )
        return ComputedActivity(metrics, efforts)
    }

    /** The daily series, races and anchor recalibration, from the stored loads plus [computed]. */
    fun finish(computed: List<ComputedActivity>, overrides: List<StoredRaceOverride>): MetricsResult {
        val rows = computed.map { it.metrics }
        if (activities.isEmpty()) {
            return MetricsResult(rows, emptyList(), emptyList(), FULL_REBUILD_FROM, emptyList(), emptyList(), null)
        }
        // Daily loads from stored per-activity loads, bucketed by local date (mirrors toDailyLoads).
        val loadById = stored.mapValues { it.value.load } + rows.associate { it.activityId to it.load }
        val methodById = stored.mapValues { it.value.loadMethod } + rows.associate { it.activityId to it.loadMethod }
        val summaries = activities.map { TimedActivity(it.startEpochSec, it.toScience(null, zone)) }
        val dateById = summaries.associate { it.activity.id.toLong() to it.activity.startDateLocal!!.take(DATE_KEY_LENGTH) }
        val dailyLoads = activities.groupBy { dateById.getValue(it.id) }
            .entries
            .sortedBy { it.key }
            .map { (date, dayActivities) ->
                DailyLoad(
                    date = date,
                    tss = dayActivities.sumOf { loadById[it.id] ?: 0.0 },
                    durationSec = dayActivities.sumOf { it.movingTimeSec ?: it.durationSec },
                    distanceM = dayActivities.sumOf { it.distanceM },
                    method = bestMethod(dayActivities.mapNotNull { methodById[it.id] }),
                    activityIds = dayActivities.map { it.id.toString() }
                )
            }
        val todayKey = today.toString()
        val pmc = buildPmcSeries(dailyLoads, PmcOptions(throughDate = todayKey))
        val acwrByDate = buildAcwrSeries(dailyLoads, AcwrOptions(throughDate = todayKey)).associateBy { it.date }
        val tssByDate = dailyLoads.associate { it.date to it.tss }
        val loadRows = pmc.filter { it.date >= writeFrom }.map { p ->
            val acwr = acwrByDate[p.date]
            DailyLoadValues(
                date = p.date,
                load = tssByDate[p.date] ?: 0.0,
                ctl = p.ctl,
                atl = p.atl,
                tsb = p.tsb,
                acuteLoad = acwr?.acuteLoad,
                chronicLoad = acwr?.chronicLoad,
                acwr = acwr?.acwr
            )
        }
        val overriddenIds = overrides.map { it.activityId.toString() }.toSet()
        val detected = detectRaceResultsWindowed(summaries, profile, overriddenIds, nowIso)
        val races = detected.map { r ->
            val activity = byId.getValue(r.activityId.toLong())
            r.toValues(startEpochSec = activity.startEpochSec, sport = activity.sport.name)
        }
        return MetricsResult(
            metrics = rows,
            computedActivityIds = rows.map { it.activityId },
            bestEfforts = computed.flatMap { it.bestEfforts },
            dailyLoadsFrom = writeFrom,
            dailyLoads = loadRows,
            races = races,
            anchors = recalibrate(detected, overrides, dailyLoads)
        )
    }

    /**
     * PLAN-004: a confirmed race that beats the anchor, or a finished break (DRF4 Table 9.1), recalibrates the
     * VDOT/threshold anchor (core:science `recalibrateAnchorsFromRaces`, mirroring packages/core/src/sync.ts).
     */
    private fun recalibrate(races: List<RaceResult>, overrides: List<StoredRaceOverride>, dailyLoads: List<DailyLoad>): ProfileAnchors? {
        val resolved = resolveRaceResults(races, overrides.mapNotNull { it.toScience() })
        val recalibration = recalibrateAnchorsFromRaces(
            profile,
            resolved.map { RaceAnchorRef(it.activityId, it.date, it.vdot, it.isRace) },
            nowIso,
            dailyLoads.map { it.toTrainingDay() }
        ) ?: return null
        return ProfileAnchors(
            vdot = recalibration.vdot,
            thresholdPaceSecPerKm = 1000.0 / recalibration.thresholdSpeedMps,
            anchorsUpdatedAt = nowIso
        )
    }

    private fun bestMethod(methods: List<String>): LoadMethod = when {
        "rtss" in methods -> LoadMethod.RTSS
        "trimp" in methods -> LoadMethod.TRIMP
        else -> LoadMethod.DURATION
    }
}

private const val REASON_SEPARATOR = "\n"

private fun PersonalBestEffort.toValues() = BestEffortValues(
    activityId = activityId.toLong(),
    distance = distance.key,
    meters = meters,
    timeSec = timeSec,
    activityName = activityName,
    date = date,
    startDate = startDate,
    startOffsetSec = startOffsetSec
)

private fun RaceResult.toValues(startEpochSec: Long, sport: String) = RaceResultValues(
    activityId = activityId.toLong(),
    date = date,
    startDate = startDate,
    startEpochSec = startEpochSec,
    name = name,
    sport = sport,
    distanceM = distance,
    movingTimeSec = movingTime,
    elapsedTimeSec = elapsedTime,
    vdot = vdot,
    score = score,
    isRace = isRace,
    reasons = reasons.joinToString(REASON_SEPARATOR),
    detectedAt = detectedAt
)

/** A stored `race_result` row as core:science reads it (Android core:data `RaceResultEntity.toScience`). */
fun RaceResultValues.toScience() = RaceResult(
    activityId = activityId.toString(),
    date = date,
    startDate = startDate,
    name = name,
    source = ActivitySource.UPLOAD,
    sportType = (SportType.entries.firstOrNull { it.name == sport } ?: SportType.OTHER).toScience(),
    distance = distanceM,
    movingTime = movingTimeSec,
    elapsedTime = elapsedTimeSec,
    vdot = vdot,
    score = score,
    isRace = isRace,
    reasons = if (reasons.isEmpty()) emptyList() else reasons.split(REASON_SEPARATOR),
    detectedAt = detectedAt
)

/** The science override, or null for a verdict this build does not know. */
fun StoredRaceOverride.toScience(): RaceOverride? {
    val v = when (verdict) {
        "confirmed" -> RaceVerdict.CONFIRMED
        "rejected" -> RaceVerdict.REJECTED
        else -> return null
    }
    return RaceOverride(activityId = activityId.toString(), verdict = v, setAt = setAt)
}
