package org.stride.core.data.strava

import org.stride.core.data.healthconnect.deleteActivity
import org.stride.core.data.healthconnect.replaceActivity
import org.stride.core.database.StrideDatabase
import org.stride.core.database.entity.StravaSweptLoadEntity
import org.stride.core.database.toModel
import org.stride.core.model.Activity
import org.stride.core.model.DataSource
import org.stride.core.shared.fit.FitImport
import org.stride.core.shared.strava.StravaImport
import org.stride.core.shared.strava.SweptDayLoad

/*
 * Storing Strava data next to the other sources (INTEG-016): a run any other source also recorded is kept once, as the
 * other source's; the daily loads swept from Strava runs live in `strava_swept_load`.
 */

/**
 * Removes the stored Strava copies of [synced] activities from another source and returns them. A race the user
 * confirmed or rejected keeps that answer. Call it in the transaction that stores [synced].
 */
internal suspend fun StrideDatabase.replaceStravaRuns(synced: List<Activity>): List<Activity> {
    val others = synced.filter { it.source != DataSource.STRAVA }
    if (others.isEmpty()) return emptyList()
    val strava = activityDao().startedBetween(
        DataSource.STRAVA.name,
        others.minOf { it.startEpochSec } - FitImport.SAME_START_TOLERANCE_SEC,
        others.maxOf { it.startEpochSec } + FitImport.SAME_START_TOLERANCE_SEC
    ).map { it.toModel() }
    val replaced = StravaImport.replacedBy(others, strava)
    replaced.forEach { (from, to) -> replaceActivity(from, to) }
    return strava.filter { it.id in replaced }
}

/** The kept daily loads of swept Strava runs, for the recompute. */
internal suspend fun StrideDatabase.sweptStravaLoads(): List<SweptDayLoad> =
    stravaDao().sweptLoads().map { SweptDayLoad(it.date, it.load, it.durationSec, it.distanceM, it.method) }

internal fun SweptDayLoad.toEntity() = StravaSweptLoadEntity(date, load, durationSec, distanceM, method)

/**
 * Deletes everything from Strava (disconnect): its activities with their rows, the swept daily loads and plan matches to
 * its runs. Returns the deleted activities, whose days need a recompute. Call it in a transaction.
 */
internal suspend fun StrideDatabase.deleteStravaData(): List<Activity> {
    val strava = stravaDao().activities().map { it.toModel() }
    strava.forEach { deleteActivity(it.id) }
    stravaDao().deleteSweptLoads()
    // Matches kept from runs already swept are found by their id alone.
    val matched = planProgressDao().matchedActivityIds().filter { id -> id.toLongOrNull()?.let(StravaImport::stravaId) != null }
    if (matched.isNotEmpty()) planProgressDao().deleteMatchesTo(matched)
    return strava
}
