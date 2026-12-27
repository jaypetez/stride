package org.stride.core.data.insights

import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.database.entity.RaceOverrideEntity
import org.stride.core.database.entity.RaceResultEntity
import org.stride.core.shared.metrics.MetricDetail
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.metrics.MetricRange
import org.stride.core.shared.metrics.MetricTile
import org.stride.core.shared.metrics.MetricTiles
import org.stride.core.shared.metrics.MetricTilesSession
import org.stride.core.shared.metrics.whileStopped
import org.stride.core.shared.races.StoredRaceResult
import org.stride.core.shared.runs.RaceVerdictRow

/**
 * The Progress hub's engine output for the stored rows (NAV-020): core:shared's [MetricTilesSession] over the
 * activities, daily loads, wellness (resting HR, HRV, sleep), race results and verdicts, the profile and the saved
 * plan, as the iOS Progress screen reads them (NAV-002). Every number, status, tone, change, sparkline point and
 * empty reason on the hub and the metric pages comes from [tiles] and [detail]; the UI only lays them out.
 */
class ProgressMetrics internal constructor(
    private val session: MetricTilesSession,
    /** Every tile as of today, in catalogue (hub) order. */
    val tiles: MetricTiles,
    /** A daily load row is stored: without one while runs exist, the recompute has not caught up yet. */
    val hasDailyLoads: Boolean,
    /** How many runs' streams building the tiles read: 0 once every run's split is stored (NAV-005). */
    internal val streamsLoaded: Int = 0,
    /** A check-in stops training: [tiles] and [detail] have no training pace and no race time. */
    val stopped: Boolean = false,
    /** A check-in rests today or stops training: no page says what to do with its numbers. */
    val resting: Boolean = false
) {
    /** The same numbers under [hold], the check-ins of today. */
    internal fun under(hold: CheckInHoldState): ProgressMetrics = ProgressMetrics(
        session,
        if (hold.stopped) tiles.copy(tiles = tiles.tiles.map { it.whileStopped() }) else tiles,
        hasDailyLoads,
        streamsLoaded,
        hold.stopped,
        hold.rests
    )

    /** The race-prediction tile's distance (the goal race's, else 10 km); null without a prediction. */
    val predictionDistanceM: Double? get() = session.input.prediction?.distanceM

    /** The hub tile of [id]. */
    fun tile(id: MetricId): MetricTile = tiles.tiles.first { it.id == id }

    /** One metric's page over [range]. Pure computation: call it off the main thread. */
    fun detail(id: MetricId, range: MetricRange): MetricDetail =
        session.detail(id, range).let { if (stopped) it.whileStopped() else it }
}

/** A stored `race_result` row as core:shared reads it. */
internal fun RaceResultEntity.toStored() = StoredRaceResult(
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

/** A stored race verdict as core:shared reads it. */
internal fun RaceOverrideEntity.toVerdictRow() = RaceVerdictRow(activityId = activityId, verdict = verdict)
