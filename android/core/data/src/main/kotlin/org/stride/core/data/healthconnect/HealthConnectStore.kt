package org.stride.core.data.healthconnect

import org.stride.core.database.StrideDatabase
import org.stride.core.database.entity.DailyWellnessEntity
import org.stride.core.database.toModel
import org.stride.core.model.Activity
import org.stride.core.model.DataSource
import org.stride.core.shared.fit.FitImport
import org.stride.core.shared.health.HealthDay
import org.stride.core.shared.health.HealthImport

/*
 * The rules for storing Garmin and Health Connect data side by side (INTEG-015), in either arrival order: a run is
 * stored once and Garmin's copy wins, and a day's resting HR, HRV or sleep comes from Health Connect only while Garmin
 * has no value for it.
 */

/** The wellness values read from Health Connect, by their name in `daily_wellness.health_connect_fields`. */
enum class HealthField(val key: String) { RESTING_HR("resting_hr"), HRV("hrv"), SLEEP("sleep") }

/** The values of this day that came from Health Connect. */
fun DailyWellnessEntity.healthFields(): Set<HealthField> {
    val keys = healthConnectFields?.split(',').orEmpty()
    return HealthField.entries.filter { it.key in keys }.toSet()
}

private fun Set<HealthField>.stored(): String? = HealthField.entries.filter { it in this }.joinToString(",") { it.key }.ifEmpty { null }

private fun DailyWellnessEntity.has(field: HealthField): Boolean = when (field) {
    HealthField.RESTING_HR -> restingHr != null
    HealthField.HRV -> hrvLastNightMs != null
    HealthField.SLEEP -> sleepSec != null
}

private fun HealthDay.has(field: HealthField): Boolean = when (field) {
    HealthField.RESTING_HR -> restingHr != null
    HealthField.HRV -> hrvMs != null
    HealthField.SLEEP -> sleepSec != null
}

/**
 * A day fetched from Garmin, each field falling back to the [stored] row's value where this fetch has none (#918).
 * A value Garmin does have replaces Health Connect's and is Garmin's from then on.
 */
internal fun DailyWellnessEntity.orStored(stored: DailyWellnessEntity?): DailyWellnessEntity = if (stored == null) {
    this
} else {
    copy(
        restingHr = restingHr ?: stored.restingHr,
        hrvLastNightMs = hrvLastNightMs ?: stored.hrvLastNightMs,
        hrvWeeklyAvgMs = hrvWeeklyAvgMs ?: stored.hrvWeeklyAvgMs,
        hrvStatus = hrvStatus ?: stored.hrvStatus,
        sleepSec = sleepSec ?: stored.sleepSec,
        sleepScore = sleepScore ?: stored.sleepScore,
        stressAvg = stressAvg ?: stored.stressAvg,
        bodyBatteryHigh = bodyBatteryHigh ?: stored.bodyBatteryHigh,
        bodyBatteryLow = bodyBatteryLow ?: stored.bodyBatteryLow,
        steps = steps ?: stored.steps,
        weightKg = weightKg ?: stored.weightKg,
        healthConnectFields = stored.healthFields().filterNot { has(it) }.toSet().stored()
    )
}

/**
 * This stored day with Health Connect's current values ([day]; null when it has none) for the [read] fields. Garmin's
 * values stay; a value that came from Health Connect follows it, also when it was deleted there. Fields that were not
 * read (no permission) stay as they are. Null when nothing is left to store.
 */
internal fun mergeHealthDay(date: String, stored: DailyWellnessEntity?, day: HealthDay?, read: Set<HealthField>): DailyWellnessEntity? {
    val base = stored ?: emptyHealthDay(date)
    val health = base.healthFields()
    // Health Connect's to set: read this time, and empty or its own already.
    val ours = read.filter { it in health || !base.has(it) }.toSet()
    val filled = ours.filter { day?.has(it) == true }.toSet()
    val merged = base.copy(
        restingHr = if (HealthField.RESTING_HR in ours) day?.restingHr else base.restingHr,
        hrvLastNightMs = if (HealthField.HRV in ours) day?.hrvMs else base.hrvLastNightMs,
        sleepSec = if (HealthField.SLEEP in ours) day?.sleepSec else base.sleepSec,
        healthConnectFields = (health - ours + filled).stored()
    )
    return merged.takeUnless { it.source == DataSource.HEALTH_CONNECT.name && it.healthConnectFields == null }
}

private fun emptyHealthDay(date: String) = DailyWellnessEntity(
    date = date,
    restingHr = null,
    hrvLastNightMs = null,
    hrvWeeklyAvgMs = null,
    hrvStatus = null,
    sleepSec = null,
    sleepScore = null,
    stressAvg = null,
    bodyBatteryHigh = null,
    bodyBatteryLow = null,
    steps = null,
    weightKg = null,
    source = DataSource.HEALTH_CONNECT.name
)

/** How long before a session another one that overlaps it can have started. */
internal const val LONGEST_SESSION_SEC = 24L * 3600

/**
 * Removes the stored Health Connect copies of [synced] Garmin activities and returns them. A race the user confirmed or
 * rejected keeps that answer. Call it in the transaction that stores [synced].
 */
internal suspend fun StrideDatabase.replaceHealthRuns(synced: List<Activity>): List<Activity> {
    if (synced.isEmpty()) return emptyList()
    val health = activityDao().startedBetween(
        DataSource.HEALTH_CONNECT.name,
        synced.minOf { it.startEpochSec } - LONGEST_SESSION_SEC,
        synced.maxOf { it.startEpochSec + it.durationSec.toLong() } + FitImport.SAME_START_TOLERANCE_SEC
    ).map { it.toModel() }
    val replaced = HealthImport.replacedBy(synced, health)
    replaced.forEach { (from, to) -> replaceActivity(from, to) }
    return health.filter { it.id in replaced }
}

/** Deletes activity [from], a second record of [to], and moves the user's race verdict, conditions, how it felt, its fuel log and its shoe over. */
internal suspend fun StrideDatabase.replaceActivity(from: Long, to: Long) {
    raceDao().moveOverride(from, to)
    raceInputDao().moveConditions(from, to)
    runFeelDao().move(from, to)
    fuelDao().moveLog(from, to)
    shoeDao().movePick(from, to)
    deleteActivity(from)
}

/** Deletes an activity with everything stored for it; `race_override`, `race_conditions`, `run_feel` and `run_shoe` have no foreign key. */
internal suspend fun StrideDatabase.deleteActivity(id: Long) {
    raceDao().deleteOverride(id)
    raceInputDao().deleteConditions(id)
    runFeelDao().delete(id)
    shoeDao().deletePick(id)
    activityDao().delete(id)
}
