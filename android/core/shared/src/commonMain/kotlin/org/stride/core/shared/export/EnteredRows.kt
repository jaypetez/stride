package org.stride.core.shared.export

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.stride.core.model.RunFeel
import org.stride.core.science.fuel.FuelProduct
import org.stride.core.science.fuel.StomachComfort
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.pacing.ElevationPoint
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.RaceChecklistEdit
import org.stride.core.science.strength.STRENGTH_EASED_MAX_MINUTES
import org.stride.core.science.strength.STRENGTH_MAX_PER_WEEK
import org.stride.core.science.strength.STRENGTH_MINUTES
import org.stride.core.science.strength.StrengthEquipment
import org.stride.core.science.strength.StrengthPreferences
import org.stride.core.science.vdot.VdotTimeTrial
import org.stride.core.shared.fuel.FuelLogEntry
import org.stride.core.shared.metrics.PlanOverrideRow
import org.stride.core.shared.metrics.PlanProgressRow
import org.stride.core.shared.metrics.toModel
import org.stride.core.shared.plan.AdaptState
import org.stride.core.shared.plan.withoutPain
import org.stride.core.shared.race.ExpectedConditions
import org.stride.core.shared.race.RaceConditions
import org.stride.core.shared.race.RaceOutcome
import org.stride.core.shared.race.RacePlanInputs

/*
 * The tables the runner fills by hand, as both databases store them (Android's Room entities, iOS's GRDB records: the
 * same columns). How a stored value is read is decided here, once for both apps.
 */

/** Everything the runner entered, table by table (IOS-113): the iOS app sends its rows, in the order the export lists them. */
@Serializable
data class EnteredRows(
    val fuelSettings: StoredFuelSettings? = null,
    val fuelProducts: List<FuelProduct> = emptyList(),
    val fuelLog: List<StoredFuelLog> = emptyList(),
    val raceChecklist: List<StoredChecklistItem> = emptyList(),
    val selfReports: List<ExportedSelfReport> = emptyList(),
    val timeTrials: List<VdotTimeTrial> = emptyList(),
    val raceConditions: List<StoredRaceConditions> = emptyList(),
    val runFeels: List<RunFeel> = emptyList(),
    val strengthPreferences: StoredStrengthPreferences? = null,
    val strengthLog: List<StoredStrengthSession> = emptyList(),
    val racePlans: List<StoredRacePlan> = emptyList(),
    val shoes: List<ExportedShoe> = emptyList(),
    val shoeDefaults: List<ExportedShoeDefault> = emptyList(),
    val runShoes: List<ExportedRunShoe> = emptyList(),
    val plan: StoredPlanRow? = null,
    /** The saved plan's progress. */
    val planProgress: List<PlanProgressRow> = emptyList(),
    val planOverrides: List<PlanOverrideRow> = emptyList()
) {
    internal fun fuel() = ExportedFuel(
        goalGPerHour = fuelSettings?.goalGPerHour,
        products = fuelProducts,
        log = fuelLog.map { it.toModel() },
        raceChecklists = raceChecklist.groupBy { it.raceDate }.map { (date, rows) ->
            ExportedRaceChecklist(date, rows.map { it.toModel() })
        }
    )

    internal fun shoes() = ExportedShoes(shoes, shoeDefaults, runShoes)
        .takeUnless { it.shoes.isEmpty() && it.defaults.isEmpty() && it.runs.isEmpty() }

    /** The saved plan, or null when there is none or its text cannot be read. */
    internal fun plan(): ExportedPlan? {
        val row = plan ?: return null
        val saved = row.plan() ?: return null
        val state = row.state()
        val progress = PlanProgress(
            planId = saved.id,
            updatedAt = "",
            entries = planProgress.filter { it.planId == saved.id }.map { it.toModel() },
            overrides = planOverrides.filter { it.planId == saved.id }.map { it.toModel() }
        )
        return ExportedPlan(saved, state?.context ?: PlanGuardrailContext(), progress, state?.adaptation).withoutHealthWords()
    }

    /** The text of a saved plan that cannot be read, without what a check-in was about. */
    internal fun unreadablePlan(): String? = plan?.takeIf { it.plan() == null }?.planJson?.takeIf { it.isNotBlank() }?.withoutPain()
}

@Serializable
data class StoredFuelSettings(val goalGPerHour: Double? = null)

/** A `fuel_log` row; [comfort] is `good`, `mild` or `bad`. */
@Serializable
data class StoredFuelLog(
    val id: String,
    val date: String,
    val durationMin: Double,
    val plannedG: Double,
    val takenG: Double,
    val comfort: String,
    val note: String? = null,
    val activityId: Long? = null,
    val sessionKey: String? = null,
    val sweatLossMlPerHour: Int? = null
) {
    fun toModel() = FuelLogEntry(
        id = id,
        date = date,
        durationMin = durationMin,
        plannedG = plannedG,
        takenG = takenG,
        // An unknown value never counts as tolerated.
        comfort = StomachComfort.entries.firstOrNull { it.wire == comfort } ?: StomachComfort.MILD,
        note = note,
        activityId = activityId,
        sessionKey = sessionKey,
        sweatLossMlPerHour = sweatLossMlPerHour
    )
}

/** A `race_checklist` row. */
@Serializable
data class StoredChecklistItem(
    val raceDate: String,
    val itemId: String,
    val text: String? = null,
    val daysBefore: Int? = null,
    val hidden: Boolean = false,
    val doneAt: String? = null
) {
    fun toModel() = RaceChecklistEdit(itemId, text, daysBefore, hidden, doneAt)
}

/** A `race_conditions` row. */
@Serializable
data class StoredRaceConditions(
    val activityId: Long,
    val altitudeM: Double? = null,
    val tempC: Double? = null,
    val dewPointC: Double? = null,
    val setAt: String
) {
    fun toExport() = ExportedRaceConditions(activityId, RaceConditions(altitudeM, tempC, dewPointC), setAt)
}

/** The `strength_preferences` row; [avoidDays] is comma separated, 1 = Monday to 7 = Sunday. */
@Serializable
data class StoredStrengthPreferences(
    val sessionsPerWeek: Int,
    val equipment: String,
    val minutes: Int,
    val avoidDays: String,
    val startedOn: String? = null
) {
    /** An unknown stored value falls back to the default, and more sessions than the scheduler allows (once three) to its most. */
    fun toModel() = StrengthPreferences(
        sessionsPerWeek = sessionsPerWeek.coerceIn(0, STRENGTH_MAX_PER_WEEK),
        equipment = StrengthEquipment.entries.firstOrNull { it.wire == equipment } ?: StrengthEquipment.NONE,
        minutes = minutes.takeIf { it in STRENGTH_MINUTES } ?: STRENGTH_EASED_MAX_MINUTES,
        avoidDays = avoidDays.split(',').mapNotNull { it.toIntOrNull() },
        startedOn = startedOn
    )
}

/** A `strength_log` row; [feel] is `easy`, `right`, `hard`, [HURT] or null. */
@Serializable
data class StoredStrengthSession(
    val date: String,
    val sessionId: String,
    val durationSec: Int,
    val completed: Boolean,
    val feel: String? = null,
    val loggedAt: String
) {
    /**
     * "It hurt" is a pain answer, which stays on the phone (ADR 0011): such a session has no feel in an export, as one that
     * was not rated.
     */
    fun toExport() = ExportedStrengthSession(date, sessionId, durationSec, completed, feel.takeIf { it != HURT }, loggedAt)

    companion object {
        const val HURT = "hurt"
    }
}

/** The strength part of an export, sessions oldest first; null when strength was never set up or used. */
fun exportedStrength(preferences: StoredStrengthPreferences?, sessions: List<StoredStrengthSession>): ExportedStrength? =
    if (preferences == null && sessions.isEmpty()) {
        null
    } else {
        ExportedStrength(preferences?.toModel(), sessions.map { it.toExport() })
    }

/** A `race_plan` row; [course] is `distance,elevation` pairs in metres separated by spaces. */
@Serializable
data class StoredRacePlan(
    val raceDate: String,
    val targetSec: Double? = null,
    val negativeSplit: Boolean = false,
    val mileSplits: Boolean? = null,
    val startTime: String? = null,
    val tempC: Double? = null,
    val dewPointC: Double? = null,
    val courseName: String? = null,
    val course: String? = null,
    val splitsReady: Boolean = false,
    val startedAt: String? = null,
    val outcome: String? = null,
    val recoveryWanted: Boolean? = null
) {
    fun toModel() = RacePlanInputs(
        raceDate = raceDate,
        targetSec = targetSec,
        negativeSplit = negativeSplit,
        mileSplits = mileSplits,
        startTime = startTime,
        conditions = if (tempC != null && dewPointC != null) ExpectedConditions(tempC, dewPointC) else null,
        courseName = courseName,
        course = course?.let(::decodeCourse),
        splitsReady = splitsReady,
        startedAt = startedAt,
        outcome = RaceOutcome.entries.firstOrNull { it.wire == outcome },
        recoveryWanted = recoveryWanted
    )
}

/** Null when the text is not a course (neither app writes that): pacing then uses a flat one. */
private fun decodeCourse(text: String): List<ElevationPoint>? = text.split(' ')
    .map { pair ->
        val at = pair.substringBefore(',').toDoubleOrNull() ?: return null
        val elevation = pair.substringAfter(',', "").toDoubleOrNull() ?: return null
        ElevationPoint(at, elevation)
    }
    .takeIf { it.size >= 2 }

/** The saved plan as iOS stores it: the engine's JSON of the plan and of its [AdaptState] (null before IOS-047). */
@Serializable
data class StoredPlanRow(val planJson: String, val stateJson: String? = null) {
    internal fun plan(): TrainingPlan? = runCatching { storedJson.decodeFromString(TrainingPlan.serializer(), planJson) }.getOrNull()

    internal fun state(): AdaptState? =
        stateJson?.let { runCatching { storedJson.decodeFromString(AdaptState.serializer(), it) }.getOrNull() }
}

/** As both apps read a stored plan: a key a later version wrote is ignored. */
private val storedJson = Json { ignoreUnknownKeys = true }
