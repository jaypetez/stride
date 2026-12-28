package org.stride.core.shared.race

import kotlinx.serialization.Serializable
import org.stride.core.science.fuel.FuelProduct
import org.stride.core.shared.export.StoredChecklistItem
import org.stride.core.shared.export.StoredFuelLog
import org.stride.core.shared.export.StoredFuelSettings
import org.stride.core.shared.export.StoredRacePlan

/** What the runner entered for one race, as the database holds it; read here, so that both apps read a stored value alike. */
@Serializable
data class StoredRaceRows(
    val racePlan: StoredRacePlan? = null,
    /** This race's items only. */
    val raceChecklist: List<StoredChecklistItem> = emptyList(),
    val fuelProducts: List<FuelProduct> = emptyList(),
    val fuelLog: List<StoredFuelLog> = emptyList(),
    val fuelSettings: StoredFuelSettings? = null
) {
    /** [hasHealthFlags]: the runner answered yes to a health-screening question. */
    fun entries(hasHealthFlags: Boolean) = RaceEntries(
        hasHealthFlags = hasHealthFlags,
        checklist = raceChecklist.map { it.toModel() },
        products = fuelProducts,
        fuelLog = fuelLog.map { it.toModel() },
        gPerHour = fuelSettings?.goalGPerHour
    )
}
