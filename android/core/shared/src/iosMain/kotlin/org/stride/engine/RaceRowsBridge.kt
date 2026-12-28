package org.stride.engine

import org.stride.core.science.model.TrainingPlan
import org.stride.core.shared.race.RaceEntries
import org.stride.core.shared.race.RacePlanInputs
import org.stride.core.shared.race.StoredRaceRows
import org.stride.core.shared.race.raceDate

/** What the runner entered for a race, out of the iOS database's rows (IOS-141). It only forwards to core:shared. */
object RaceRowsBridge {
    /** The day of [plan]'s race (YYYY-MM-DD); null for a plan to build fitness. */
    fun raceDate(plan: TrainingPlan): String? = plan.raceDate()

    /** The [RacePlanInputs] of the [StoredRaceRows] in [rowsJson]; null when nothing is stored about the race. */
    @Throws(Throwable::class)
    fun planJson(rowsJson: String): String? = read(rowsJson).racePlan?.let {
        wireJson.encodeToString(RacePlanInputs.serializer(), it.toModel())
    }

    /** The [RaceEntries] of the same rows. */
    @Throws(Throwable::class)
    fun entriesJson(rowsJson: String, hasHealthFlags: Boolean): String =
        wireJson.encodeToString(RaceEntries.serializer(), read(rowsJson).entries(hasHealthFlags))

    private fun read(json: String) = wireJson.decodeFromString(StoredRaceRows.serializer(), json)
}
