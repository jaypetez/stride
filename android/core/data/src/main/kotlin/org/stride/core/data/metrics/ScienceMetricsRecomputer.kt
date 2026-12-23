package org.stride.core.data.metrics

import androidx.room.withTransaction
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.toKotlinLocalDate
import kotlinx.datetime.toKotlinTimeZone
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.data.strava.sweptStravaLoads
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.entity.ActivityMetricsEntity
import org.stride.core.database.entity.BestEffortEntity
import org.stride.core.database.entity.DailyLoadEntity
import org.stride.core.database.entity.RaceResultEntity
import org.stride.core.database.toModel
import org.stride.core.datastore.UserPreferences
import org.stride.core.science.model.AthleteProfile
import org.stride.core.shared.metrics.ActivityMetricsValues
import org.stride.core.shared.metrics.BestEffortValues
import org.stride.core.shared.metrics.DailyLoadValues
import org.stride.core.shared.metrics.FULL_REBUILD_FROM
import org.stride.core.shared.metrics.MetricsPass
import org.stride.core.shared.metrics.RaceResultValues
import org.stride.core.shared.metrics.StoredActivityMetrics
import org.stride.core.shared.metrics.StoredRaceOverride
import org.stride.core.shared.metrics.resolveAthleteProfile

/**
 * The only place numbers are produced (MVP-012, compute-in-code): runs
 * core:science over Room and stores per-activity metrics plus the daily load /
 * PMC / ACWR series. Screens only read what this writes.
 *
 * - New or changed activities get load, HR zones, EF, decoupling and VDOT.
 * - The daily series is recomputed in memory (cheap) and rewritten from the
 *   earliest changed date onwards.
 * - Recomputed runs with streams refresh their PR ledger rows (best efforts), and
 *   every run is re-scored for races (RACE-016); the user's race overrides are
 *   never touched here.
 * - A change in resolved anchors (profile edits or new estimates) or engine
 *   version triggers a full recompute.
 * - Runs on the Default dispatcher, serialised by a mutex, and is idempotent.
 *
 * The pipeline itself is core:shared's [MetricsPass] (IOS-032), which the iOS sync runs too; this class only reads
 * Room and the profile, and stores what the pass returns.
 */
@Singleton
class ScienceMetricsRecomputer @Inject constructor(
    private val holder: DatabaseHolder,
    private val prefs: UserPreferences,
    private val clock: StrideClock,
    @Dispatcher(StrideDispatchers.Default) private val dispatcher: CoroutineDispatcher
) : MetricsRecomputer {
    private val mutex = Mutex()

    override suspend fun recompute(changedActivityIds: Set<Long>?, fromDate: String?) = withContext(dispatcher) {
        mutex.withLock {
            // A recalibrated anchor changes the anchors hash, so rebuild once with it (the second pass is stable:
            // the stored pace reads back as the same VDOT and the new anchor date has no break behind it).
            if (run(changedActivityIds, fromDate)) run(null, null)
        }
    }

    /** Resolves the profile used for every metric: overrides first, then estimates from history. */
    suspend fun resolvedProfile(): AthleteProfile = withContext(dispatcher) {
        val activities = holder.db.activityDao().allChronological().map { it.toModel() }
        resolveAthleteProfile(prefs.current().profile, activities, clock.today().toKotlinLocalDate(), clock.zone().toKotlinTimeZone())
    }

    /** One recompute pass; true when it recalibrated (and stored) the VDOT/threshold anchor. */
    private suspend fun run(changedActivityIds: Set<Long>?, fromDate: String?): Boolean {
        val db = holder.db
        val activities = db.activityDao().allChronological().map { it.toModel() }
        // The loads kept from swept Strava runs (INTEG-016): the series stands on them when no raw run is left.
        val swept = db.sweptStravaLoads()
        if (activities.isEmpty() && swept.isEmpty()) {
            db.metricsDao().replaceDailyLoadsFrom(FULL_REBUILD_FROM, emptyList())
            return false
        }
        val stored = db.metricsDao().allActivityMetrics().map {
            StoredActivityMetrics(it.activityId, it.load, it.loadMethod, it.engineVersion, it.anchorsHash)
        }
        val pass = MetricsPass(
            activities = activities,
            baseProfile = prefs.current().profile,
            stored = stored,
            changedActivityIds = changedActivityIds,
            fromDate = fromDate,
            today = clock.today().toKotlinLocalDate(),
            nowIso = clock.now().toString(),
            zone = clock.zone().toKotlinTimeZone(),
            swept = swept
        )
        // One activity's streams at a time, so a full rebuild never holds every stream in memory.
        val computed = pass.toCompute.map { activity ->
            pass.compute(activity.id, if (activity.hasStreams) db.streamDao().get(activity.id)?.toModel() else null)
        }
        val overrides = db.raceDao().allOverrides().map { StoredRaceOverride(it.activityId, it.verdict, it.setAt) }
        val result = pass.finish(computed, overrides)
        db.withTransaction {
            db.metricsDao().upsertActivityMetrics(result.metrics.map { it.toEntity() })
            db.metricsDao().replaceDailyLoadsFrom(result.dailyLoadsFrom, result.dailyLoads.map { it.toEntity() })
            db.bestEffortDao().replaceFor(result.computedActivityIds, result.bestEfforts.map { it.toEntity() })
            db.raceDao().replaceResults(result.races.map { it.toEntity() })
        }
        val anchors = result.anchors ?: return false
        val settings = prefs.current()
        // Demo data must never rewrite the user's own profile. Check the database actually open too: entering demo
        // recomputes the demo season before the demo flag is saved (#868).
        if (settings.demoMode || holder.isDemo) return false
        prefs.updateProfile(
            settings.profile.copy(
                vdot = anchors.vdot,
                thresholdPaceSecPerKm = anchors.thresholdPaceSecPerKm,
                anchorsUpdatedAt = anchors.anchorsUpdatedAt
            )
        )
        return true
    }

    companion object {
        /** Efforts shorter than this make poor VDOT estimates. */
        const val MIN_VDOT_DISTANCE_M = org.stride.core.shared.metrics.MIN_VDOT_DISTANCE_M

        fun anchorsHash(profile: AthleteProfile): String = org.stride.core.shared.metrics.anchorsHash(profile)
    }
}

private fun ActivityMetricsValues.toEntity() = ActivityMetricsEntity(
    activityId = activityId,
    load = load,
    loadMethod = loadMethod,
    ngpMps = ngpMps,
    intensityFactor = intensityFactor,
    trimp = trimp,
    hrZoneSeconds = hrZoneSeconds,
    efficiencyFactor = efficiencyFactor,
    decouplingPct = decouplingPct,
    vdot = vdot,
    engineVersion = engineVersion,
    anchorsHash = anchorsHash,
    easySec = easySec,
    moderateSec = moderateSec,
    hardSec = hardSec
)

private fun DailyLoadValues.toEntity() = DailyLoadEntity(
    date = date,
    load = load,
    ctl = ctl,
    atl = atl,
    tsb = tsb,
    acuteLoad = acuteLoad,
    chronicLoad = chronicLoad,
    acwr = acwr
)

private fun BestEffortValues.toEntity() = BestEffortEntity(
    activityId = activityId,
    distance = distance,
    meters = meters,
    timeSec = timeSec,
    activityName = activityName,
    date = date,
    startDate = startDate,
    startOffsetSec = startOffsetSec
)

private fun RaceResultValues.toEntity() = RaceResultEntity(
    activityId = activityId,
    date = date,
    startDate = startDate,
    startEpochSec = startEpochSec,
    name = name,
    sport = sport,
    distanceM = distanceM,
    movingTimeSec = movingTimeSec,
    elapsedTimeSec = elapsedTimeSec,
    vdot = vdot,
    score = score,
    isRace = isRace,
    reasons = reasons,
    detectedAt = detectedAt
)
